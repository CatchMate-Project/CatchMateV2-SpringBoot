#!/bin/bash
# 맥에서 ARM 이미지를 빌드해 EC2 로 보내고 재기동한다.
# 서버(t4g.small, 2GB)에서 Gradle 빌드를 돌리면 앱·MySQL 과 메모리를 다투므로 빌드는 맥에서 한다.
#
# 사용: deploy/deploy.sh
# 평소 배포는 main 푸시 때 GitHub Actions(.github/workflows/ci.yml)가 한다. 이 스크립트는 수동 배포용이다.
# 사전: 서버의 ~/catchmate/config 에 application-dev.yml · firebase-adminsdk.json 이 있어야 한다.
set -euo pipefail

HOST=${DEPLOY_HOST:-ec2-user@16.176.88.195}
KEY=${DEPLOY_KEY:-$HOME/.ssh/catchmate-sydney.pem}
REMOTE_DIR=catchmate
SSH="ssh -i $KEY -o StrictHostKeyChecking=accept-new"

cd "$(dirname "$0")/.."

echo "### 1. 이미지 빌드 (linux/arm64) ###"
docker build --platform linux/arm64 -t catchmate-app:latest .

echo "### 2. 설정 파일 동기화 ###"
rsync -az -e "$SSH" deploy/docker-compose.yml deploy/backup-mysql.sh "$HOST:$REMOTE_DIR/"
rsync -az --delete -e "$SSH" nginx/ "$HOST:$REMOTE_DIR/nginx/"

echo "### 3. 이미지 전송 ###"
docker save catchmate-app:latest | gzip | $SSH "$HOST" 'gunzip | docker load'

echo "### 4. 재기동 및 헬스체크 ###"
$SSH "$HOST" "cd $REMOTE_DIR && docker compose up -d && docker image prune -f > /dev/null"
for i in $(seq 1 60); do
    if $SSH "$HOST" 'curl -fs http://127.0.0.1:8080/actuator/health' | grep -q '"status":"UP"'; then
        echo "### 배포 완료 ###"
        exit 0
    fi
    sleep 5
done
echo "### 헬스체크 실패 — 로그: $SSH $HOST 'docker logs --tail 200 catchmate-app' ###" >&2
exit 1
