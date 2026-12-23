#!/usr/bin/env bash
# Builds packages-migration.sql from the LOCAL docker Postgres (source of truth).
# The file replaces the package configuration on a target DB 1:1 (same ids) in one transaction.
set -euo pipefail
cd /Users/alexander.borohov/projects/loaders/foremen
OUT=/tmp/pkgmig/packages-migration.sql
EXCL="3489,3503"   # project-scoped QA materials of local project 2 (not on dev/prod)
psql_local() { docker compose exec -T postgres psql -U foremen -d foremen -X -q -v ON_ERROR_STOP=1 "$@"; }
copy_out() { psql_local -c "\\copy ($1) to stdout"; }

{
cat <<'SQL'
-- Package configuration migration: localhost -> target, 1:1 by id.
-- Generated from the local docker DB. Run with: psql -v ON_ERROR_STOP=1 -1 -f packages-migration.sql
-- Replaces: assortment_groups, assortment_group_room_types, assortment_positions, assortment_position_prices,
--           assortment_position_work_items, finishing_material_packages, work_package_overrides;
-- updates offer_packages in place (offers/projects reference them).
\set ON_ERROR_STOP on
SET client_min_messages = warning;

-- 0. The dictionaries the packages point to must already exist with the same ids (checked 2026-12-22).
CREATE TEMP TABLE _src_offer_packages (LIKE offer_packages INCLUDING DEFAULTS) ON COMMIT DROP;
SQL
echo "COPY _src_offer_packages (id,code,order_no,name_ru,name_pl,active,created_date,created_by,updated_date,updated_by,zl_m2) FROM stdin;"
copy_out "select id,code,order_no,name_ru,name_pl,active,created_date,created_by,updated_date,updated_by,zl_m2 from offer_packages order by id"
echo '\.'

cat <<'SQL'
DO $$
DECLARE missing text;
BEGIN
  SELECT string_agg(s.code, ',') INTO missing FROM _src_offer_packages s
    LEFT JOIN offer_packages t ON t.id = s.id AND t.code = s.code WHERE t.id IS NULL;
  IF missing IS NOT NULL THEN RAISE EXCEPTION 'offer_packages id/code mismatch: %', missing; END IF;
END $$;

-- 1. Clear the package configuration (children first).
DELETE FROM assortment_position_work_items;
DELETE FROM assortment_position_prices;
DELETE FROM assortment_group_room_types;
DELETE FROM assortment_positions;
DELETE FROM assortment_groups;
DELETE FROM finishing_material_packages;
DELETE FROM work_package_overrides;

-- 2. Insert the local rows (FKs to room_types / material_types / work_items / finishing_materials are enforced).
SQL

emit() { # table, column list, select
  echo "COPY $1 ($2) FROM stdin;"
  copy_out "$3"
  echo '\.'
}
emit assortment_groups "id,name_ru,name_pl,sort_order,created_date,created_by,updated_date,updated_by,reference_qty,reference_unit" \
  "select id,name_ru,name_pl,sort_order,created_date,created_by,updated_date,updated_by,reference_qty,reference_unit from assortment_groups order by id"
emit assortment_group_room_types "assortment_group_id,room_type_id" \
  "select assortment_group_id,room_type_id from assortment_group_room_types order by 1,2"
emit assortment_positions "id,assortment_group_id,material_type_id,sort_order,created_date,created_by,updated_date,updated_by" \
  "select id,assortment_group_id,material_type_id,sort_order,created_date,created_by,updated_date,updated_by from assortment_positions order by id"
emit assortment_position_prices "id,assortment_position_id,offer_package_id,min_price,avg_price,max_price,created_date,created_by,updated_date,updated_by,min_qty,avg_qty,max_qty" \
  "select id,assortment_position_id,offer_package_id,min_price,avg_price,max_price,created_date,created_by,updated_date,updated_by,min_qty,avg_qty,max_qty from assortment_position_prices order by id"
emit assortment_position_work_items "assortment_position_id,offer_package_id,work_item_id" \
  "select assortment_position_id,offer_package_id,work_item_id from assortment_position_work_items order by 1,2,3"
emit finishing_material_packages "finishing_material_id,offer_package_id" \
  "select finishing_material_id,offer_package_id from finishing_material_packages where finishing_material_id not in ($EXCL) order by 1,2"
emit work_package_overrides "id,work_item_id,offer_package_id,member,override_source_text,override_parsed_ast,created_date,created_by,updated_date,updated_by" \
  "select id,work_item_id,offer_package_id,member,override_source_text,override_parsed_ast,created_date,created_by,updated_date,updated_by from work_package_overrides order by id"

cat <<'SQL'

-- 3. Packages: names, order, active flag and the stored zł/m² from the source.
UPDATE offer_packages t SET order_no = s.order_no, name_ru = s.name_ru, name_pl = s.name_pl, active = s.active,
       zl_m2 = s.zl_m2, updated_date = now(), updated_by = 'packages-migration'
  FROM _src_offer_packages s WHERE t.id = s.id;

-- 4. Sequences past the copied ids.
SELECT setval(pg_get_serial_sequence('assortment_groups','id'), GREATEST((SELECT max(id) FROM assortment_groups), 1));
SELECT setval(pg_get_serial_sequence('assortment_positions','id'), GREATEST((SELECT max(id) FROM assortment_positions), 1));
SELECT setval(pg_get_serial_sequence('assortment_position_prices','id'), GREATEST((SELECT max(id) FROM assortment_position_prices), 1));
SELECT setval(pg_get_serial_sequence('work_package_overrides','id'), GREATEST((SELECT max(id) FROM work_package_overrides), 1));

-- 5. Result (compare with the source).
SELECT 'assortment_groups' t, count(*) FROM assortment_groups
UNION ALL SELECT 'assortment_group_room_types', count(*) FROM assortment_group_room_types
UNION ALL SELECT 'assortment_positions', count(*) FROM assortment_positions
UNION ALL SELECT 'assortment_position_prices', count(*) FROM assortment_position_prices
UNION ALL SELECT 'assortment_position_work_items', count(*) FROM assortment_position_work_items
UNION ALL SELECT 'finishing_material_packages', count(*) FROM finishing_material_packages
UNION ALL SELECT 'work_package_overrides', count(*) FROM work_package_overrides;
SELECT code, zl_m2 FROM offer_packages ORDER BY id;
SQL
} > "$OUT"
echo "written $OUT ($(wc -l < "$OUT") lines)"
