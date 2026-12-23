import { describe, test } from '@e2e-dev/web';
import { expect } from 'e2e';
import { adminToken, raw } from '../support/api.js';
import { allWorks, getPackageWorks, pickCell, putPackageWorks, round2, withBaseline } from './support.js';

// FOR-05-16 Part A (API): GET/PUT /api/assortment/package-works. Source: test-cases.md TC-A01..A06.
// Repeatability: every test that writes restores the snapshot taken before it (withBaseline).
describe('FOR-05-16 package works API', { tags: ['for-05-16', 'api'] }, () => {
  test('TC-A01 GET returns packages, groups and defaults', async () => {
    const d = await getPackageWorks();

    expect(d.packages.length).toBeGreaterThanOrEqual(3);
    expect(d.packages.map((p) => p.code)).toEqual(expect.arrayContaining(['budget', 'norm', 'lux']));
    expect(d.defaults).toHaveProperty('constructionPercent');
    expect(d.defaults).toHaveProperty('designPricePerM2');
    const w = allWorks(d)[0];
    expect(w).toHaveProperty('unit');
    expect(w).toHaveProperty('catalogPriceNet');
    expect(w).toHaveProperty('volumes');
  });

  test('TC-A01 GET without a token is 401', async () => {
    const r = await raw('GET', '/api/assortment/package-works');

    expect(r.status).toBe(401);
  });

  test('TC-A02 the seed has 47 / 57 / 58 works with a volume in budget / norm / lux', async () => {
    const d = await getPackageWorks();
    const count = (code: string) => {
      const p = d.packages.find((x) => x.code === code)!;
      return allWorks(d).filter((w) => (w.volumes[String(p.id)] ?? 0) > 0).length;
    };

    expect([count('budget'), count('norm'), count('lux')]).toEqual([47, 57, 58]);
  });

  test('TC-A03 PUT saves a volume and recalculates the package price per m2', async () => {
    await withBaseline(async (baseline) => {
      const pkg = baseline.packages[0];
      const { work, volume } = pickCell(baseline, pkg.id);

      const res = await putPackageWorks({ volumes: [{ packageId: pkg.id, workItemId: work.workItemId, volume: volume + 1 }] });
      const after = await getPackageWorks();

      expect(res.status).toBe(200);
      const saved = allWorks(after).find((w) => w.workItemId === work.workItemId)!.volumes[String(pkg.id)];
      expect(saved).toBe(volume + 1);
      const p = after.packages.find((x) => x.id === pkg.id)!;
      const expected = work.catalogPriceNet * (1 + p.effectiveConstructionPercent / 100) / 50;
      // The price per m2 grows by the work price (+ construction %) divided by the 50 m2 reference area.
      expect(round2(p.prices.pricePerM2 - pkg.prices.pricePerM2)).toBeCloseTo(round2(expected), 1);
    });
  });

  test('TC-A04 PUT with a null volume removes the cell', async () => {
    await withBaseline(async (baseline) => {
      const pkg = baseline.packages[0];
      const { work } = pickCell(baseline, pkg.id);

      const res = await putPackageWorks({ volumes: [{ packageId: pkg.id, workItemId: work.workItemId, volume: null }] });
      const after = await getPackageWorks();

      expect(res.status).toBe(200);
      expect(allWorks(after).find((w) => w.workItemId === work.workItemId)!.volumes[String(pkg.id)] ?? null).toBeNull();
    });
  });

  test('TC-A05 PUT rejects a negative volume, a fourth decimal and a text volume with a 400', async () => {
    const baseline = await getPackageWorks();
    const pkg = baseline.packages[0];
    const { work } = pickCell(baseline, pkg.id);
    const cell = (volume: unknown) => ({ volumes: [{ packageId: pkg.id, workItemId: work.workItemId, volume }] });

    const negative = await putPackageWorks(cell(-1));
    const fourDecimals = await putPackageWorks(cell(1.2345));
    const text = await putPackageWorks(cell('abc'));

    expect([negative.status, fourDecimals.status, text.status]).toEqual([400, 400, 400]);
    expect(await getPackageWorks()).toEqual(baseline);
  });

  test('TC-A05 PUT with an unknown work or package is rejected and nothing is saved', async () => {
    const baseline = await getPackageWorks();
    const pkg = baseline.packages[0];

    const unknownWork = await putPackageWorks({ volumes: [{ packageId: pkg.id, workItemId: 999999999, volume: 1 }] });
    const unknownPackage = await putPackageWorks({ volumes: [{ packageId: 999999999, workItemId: allWorks(baseline)[0].workItemId, volume: 1 }] });

    expect(unknownWork.status).toBeGreaterThanOrEqual(400);
    expect(unknownWork.status).toBeLessThan(500);
    expect(unknownPackage.status).toBeGreaterThanOrEqual(400);
    expect(unknownPackage.status).toBeLessThan(500);
    expect(await getPackageWorks()).toEqual(baseline);
  });

  test('TC-A05 a request with one valid and one invalid cell saves nothing', async () => {
    const baseline = await getPackageWorks();
    const pkg = baseline.packages[0];
    const { work, volume } = pickCell(baseline, pkg.id);

    const res = await putPackageWorks({
      volumes: [
        { packageId: pkg.id, workItemId: work.workItemId, volume: volume + 5 },
        { packageId: pkg.id, workItemId: work.workItemId, volume: -1 },
      ],
    });

    expect(res.status).toBe(400);
    expect(allWorks(await getPackageWorks()).find((w) => w.workItemId === work.workItemId)!.volumes[String(pkg.id)]).toBe(volume);
  });

  test('TC-A06 a package override changes only that package and clearing restores the default', async () => {
    await withBaseline(async (baseline) => {
      const norm = baseline.packages.find((p) => p.code === 'norm')!;
      const budget = baseline.packages.find((p) => p.code === 'budget')!;

      const set = await putPackageWorks({
        packageOverrides: [{ packageId: norm.id, constructionPercent: 30, designPricePerM2: 80 }],
      });
      const after = await getPackageWorks();
      const clear = await putPackageWorks({
        packageOverrides: [{ packageId: norm.id, constructionPercent: null, designPricePerM2: null }],
      });
      const cleared = await getPackageWorks();

      expect(set.status).toBe(200);
      const n = after.packages.find((p) => p.id === norm.id)!;
      expect([n.effectiveConstructionPercent, n.effectiveDesignPricePerM2]).toEqual([30, 80]);
      expect(after.packages.find((p) => p.id === budget.id)!.prices.pricePerM2).toBe(budget.prices.pricePerM2);
      expect(clear.status).toBe(200);
      expect(cleared.packages.find((p) => p.id === norm.id)!.effectiveConstructionPercent).toBe(baseline.defaults.constructionPercent);
    });
  });

  test('TC-A06 an out-of-range default is rejected with a 400', async () => {
    const baseline = await getPackageWorks();

    const res = await putPackageWorks({ defaults: { constructionPercent: -5, designPricePerM2: 50 } });

    expect(res.status).toBe(400);
    expect((await getPackageWorks()).defaults).toEqual(baseline.defaults);
  });

  test('TC-A01 PUT without a token is 401', async () => {
    const r = await raw('PUT', '/api/assortment/package-works', { body: '{}' });

    expect(r.status).toBe(401);
    expect(typeof (await adminToken())).toBe('string');
  });
});
