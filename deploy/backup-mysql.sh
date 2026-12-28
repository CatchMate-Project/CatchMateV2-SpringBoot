#!/bin/bash
# RDS 대신 컨테이너 MySQL 을 쓰므로 자동 백업을 cron 으로 대신한다. 보관 기간은 S3 수명 주기 규칙(14일)이 맡는다.
# 서버 crontab: 30 4 * * * /home/ec2-user/catchmate/backup-mysql.sh >> /home/ec2-user/catchmate/logs/backup.log 2>&1
set -euo pipefail
cd "$(dirname "$0")"
source .env

STAMP=$(date +%Y%m%d-%H%M%S)
docker exec catchmate-mysql mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --single-transaction --routines catchmate \
    | gzip \
    | aws s3 cp - "s3://$S3_BUCKET/backups/catchmate-$STAMP.sql.gz" --region "$AWS_REGION"
echo "$(date '+%F %T') 백업 완료 catchmate-$STAMP.sql.gz"
