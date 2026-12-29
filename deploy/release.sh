#!/bin/bash
# GitHub Actions 가 ~/catchmate/release 에 풀어 둔 새 버전으로 바꾼다. 헬스체크에 실패하면 직전 이미지·구성으로 되돌린다.
set -euo pipefail
cd "$(dirname "$0")/.."

healthy() {
    for _ in $(seq 1 60); do
        curl -fs http://127.0.0.1:8080/actuator/health | grep -q '"status":"UP"' && return 0
        sleep 5
    done
    return 1
}

for f in config/application-dev.yml config/firebase-adminsdk.json; do
    [ -f "$f" ] || { echo "$f 가 없어 배포를 중단한다" >&2; exit 1; }
done

docker tag catchmate-app:latest catchmate-app:previous
cp docker-compose.yml docker-compose.previous.yml

gunzip -c release/image.tar.gz | docker load
# nginx.conf 는 파일 하나만 마운트돼 있어, 파일을 바꿔치기하지 않고 내용만 덮어써야 컨테이너에 보인다.
cp release/docker-compose.yml release/backup-mysql.sh .
cp -r release/nginx/. nginx/
rm -rf release

if docker compose up -d && healthy; then
    docker exec catchmate-nginx nginx -t
    docker exec catchmate-nginx nginx -s reload
    docker image prune -f > /dev/null
    echo "배포 완료"
    exit 0
fi

echo "헬스체크 실패 — 직전 버전으로 되돌린다" >&2
docker logs --tail 40 catchmate-app 2>&1 | cut -c1-300 >&2 || true
docker tag catchmate-app:previous catchmate-app:latest
cp docker-compose.previous.yml docker-compose.yml
docker compose up -d
healthy && echo "복구 완료" >&2 || echo "복구 실패 — 서버 확인 필요" >&2
exit 1
