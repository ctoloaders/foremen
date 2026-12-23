"""Builds check.sql: every dictionary row the local packages reference must exist on the target with the same
id and the same natural key (code / name / model). Project-scoped test materials are excluded."""
EXCLUDED_FM = {"3489", "3503"}


def q(s):
    return "'" + s.replace("'", "''") + "'"


rows = {"RT": [], "MT": [], "WI": [], "FM": [], "PKG": []}
cur = None
for raw in open("/tmp/pkgmig/local.refs", encoding="utf-8"):
    line = raw.rstrip("\n")
    kind = line.split("|", 1)[0]
    if kind in rows:
        parts = line.split("|")
        rows[kind].append(parts)
        cur = kind
    elif cur == "FM" and rows["FM"]:
        # a model with an embedded newline continues the previous FM row
        rows["FM"][-1][3] += "\n" + line
    else:
        cur = None

out = ["\\pset footer off", "\\pset format unaligned", "\\pset fieldsep '|'", "\\pset tuples_only on"]
for kind, table, keycol in (("PKG", "offer_packages", "code"), ("RT", "room_types", "code"), ("MT", "material_types", "code")):
    vals = ",".join(f"({r[1]},{q(r[2])})" for r in rows[kind])
    out.append(f"select '{kind}', v.id, v.k, t.{keycol} from (values {vals}) v(id,k) left join {table} t on t.id=v.id "
               f"where t.id is null or coalesce(t.{keycol},'')<>v.k;")
vals = ",".join(f"({r[1]},{q(r[2])},{q(r[3])})" for r in rows["WI"])
out.append("select 'WI', v.id, v.c, v.n, t.code, t.name_pl from (values " + vals + ") v(id,c,n) left join work_items t on t.id=v.id "
           "where t.id is null or coalesce(t.code,'')<>v.c or t.name_pl<>v.n;")
fm = [r for r in rows["FM"] if r[1] not in EXCLUDED_FM]
vals = ",".join(f"({r[1]},{q(r[3])})" for r in fm)
out.append("select 'FM', v.id, v.m, t.model, t.project_id from (values " + vals + ") v(id,m) left join finishing_materials t on t.id=v.id "
           "where t.id is null or t.model<>v.m or t.project_id is not null;")
out.append(f"select 'TOTALS', {len(rows['PKG'])}, {len(rows['RT'])}, {len(rows['MT'])}, {len(rows['WI'])}, {len(fm)};")
open("/tmp/pkgmig/check.sql", "w", encoding="utf-8").write("\n".join(out) + "\n")
print("PKG", len(rows["PKG"]), "RT", len(rows["RT"]), "MT", len(rows["MT"]), "WI", len(rows["WI"]), "FM", len(fm))
