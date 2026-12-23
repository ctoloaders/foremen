\pset footer off
\pset format unaligned
\pset fieldsep '|'
\pset tuples_only on
select 'PKG',id,code from offer_packages order by id;
select 'RT',id,code from room_types where id in (select room_type_id from assortment_group_room_types) order by id;
select 'MT',id,code from material_types where id in (select material_type_id from assortment_positions) order by id;
select 'WI',id,coalesce(code,''),name_pl from work_items where id in (select work_item_id from assortment_position_work_items union select work_item_id from work_package_overrides) order by id;
select 'FM',id,coalesce(sku,''),model,coalesce(project_id::text,'') from finishing_materials where id in (select finishing_material_id from finishing_material_packages) order by id;
select 'CNT','assortment_groups',count(*) from assortment_groups
union all select 'CNT','assortment_group_room_types',count(*) from assortment_group_room_types
union all select 'CNT','assortment_positions',count(*) from assortment_positions
union all select 'CNT','assortment_position_prices',count(*) from assortment_position_prices
union all select 'CNT','assortment_position_work_items',count(*) from assortment_position_work_items
union all select 'CNT','finishing_material_packages',count(*) from finishing_material_packages
union all select 'CNT','work_package_overrides',count(*) from work_package_overrides;
select 'ZL',code,zl_m2 from offer_packages order by id;
