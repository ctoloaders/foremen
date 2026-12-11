#!/usr/bin/env bash
# VM-side PROD deploy helper. Lives at /opt/foremen-prod/deploy-prod-service.sh and is invoked by the
# prod Cloud Build triggers (cloudbuild.*.prod.yaml) over IAP SSH, or by hand:
#     deploy-prod-service.sh backend  <image-tag> [DB_FILES_SRC]
#     deploy-prod-service.sh frontend <image-tag>
#     deploy-prod-service.sh init                    # db + env + first `compose up` (no image change)
#
# <image-tag> is the released git tag (e.g. v1.0.0); CI pushes the image as :<tag> and :prod.
#
# Backend order (schema-first, same contract as the dev deploy-service.sh):
#   ensure db/role -> write .env -> pg_dump backup -> swap staged changesets -> liquibase
#   (--contexts=prod) -> recreate backend -> wait for a stable healthy state.
# If the new container does not become healthy, the previous image tag is restored and started
# again (migrations are not rolled back; restore from the backup taken above if needed).
set -euo pipefail
SERVICE="${1:-}"
TAG="${2:-}"
DB_FILES_SRC="${3:-}"
case "${SERVICE}" in
  backend|frontend) [ -n "${TAG}" ] || { echo "usage: $0 <backend|frontend> <image-tag> [DB_FILES_SRC]"; exit 2; } ;;
  init) ;;
  *) echo "usage: $0 <backend|frontend> <image-tag> [DB_FILES_SRC] | $0 init"; exit 2 ;;
esac
[[ -z "${TAG}" || "${TAG}" =~ ^[A-Za-z0-9._-]+$ ]] || { echo "!! invalid image tag '${TAG}'"; exit 2; }

APP_DIR=/opt/foremen-prod
DEV_DIR=/opt/foremen
SUDO="sudo"
COMPOSE=(${SUDO} docker compose -f "${APP_DIR}/docker-compose.prod.yml" --env-file "${APP_DIR}/.env")
DEV_COMPOSE=(${SUDO} docker compose -f "${DEV_DIR}/docker-compose.dev.yml" --env-file "${DEV_DIR}/.env")

# Same lock as the dev deploys: one deploy at a time on this VM (memory headroom).
LOCK=/var/lock/foremen-deploy.lock
${SUDO} sh -c ": >> '${LOCK}' && chmod 0666 '${LOCK}'" 2>/dev/null || true
exec 9>"${LOCK}"
echo ">> [$(date -u +%H:%M:%S)] waiting for deploy lock..."
flock -w 600 9 || { echo "!! could not acquire deploy lock within 600s"; exit 1; }
echo ">> lock acquired; prod ${SERVICE} ${TAG}"
cd "${APP_DIR}"

# --- database + role in the shared postgres container (idempotent) ---
ensure_db() {
  local pw
  pw="$(gcloud secrets versions access latest --secret=foremen-prod-db-password)"
  echo ">> ensuring database foremen_prod and role foremen_prod"
  "${DEV_COMPOSE[@]}" exec -T postgres sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d postgres -v pw="$1"' _ "${pw}" <<'SQL'
SELECT 'CREATE ROLE foremen_prod LOGIN' WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'foremen_prod')\gexec
ALTER ROLE foremen_prod WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'pw';
SELECT 'CREATE DATABASE foremen_prod OWNER foremen_prod' WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'foremen_prod')\gexec
REVOKE CONNECT ON DATABASE foremen_prod FROM PUBLIC;
GRANT CONNECT ON DATABASE foremen_prod TO foremen_prod;
-- the prod role must not reach the dev database
REVOKE CONNECT ON DATABASE foremen FROM PUBLIC;
SQL
}

backup_db() {
  local stamp
  stamp="$(date -u +%Y%m%d-%H%M%S)"
  ${SUDO} mkdir -p "${APP_DIR}/backups"
  echo ">> pg_dump foremen_prod -> ${APP_DIR}/backups/predeploy-${stamp}.dump"
  "${DEV_COMPOSE[@]}" exec -T postgres sh -c 'pg_dump -U "$POSTGRES_USER" -d foremen_prod -Fc' \
    | ${SUDO} tee "${APP_DIR}/backups/predeploy-${stamp}.dump" >/dev/null
  ${SUDO} sh -c "ls -1t '${APP_DIR}'/backups/predeploy-*.dump 2>/dev/null | tail -n +6 | xargs -r rm -f" || true
}

wait_healthy() {
  local svc="$1" cid status stable=0 elapsed=0 need=3 max=420
  cid="$("${COMPOSE[@]}" ps -q "${svc}")"
  [ -n "${cid}" ] || { echo "!! no container id for ${svc}"; return 1; }
  echo ">> waiting for ${svc} to become stably healthy (up to ${max}s)"
  while [ "${elapsed}" -lt "${max}" ]; do
    status="$(${SUDO} docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "${cid}" 2>/dev/null || echo unknown)"
    case "${status}" in
      healthy) stable=$((stable+1)); echo "   [${elapsed}s] healthy (${stable}/${need})"; [ "${stable}" -ge "${need}" ] && return 0 ;;
      unhealthy|exited|dead) echo "!! ${svc} entered '${status}'"; "${COMPOSE[@]}" logs --tail=80 "${svc}" || true; return 1 ;;
      *) stable=0; echo "   [${elapsed}s] ${status}" ;;
    esac
    sleep 5; elapsed=$((elapsed+5))
  done
  echo "!! ${svc} not healthy within ${max}s"; "${COMPOSE[@]}" logs --tail=80 "${svc}" || true
  return 1
}

ensure_db

if [ "${SERVICE}" = "init" ]; then
  ${SUDO} "${APP_DIR}/write-env.sh"
  "${COMPOSE[@]}" pull --ignore-pull-failures || true
  "${COMPOSE[@]}" up -d --remove-orphans
  wait_healthy backend && wait_healthy frontend
  echo ">> prod stack is up"
  exit 0
fi

TAG_FILE="${APP_DIR}/image-tag-${SERVICE}"
PREV_TAG="$(cat "${TAG_FILE}" 2>/dev/null || true)"
echo "${TAG}" | ${SUDO} tee "${TAG_FILE}" >/dev/null
${SUDO} "${APP_DIR}/write-env.sh"

echo ">> pulling ${SERVICE}:${TAG}"
"${COMPOSE[@]}" pull "${SERVICE}" || {
  echo "!! pull failed; restoring previous tag"
  if [ -n "${PREV_TAG}" ]; then echo "${PREV_TAG}" | ${SUDO} tee "${TAG_FILE}" >/dev/null; else ${SUDO} rm -f "${TAG_FILE}"; fi
  ${SUDO} "${APP_DIR}/write-env.sh"; exit 1; }

if [ "${SERVICE}" = "backend" ]; then
  if ${SUDO} test -d "${APP_DIR}/database_files"; then backup_db; fi
  if [ -n "${DB_FILES_SRC}" ]; then
    [ -f "${DB_FILES_SRC}/changelog.xml" ] || { echo "!! ${DB_FILES_SRC} has no changelog.xml"; exit 1; }
    echo ">> syncing Liquibase changesets from ${DB_FILES_SRC}"
    ${SUDO} rm -rf "${APP_DIR}/database_files.prev"
    if ${SUDO} test -d "${APP_DIR}/database_files"; then ${SUDO} mv "${APP_DIR}/database_files" "${APP_DIR}/database_files.prev"; fi
    ${SUDO} cp -a "${DB_FILES_SRC}" "${APP_DIR}/database_files"
    ${SUDO} rm -rf "${DB_FILES_SRC}" || true
  fi
  ${SUDO} test -f "${APP_DIR}/database_files/changelog.xml" || { echo "!! no changesets in ${APP_DIR}/database_files"; exit 1; }
  echo ">> running Liquibase (--contexts=prod)"
  "${COMPOSE[@]}" rm -fsv liquibase >/dev/null 2>&1 || true
  "${COMPOSE[@]}" run --rm liquibase || { echo "!! liquibase failed"; exit 1; }
  "${COMPOSE[@]}" up -d --no-deps --wait redis
fi

if [ "${SERVICE}" = "frontend" ] && [ -z "$("${COMPOSE[@]}" ps -q backend 2>/dev/null)" ]; then
  echo "!! the prod backend is not running yet: release the backend tag first (nginx needs the backend upstream)"
  if [ -n "${PREV_TAG}" ]; then echo "${PREV_TAG}" | ${SUDO} tee "${TAG_FILE}" >/dev/null; else ${SUDO} rm -f "${TAG_FILE}"; fi
  ${SUDO} "${APP_DIR}/write-env.sh"
  exit 1
fi

echo ">> recreating ${SERVICE}"
"${COMPOSE[@]}" up -d --no-deps "${SERVICE}"
if ! wait_healthy "${SERVICE}"; then
  if [ -n "${PREV_TAG}" ]; then
    echo "!! rolling ${SERVICE} back to ${PREV_TAG}"
    echo "${PREV_TAG}" | ${SUDO} tee "${TAG_FILE}" >/dev/null
    ${SUDO} "${APP_DIR}/write-env.sh"
    "${COMPOSE[@]}" up -d --no-deps "${SERVICE}"
    wait_healthy "${SERVICE}" || true
  fi
  exit 1
fi
# nginx in the frontend resolves `backend` once at start; a recreated backend may get a new IP.
if [ "${SERVICE}" = "backend" ] && [ -n "$("${COMPOSE[@]}" ps -q frontend 2>/dev/null)" ]; then
  echo ">> restarting frontend so nginx re-resolves the backend"
  "${COMPOSE[@]}" restart frontend
  wait_healthy frontend || true
fi
${SUDO} docker image prune -f >/dev/null 2>&1 || true
echo ">> [$(date -u +%H:%M:%S)] prod ${SERVICE} ${TAG} deployed"
