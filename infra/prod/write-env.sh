#!/usr/bin/env bash
# VM-side: (re)writes /opt/foremen-prod/.env from Secret Manager using the VM's service account.
# Called by vm-startup.sh on every boot and by deploy-prod-service.sh before every deploy, so a
# rotated secret is picked up by the next deploy or reboot. No secret value lives in this file.
#
# Prod-only secrets:   foremen-prod-*  (created by infra/prod/10-bootstrap.sh)
# Shared integrations: foremen-dev-*   (Gemini, Places, OAuth client, loaders-bot, Fintable,
#                                       Telegram bot, Twilio, SendGrid; same accounts as dev)
set -euo pipefail
APP_DIR=/opt/foremen-prod
PROJECT_ID="starry-tracker-505110-s3"
AR_HOST="europe-central2-docker.pkg.dev"
IMAGE_BASE="${AR_HOST}/${PROJECT_ID}/foremen"
ADMIN_EMAIL_DEFAULT="info@foremen.eu"

sm() { gcloud secrets versions access latest --secret="$1" --project="${PROJECT_ID}"; }
# Optional secret: empty when absent or unreadable.
smo() { sm "$1" 2>/dev/null || true; }
# Required secret: abort when absent, so the backend never starts half-configured.
smr() {
  local v
  v="$(sm "$1" 2>/dev/null || true)"
  [ -n "${v}" ] || { echo "!! required secret $1 is missing or empty" >&2; exit 1; }
  printf '%s' "${v}"
}

mkdir -p "${APP_DIR}"

DB_PASSWORD="$(smr foremen-prod-db-password)"
JWT_SECRET="$(smr foremen-prod-jwt-secret)"
ADMIN_PASSWORD="$(smr foremen-prod-admin-password)"
BANK_SECRETS_KEY="$(smr foremen-prod-bank-secrets-key)"
ADMIN_EMAIL="$(smo foremen-prod-admin-email)"
[ -n "${ADMIN_EMAIL}" ] || ADMIN_EMAIL="${ADMIN_EMAIL_DEFAULT}"
BOT_IDENTITY_SECRET="$(smr foremen-dev-bot-identity-secret)"

GOOGLE_PLACES_API_KEY="$(smo foremen-dev-google-places-key)"
GOOGLE_PLACES_ENABLED="false"; [ -n "${GOOGLE_PLACES_API_KEY}" ] && GOOGLE_PLACES_ENABLED="true"
OCR_KEY="$(smo foremen-dev-ocr-gemini-key)"
OCR_ENABLED="false"; [ -n "${OCR_KEY}" ] && OCR_ENABLED="true"
FINTABLE_API_TOKEN="$(smo foremen-dev-fintable-api-token)"
FINTABLE_ENABLED="false"; [ -n "${FINTABLE_API_TOKEN}" ] && FINTABLE_ENABLED="true"

# Image tags the prod stack runs. deploy-prod-service.sh records the released git tag per service
# in image-tag-backend / image-tag-frontend (the two repos are tagged independently); "prod" until then.
tag_of() {
  local f="${APP_DIR}/image-tag-$1"
  if [ -s "${f}" ]; then tr -d '[:space:]' < "${f}"; else printf 'prod'; fi
}
TAG_BACKEND="$(tag_of backend)"
TAG_FRONTEND="$(tag_of frontend)"

# loaders-bot is OFF in prod for now: FOREMEN_BOT_SITE_KEY stays empty (the frontend is also built
# without a site key). The identity secret is kept only because the backend refuses to start without it.
umask 077
TMP="$(mktemp "${APP_DIR}/.env.XXXXXX")"
cat > "${TMP}" <<EOF
POSTGRES_DB=foremen_prod
POSTGRES_USER=foremen_prod
POSTGRES_PASSWORD=${DB_PASSWORD}
IMAGE_BACKEND=${IMAGE_BASE}/backend:${TAG_BACKEND}
IMAGE_FRONTEND=${IMAGE_BASE}/frontend:${TAG_FRONTEND}
GOOGLE_CLOUD_PROJECT=${PROJECT_ID}
FOREMEN_JWT_SECRET=${JWT_SECRET}
FOREMEN_ADMIN_EMAIL=${ADMIN_EMAIL}
FOREMEN_ADMIN_PASSWORD=${ADMIN_PASSWORD}
FOREMEN_BANK_SECRETS_KEY=${BANK_SECRETS_KEY}
FOREMEN_BOT_IDENTITY_SECRET=${BOT_IDENTITY_SECRET}
FOREMEN_BOT_SITE_KEY=
FOREMEN_GOOGLE_CLIENT_ID=$(smo foremen-dev-google-oauth-client)
GOOGLE_PLACES_API_KEY=${GOOGLE_PLACES_API_KEY}
GOOGLE_PLACES_ENABLED=${GOOGLE_PLACES_ENABLED}
FOREMEN_OCR_ENABLED=${OCR_ENABLED}
FOREMEN_OCR_LLM_API_KEY=${OCR_KEY}
FINTABLE_ENABLED=${FINTABLE_ENABLED}
FINTABLE_API_TOKEN=${FINTABLE_API_TOKEN}
FINTABLE_TOKEN_EXPIRES_ON=$(smo foremen-dev-fintable-token-expires-on)
TELEGRAM_BOT_TOKEN=$(smo foremen-dev-telegram-bot-token)
TELEGRAM_BOT_USERNAME=$(smo foremen-dev-telegram-bot-username)
TELEGRAM_WEBHOOK_SECRET=$(smo foremen-dev-telegram-webhook-secret)
SENDGRID_API_KEY=$(smo foremen-dev-sendgrid-api-key)
SENDGRID_EVENT_WEBHOOK_PUBLIC_KEY=$(smo foremen-dev-sendgrid-event-webhook-public-key)
TWILIO_ACCOUNT_SID=$(smo foremen-dev-twilio-account-sid)
TWILIO_AUTH_TOKEN=$(smo foremen-dev-twilio-auth-token)
TWILIO_SMS_FROM=$(smo foremen-dev-twilio-sms-from)
TWILIO_MESSAGING_SERVICE_SID=$(smo foremen-dev-twilio-messaging-service-sid)
TWILIO_WHATSAPP_FROM=$(smo foremen-dev-twilio-whatsapp-from)
TWILIO_WHATSAPP_CONTENT_SID=$(smo foremen-dev-twilio-whatsapp-content-sid)
EOF
mv -f "${TMP}" "${APP_DIR}/.env"
chmod 600 "${APP_DIR}/.env"
echo ">> wrote ${APP_DIR}/.env (backend :${TAG_BACKEND}, frontend :${TAG_FRONTEND}, admin ${ADMIN_EMAIL})"
