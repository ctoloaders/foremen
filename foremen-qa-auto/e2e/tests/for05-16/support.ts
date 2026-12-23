import { adminToken, raw } from '../support/api.js';

// FOR-05-16 helpers: API access for arrange/teardown only (never used to assert UI behaviour).
export const RUN_ID = process.env.QA_RUN_ID ?? String(Math.floor(Date.now() / 1000));

export interface PwPackage {
  id: number;
  code: string;
  name: string;
  constructionPercent: number | null;
  designPricePerM2: number | null;
  effectiveConstructionPercent: number;
  effectiveDesignPricePerM2: number;
  prices: { worksNet: number; worksPerM2: number; constructionM2: number; designM2: number; finishingM2: number; pricePerM2: number };
}
export interface PwWork {
  workItemId: number;
  code: string | null;
  name: string;
  unit: string | null;
  workType?: string | null;
  catalogPriceNet: number;
  volumes: Record<string, number | null>;
}
export interface PwResponse {
  packages: PwPackage[];
  groups: Array<{ workCategoryId: number; name: string; works: PwWork[] }>;
  defaults: { constructionPercent: number; designPricePerM2: number };
}

const PW = '/api/assortment/package-works';

export async function getPackageWorks(): Promise<PwResponse> {
  const r = await raw('GET', PW, { token: await adminToken() });
  if (r.status !== 200) throw new Error(`GET ${PW} -> ${r.status}`);
  return r.body as PwResponse;
}

export async function putPackageWorks(body: unknown): Promise<{ status: number; body: any }> {
  return raw('PUT', PW, { token: await adminToken(), body: JSON.stringify(body) });
}

export const allWorks = (d: PwResponse): PwWork[] => d.groups.flatMap((g) => g.works);

/** First work that has a positive volume in the given package (the cell the edit tests touch). */
export function pickCell(d: PwResponse, packageId: number): { work: PwWork; volume: number } {
  const work = allWorks(d).find((w) => (w.volumes[String(packageId)] ?? 0) > 0);
  if (!work) throw new Error(`package ${packageId} has no work with a volume`);
  return { work, volume: work.volumes[String(packageId)] as number };
}

/** Puts every volume, override and default back to the snapshot taken before the test. */
export async function restore(baseline: PwResponse): Promise<void> {
  const volumes: Array<{ packageId: number; workItemId: number; volume: number | null }> = [];
  const current = await getPackageWorks();
  const cur = new Map(allWorks(current).map((w) => [w.workItemId, w]));
  for (const w of allWorks(baseline)) {
    for (const p of baseline.packages) {
      const was = w.volumes[String(p.id)] ?? null;
      const now = cur.get(w.workItemId)?.volumes[String(p.id)] ?? null;
      if (was !== now) volumes.push({ packageId: p.id, workItemId: w.workItemId, volume: was });
    }
  }
  const res = await putPackageWorks({
    volumes,
    packageOverrides: baseline.packages.map((p) => ({
      packageId: p.id,
      constructionPercent: p.constructionPercent,
      designPricePerM2: p.designPricePerM2,
    })),
    defaults: baseline.defaults,
  });
  if (res.status !== 200) throw new Error(`restore PUT -> ${res.status} ${JSON.stringify(res.body).slice(0, 200)}`);
}

/** Parses a pl-PL formatted number ("29 004,56", "116,02 (20%)" -> first number). */
export function num(text: string): number {
  const m = text.replace(/[\u00a0\u202f\s]/g, '').match(/-?\d+(?:,\d+)?/);
  if (!m) throw new Error(`no number in "${text}"`);
  return Number(m[0].replace(',', '.'));
}

export const round2 = (n: number): number => Math.round(n * 100) / 100;

/** Wraps a body so the package works snapshot is restored afterwards, also after a failure. */
export async function withBaseline<T>(body: (baseline: PwResponse) => Promise<T>): Promise<T> {
  const baseline = await getPackageWorks();
  try {
    return await body(baseline);
  } finally {
    await restore(baseline);
  }
}
