#!/usr/bin/env bash
# Load notification-channel secrets (FOR-05-07c) from a filled env file into Secret Manager.
#   ./23-load-twilio-secrets.sh ../../.secrets/twilio.env
# Each non-blank KEY=value becomes a new version of secret foremen-dev-<key-lowercase-hyphenated>.
# Blank values are skipped. Values are piped over stdin only; nothing is echoed.
set -euo pipefail
SRC="$(cd "$(dirname "${1:-.}")" && pwd)/$(basename "${1:-}")"
cd "$(dirname "$0")"
source ./config.env
gcloud config set project "${PROJECT_ID}" >/dev/null
[[ -f "${SRC}" ]] || { echo "Usage: $0 <env-file>"; exit 1; }
while IFS= read -r line || [ -n "$line" ]; do
  case "$line" in \#*|"") continue ;; esac
  key="$(printf "%s" "${line%%=*}" | tr -d "[:space:]")"
  val="${line#*=}"
  [[ -z "$val" ]] && { echo ">> skip (blank): $key"; continue; }
  [[ "$key" == "TWILIO_TEMPLATE_SYNC_ENABLED" ]] && continue   # config flag, not a secret
  name="foremen-dev-$(printf "%s" "$key" | tr "[:upper:]_" "[:lower:]-")"
  gcloud secrets describe "$name" >/dev/null 2>&1 || { gcloud secrets create "$name" --replication-policy=automatic >/dev/null; echo ">> created: $name"; }
  printf "%s" "$val" | gcloud secrets versions add "$name" --data-file=- >/dev/null
  echo ">> new version: $name"
done < "${SRC}"
