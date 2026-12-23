import { afterEach, beforeEach, describe, test } from '@e2e-dev/web';
import { expect } from 'e2e';
import { getPackageWorks, num, restore, type PwResponse } from './support.js';

// FOR-05-16 Part B (UI): global defaults and per-package overrides. Source: test-cases.md TC-B04.
// Repeatability: the snapshot taken in beforeEach is restored through the API in afterEach.
describe('FOR-05-16 package works settings', { tags: ['for-05-16', 'ui'], session: 'admin' }, () => {
  let baseline: PwResponse;
  let normId: number;

  beforeEach(async ({ app, screen }) => {
    baseline = await getPackageWorks();
    normId = baseline.packages.find((p) => p.code === 'norm')!.id;

    await app.open('/assortment?tab=package-works');
    await screen.getByTestId('package-works-settings').waitFor();
  });

  afterEach(async () => {
    await restore(baseline);
  });

  const footerPrice = (screen: any, id: number) => screen.getByTestId(`package-works-footer-pricePerM2-${id}`);

  test('TC-B04 a construction override changes only that package footer', async ({ screen }) => {
    const budget = baseline.packages.find((p) => p.code === 'budget')!;
    const before = num(await footerPrice(screen, normId).textContent());

    await screen.getByTestId(`package-works-override-construction-${normId}`).fill('30');

    await expect(screen.getByTestId(`package-works-footer-construction-${normId}`)).toContainText('(30%)');
    expect(num(await footerPrice(screen, normId).textContent())).toBeGreaterThan(before);
    expect(num(await footerPrice(screen, budget.id).textContent())).toBeCloseTo(budget.prices.pricePerM2, 1);
  });

  test('TC-B04 saving the override persists it and clearing it returns the default', async ({ screen }) => {
    const field = screen.getByTestId(`package-works-override-construction-${normId}`);
    await field.fill('30');
    await screen.getByTestId('package-works-save').tap();
    await expect(screen.getByTestId('package-works-save')).toBeDisabled();
    await field.fill('');

    await screen.getByTestId('package-works-save').tap();
    await expect(screen.getByTestId('package-works-save')).toBeDisabled();

    await expect(screen.getByTestId(`package-works-footer-construction-${normId}`)).toContainText(`(${baseline.defaults.constructionPercent}%)`);
    const after = (await getPackageWorks()).packages.find((p) => p.id === normId)!;
    expect(after.constructionPercent).toBeNull();
  });

  test('TC-B04 a design price override recalculates the package price', async ({ screen }) => {
    const before = num(await footerPrice(screen, normId).textContent());

    await screen.getByTestId(`package-works-override-design-${normId}`).fill('80');

    await expect(screen.getByTestId(`package-works-footer-design-${normId}`)).toContainText('80');
    expect(num(await footerPrice(screen, normId).textContent())).toBeCloseTo(before + 30, 1);
  });

  test('TC-B04 a changed global default applies to packages without an override', async ({ screen }) => {
    const budget = baseline.packages.find((p) => p.code === 'budget')!;

    await screen.getByTestId('package-works-default-construction').fill('25');

    await expect(screen.getByTestId(`package-works-footer-construction-${budget.id}`)).toContainText('(25%)');
  });
});
