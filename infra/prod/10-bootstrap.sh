#!/usr/bin/env bash
# One-time (idempotent, re-runnable) preparation of the PROD stack on the shared dev VM.
# Run from a workstation with gcloud logged in as a project owner (info@foremen.eu):
#
#   ADMIN_EMAIL=info@foremen.eu ./10-bootstrap.sh            # all steps
#   ./10-bootstrap.sh secrets|bucket|stage|dev|caddy|startup  # one step
#
# Steps:
#   secrets  create the prod-only Secret Manager secrets (random values; never printed)
#   bucket   create the private prod media bucket, grant the VM SA, 30-day lifecycle on backups/
#   stage    copy compose + scripts + changesets to /opt/foremen-prod on the VM
#   dev      push the updated dev compose (postgres on 172.17.0.1, 1 GB backend cap, no webhooks,
#            Fintable off) and recreate the changed dev containers (a few seconds of dev downtime)
#   caddy    push the Caddyfile with the app.foremen.eu block and reload Caddy (no downtime)
#   startup  push vm-startup.sh to instance metadata and re-run it (swap, prod .env, prod up,
#            backup timer). Prod containers start once the first release images exist.
#
# The first release is then a git tag (see README.md): backend first, frontend after it is healthy.
set -euo pipefail
cd "$(dirname "$0")"
PROJECT_ID="starry-tracker-505110-s3"
REGION="europe-central2"
ZONE="europe-central2-a"
VM_NAME="foremen-dev"
VM_SA="foremen-dev-vm@${PROJECT_ID}.iam.gserviceaccount.com"
BUCKET="gs://foremen-prod-media-42938"
PROD_DIR=/opt/foremen-prod
DEV_DIR=/opt/foremen
SSH=(gcloud compute ssh "${VM_NAME}" --zone="${ZONE}" --project="${PROJECT_ID}" --tunnel-through-iap --quiet)
SCP=(gcloud compute scp --zone="${ZONE}" --project="${PROJECT_ID}" --tunnel-through-iap --quiet)
STEP="${1:-all}"

want() { [ "${STEP}" = "all" ] || [ "${STEP}" = "$1" ]; }

# Creates the secret with a first version from stdin, only when it does not exist yet.
ensure_secret() {
  local name="$1" value="$2"
  if gcloud secrets describe "${name}" --project="${PROJECT_ID}" >/dev/null 2>&1; then
    echo "   = ${name} exists (kept)"
  else
    gcloud secrets create "${name}" --project="${PROJECT_ID}" --replication-policy=automatic >/dev/null
    printf '%s' "${value}" | gcloud secrets versions add "${name}" --project="${PROJECT_ID}" --data-file=- >/dev/null
    echo "   + ${name} created"
  fi
}

if want secrets; then
  echo ">> secrets"
  ensure_secret foremen-prod-db-password "$(openssl rand -hex 24)"
  ensure_secret foremen-prod-jwt-secret "$(openssl rand -base64 48 | tr -d '\n')"
  ensure_secret foremen-prod-admin-password "$(openssl rand -base64 18 | tr -d '\n/+=')Aa1!"
  ensure_secret foremen-prod-bank-secrets-key "$(openssl rand -base64 32 | tr -d '\n')"
  if [ -n "${ADMIN_EMAIL:-}" ]; then ensure_secret foremen-prod-admin-email "${ADMIN_EMAIL}"; fi
  echo "   admin password: gcloud secrets versions access latest --secret=foremen-prod-admin-password --project=${PROJECT_ID}"
fi

if want bucket; then
  echo ">> bucket ${BUCKET}"
  if gcloud storage buckets describe "${BUCKET}" --project="${PROJECT_ID}" >/dev/null 2>&1; then
    echo "   = exists"
  else
    gcloud storage buckets create "${BUCKET}" --project="${PROJECT_ID}" --location="${REGION}" \
      --default-storage-class=STANDARD --uniform-bucket-level-access --public-access-prevention
    echo "   + created"
  fi
  gcloud storage buckets add-iam-policy-binding "${BUCKET}" \
    --member="serviceAccount:${VM_SA}" --role=roles/storage.objectAdmin >/dev/null
  LIFECYCLE="$(mktemp)"
  printf '%s\n' '{"rule":[{"action":{"type":"Delete"},"condition":{"age":30,"matchesPrefix":["backups/"]}}]}' > "${LIFECYCLE}"
  gcloud storage buckets update "${BUCKET}" --lifecycle-file="${LIFECYCLE}" >/dev/null
  rm -f "${LIFECYCLE}"
  echo "   VM SA has objectAdmin; backups/ objects expire after 30 days"
fi

if want stage; then
  echo ">> staging prod files to ${VM_NAME}:${PROD_DIR}"
  STAGE="/tmp/foremen-prod-stage-$(date -u +%Y%m%d%H%M%S)"
  "${SSH[@]}" --command="rm -rf '${STAGE}' && mkdir -p '${STAGE}'"
  "${SCP[@]}" ./docker-compose.prod.yml ./write-env.sh ./deploy-prod-service.sh ./backup-prod.sh "${VM_NAME}:${STAGE}/"
  "${SCP[@]}" --recurse ../../foremen-backend/database_files "${VM_NAME}:${STAGE}/"
  "${SSH[@]}" --command="set -e; sudo mkdir -p ${PROD_DIR}/backups; \
    sudo install -m 0644 ${STAGE}/docker-compose.prod.yml ${PROD_DIR}/docker-compose.prod.yml; \
    sudo install -m 0755 ${STAGE}/write-env.sh ${STAGE}/deploy-prod-service.sh ${STAGE}/backup-prod.sh ${PROD_DIR}/; \
    if [ ! -d ${PROD_DIR}/database_files ]; then sudo cp -a ${STAGE}/database_files ${PROD_DIR}/database_files; fi; \
    rm -rf '${STAGE}'; ls -la ${PROD_DIR}"
fi

if want dev; then
  echo ">> dev compose (postgres published on 172.17.0.1:5432, backend capped at 1 GB, no webhooks, Fintable off)"
  STAMP="$(date -u +%Y%m%d-%H%M%S)"
  "${SCP[@]}" ../dev/docker-compose.dev.yml "${VM_NAME}:/tmp/docker-compose.dev.yml"
  "${SSH[@]}" --command="set -e; cd ${DEV_DIR}; \
    sudo cp -a docker-compose.dev.yml docker-compose.dev.yml.bak.${STAMP}; \
    sudo install -m 0644 /tmp/docker-compose.dev.yml docker-compose.dev.yml; rm -f /tmp/docker-compose.dev.yml; \
    sudo docker compose -f docker-compose.dev.yml --env-file .env config -q; \
    sudo docker compose -f docker-compose.dev.yml --env-file .env up -d --wait postgres; \
    ${DEV_DIR}/deploy-service.sh backend; \
    sudo docker compose -f docker-compose.dev.yml --env-file .env restart frontend; \
    sudo docker compose -f docker-compose.dev.yml --env-file .env ps"
  echo "   rollback: sudo cp ${DEV_DIR}/docker-compose.dev.yml.bak.${STAMP} ${DEV_DIR}/docker-compose.dev.yml && compose up -d"
fi

if want caddy; then
  echo ">> Caddyfile (adds app.foremen.eu, keeps links-kp)"
  STAMP="$(date -u +%Y%m%d-%H%M%S)"
  "${SCP[@]}" ../dev/Caddyfile "${VM_NAME}:/tmp/Caddyfile"
  # Overwrite in place (cat >), not install/mv: Caddy bind-mounts the file, and a new inode would
  # stay invisible to the running container. Validate first, restore the backup if reload fails.
  "${SSH[@]}" --command="set -e; cd ${DEV_DIR}; \
    sudo cp -a Caddyfile Caddyfile.bak.${STAMP}; \
    sudo docker run --rm -v /tmp/Caddyfile:/etc/caddy/Caddyfile:ro caddy:2-alpine caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile; \
    sudo sh -c 'cat /tmp/Caddyfile > ${DEV_DIR}/Caddyfile'; rm -f /tmp/Caddyfile; \
    if ! sudo docker compose -f docker-compose.dev.yml --env-file .env exec -T caddy caddy reload --config /etc/caddy/Caddyfile --adapter caddyfile; then \
      sudo sh -c 'cat Caddyfile.bak.${STAMP} > Caddyfile'; \
      sudo docker compose -f docker-compose.dev.yml --env-file .env exec -T caddy caddy reload --config /etc/caddy/Caddyfile --adapter caddyfile; exit 1; fi"
fi

if want startup; then
  echo ">> startup script -> instance metadata, then re-run it"
  gcloud compute instances add-metadata "${VM_NAME}" --zone="${ZONE}" --project="${PROJECT_ID}" \
    --metadata-from-file=startup-script=../dev/vm-startup.sh >/dev/null
  "${SSH[@]}" --command="sudo google_metadata_script_runner startup && sudo tail -n 25 /var/log/foremen-startup.log && free -m && systemctl list-timers foremen-prod-backup.timer --no-pager"
fi
echo ">> done (${STEP})"
