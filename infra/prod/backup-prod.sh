#!/usr/bin/env bash
# VM-side daily backup of the prod database. Run by the foremen-prod-backup.timer systemd unit that
# vm-startup.sh installs. Dumps foremen_prod (custom format) from the shared postgres container,
# uploads it to gs://foremen-prod-media-42938/backups/ (bucket lifecycle deletes objects there after
# 30 days) and keeps the last 7 local copies.
#
# Restore (into the existing database, replacing objects):
#   gcloud storage cp gs://foremen-prod-media-42938/backups/<file>.dump /tmp/
#   docker compose -f /opt/foremen/docker-compose.dev.yml --env-file /opt/foremen/.env exec -T postgres \
#     sh -c 'pg_restore -U "$POSTGRES_USER" -d foremen_prod --clean --if-exists --no-owner --role=foremen_prod' < /tmp/<file>.dump
set -euo pipefail
DEV_DIR=/opt/foremen
OUT_DIR=/opt/foremen-prod/backups
BUCKET="gs://foremen-prod-media-42938/backups"
STAMP="$(date -u +%Y%m%d-%H%M%S)"
FILE="${OUT_DIR}/daily-${STAMP}.dump"
mkdir -p "${OUT_DIR}"
docker compose -f "${DEV_DIR}/docker-compose.dev.yml" --env-file "${DEV_DIR}/.env" exec -T postgres \
  sh -c 'pg_dump -U "$POSTGRES_USER" -d foremen_prod -Fc' > "${FILE}"
[ -s "${FILE}" ] || { echo "!! empty dump ${FILE}"; rm -f "${FILE}"; exit 1; }
gcloud storage cp --quiet "${FILE}" "${BUCKET}/"
ls -1t "${OUT_DIR}"/daily-*.dump 2>/dev/null | tail -n +8 | xargs -r rm -f
echo ">> backup ${FILE} uploaded to ${BUCKET}/"
