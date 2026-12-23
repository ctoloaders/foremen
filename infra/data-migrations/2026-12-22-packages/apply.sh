#!/usr/bin/env bash
# Applies packages-migration.sql to dev or prod on the shared VM, after a data backup of the package tables.
#   ./apply.sh dev        -> database foremen
#   ./apply.sh prod       -> database foremen_prod
#   ./apply.sh dev --dry  -> runs inside BEGIN ... ROLLBACK, changes nothing
set -euo pipefail
ENV="${1:?dev|prod}"; DRY="${2:-}"
case "$ENV" in dev) DB=foremen ;; prod) DB=foremen_prod ;; *) echo "dev|prod" >&2; exit 2 ;; esac
HERE="$(cd "$(dirname "$0")" && pwd)"
Z=(--zone europe-central2-a --project=starry-tracker-505110-s3 --tunnel-through-iap --quiet)
TS=$(date -u +%Y%m%d-%H%M%S)
TABLES="-t offer_packages -t assortment_groups -t assortment_group_room_types -t assortment_positions \
-t assortment_position_prices -t assortment_position_work_items -t finishing_material_packages -t work_package_overrides"

gcloud compute scp "$HERE/packages-migration.sql" foremen-dev:/tmp/packages-migration.sql "${Z[@]}"
if [ "$DRY" = "--dry" ]; then
  gcloud compute ssh foremen-dev "${Z[@]}" --command="(echo 'BEGIN;'; cat /tmp/packages-migration.sql; echo 'ROLLBACK;') \
    | sudo docker exec -i foremen-postgres-1 psql -U foremen -d $DB -X -q -A -v ON_ERROR_STOP=1 | tail -13"
  exit 0
fi
gcloud compute ssh foremen-dev "${Z[@]}" --command="set -e
  B=/opt/foremen-prod/backups; sudo mkdir -p \$B
  sudo docker exec foremen-postgres-1 pg_dump -U foremen -d $DB --data-only $TABLES | sudo tee \$B/packages-$ENV-before-$TS.sql > /dev/null
  echo backup: \$B/packages-$ENV-before-$TS.sql
  sudo docker exec -i foremen-postgres-1 psql -U foremen -d $DB -X -q -A -1 -v ON_ERROR_STOP=1 < /tmp/packages-migration.sql | tail -13"
echo "Restart the $ENV backend (or wait 10 min for the cache) so package prices are reloaded."
