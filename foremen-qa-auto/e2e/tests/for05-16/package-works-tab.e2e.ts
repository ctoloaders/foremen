import { afterEach, beforeEach, describe, test } from '@e2e-dev/web';
import { expect } from 'e2e';
import { allWorks, getPackageWorks, num, pickCell, restore, round2, type PwResponse } from './support.js';

// FOR-05-16 Part B (UI): the "Package works" tab. Source: test-cases.md TC-B01..B03.
// Repeatability: the snapshot taken in beforeEach is restored through the API in afterEach.
describe('FOR-05-16 package works tab', { tags: ['for-05-16', 'ui'], session: 'admin' }, () => {
  let baseline: PwResponse;
  let cell: { pkgId: number; workId: number; volume: number; price: number };

  beforeEach(async ({ app, screen }) => {
    baseline = await getPackageWorks();
    const pkg = baseline.packages[0];
    const { work, volume } = pickCell(baseline, pkg.id);
    cell = { pkgId: pkg.id, workId: work.workItemId, volume, price: work.catalogPriceNet };

    await app.open('/assortment?tab=package-works');
    await screen.getByTestId('package-works-table').waitFor();
  });

  afterEach(async () => {
    await restore(baseline);
  });

  const input = (screen: any) => screen.getByTestId(`package-works-cell-${cell.pkgId}-${cell.workId}`);
  const footerWorks = (screen: any) => screen.getByTestId(`package-works-footer-worksNet-${cell.pkgId}`);

  test('TC-B01 the tab is reachable from the assortment page tab bar', async ({ app, screen }) => {
    await app.open('/assortment');

    await screen.getByTestId('assortment-tab-package-works').tap();

    await expect(screen.getByTestId('package-works-table')).toBeVisible();
  });

  test('TC-B01 every work row has a unit and a column per active package', async ({ screen }) => {
    const work = allWorks(baseline).find((w) => w.workItemId === cell.workId)!;

    await expect(screen.getByTestId('package-works-unit-header')).toBeVisible();
    await expect(screen.getByTestId(`package-works-unit-${cell.workId}`)).toHaveText(work.unit ?? '');
    for (const p of baseline.packages) {
      await expect(screen.getByRole('columnheader', p.name)).toBeVisible();
    }
  });

  test('TC-B01 a seeded volume is shown in its cell', async ({ screen }) => {
    await expect(input(screen)).toBeVisible();

    expect(num(await input(screen).inputValue())).toBe(cell.volume);
  });

  test('TC-B02 the footer shows the saved works subtotal and price per m2 of each package', async ({ screen }) => {
    await expect(footerWorks(screen)).toBeVisible();

    for (const p of baseline.packages) {
      const worksNet = num(await screen.getByTestId(`package-works-footer-worksNet-${p.id}`).textContent());
      const price = num(await screen.getByTestId(`package-works-footer-pricePerM2-${p.id}`).textContent());
      expect(worksNet, `${p.code} worksNet`).toBeCloseTo(p.prices.worksNet, 1);
      expect(price, `${p.code} pricePerM2`).toBeCloseTo(p.prices.pricePerM2, 1);
    }
  });

  test('TC-B03 staging an edit highlights the cell and recalculates the footer locally', async ({ screen }) => {
    const before = num(await footerWorks(screen).textContent());

    await input(screen).fill(String(cell.volume + 1));

    await expect(input(screen)).toHaveAttribute('data-changed', 'true');
    await expect.poll(async () => num(await footerWorks(screen).textContent())).toBeCloseTo(round2(before + cell.price), 1);
    await expect(screen.getByTestId('package-works-save')).toBeEnabled();
    await expect(screen.getByTestId('package-works-cancel')).toBeEnabled();
  });

  test('TC-B03 a staged edit is not sent to the server before Save', async ({ screen }) => {
    await input(screen).fill(String(cell.volume + 1));
    await expect(input(screen)).toHaveAttribute('data-changed', 'true');

    const saved = allWorks(await getPackageWorks()).find((w) => w.workItemId === cell.workId)!.volumes[String(cell.pkgId)];

    expect(saved).toBe(cell.volume);
  });

  test('TC-B03 Cancel restores the value and the footer', async ({ screen }) => {
    const before = num(await footerWorks(screen).textContent());
    await input(screen).fill(String(cell.volume + 1));
    await expect(input(screen)).toHaveAttribute('data-changed', 'true');

    await screen.getByTestId('package-works-cancel').tap();

    await expect(screen.getByTestId('package-works-save')).toBeDisabled();
    expect(num(await input(screen).inputValue())).toBe(cell.volume);
    await expect.poll(async () => num(await footerWorks(screen).textContent())).toBe(before);
  });

  test('TC-B03 an invalid volume shows an error and blocks Save', async ({ screen }) => {
    await input(screen).fill('-1');

    await expect(screen.getByTestId(`package-works-error-${cell.pkgId}:${cell.workId}`)).toBeVisible();
    await expect(input(screen)).toHaveAttribute('aria-invalid', 'true');
    await expect(screen.getByTestId('package-works-save')).toBeDisabled();
  });

  test('TC-B03 a volume with four decimals blocks Save', async ({ screen }) => {
    await input(screen).fill('1.2345');

    await expect(input(screen)).toHaveAttribute('aria-invalid', 'true');
    await expect(screen.getByTestId('package-works-save')).toBeDisabled();
  });

  test('TC-B03 Save persists the volume and it survives a reload', async ({ app, screen }) => {
    await input(screen).fill(String(cell.volume + 1));

    await screen.getByTestId('package-works-save').tap();
    await expect(screen.getByTestId('package-works-save')).toBeDisabled();
    await app.open('/assortment?tab=package-works');

    await expect(input(screen)).toBeVisible();
    expect(num(await input(screen).inputValue())).toBe(cell.volume + 1);
    const saved = allWorks(await getPackageWorks()).find((w) => w.workItemId === cell.workId)!.volumes[String(cell.pkgId)];
    expect(saved).toBe(cell.volume + 1);
  });
});
