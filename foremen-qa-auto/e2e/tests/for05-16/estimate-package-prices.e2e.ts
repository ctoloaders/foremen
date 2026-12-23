import { describe, test } from '@e2e-dev/web';
import { expect } from 'e2e';
import { adminToken, raw } from '../support/api.js';
import { num, RUN_ID, round2 } from './support.js';

// FOR-05-16 Part B (UI): the estimate header shows two prices (TC-B06, R4.7/R4.8).
// Data: a project pkg-{run-id} with a 20 m2 room and the "norm" package applied through the API.
// Teardown: the room is deleted, then the project (a project with rooms cannot be deleted).
interface Fixture {
  projectId: number;
  roomId: number;
}

const call = async (method: string, path: string, body?: unknown) => {
  const r = await raw(method, path, { token: await adminToken(), body: body === undefined ? undefined : JSON.stringify(body) });
  if (r.status >= 300) throw new Error(`${method} ${path} -> ${r.status} ${JSON.stringify(r.body).slice(0, 200)}`);
  return r.body;
};

const projectTest = test.extend<{ fx: Fixture }>({
  fx: async ({}, use) => {
    const name = `E2E-PKG16-${RUN_ID}`;
    const project = await call('POST', '/api/projects', { name, members: [] });
    const projectId = project.id as number;
    let roomId = 0;
    try {
      await call('PUT', `/api/projects/${projectId}`, { name, area: 50 });
      const saved = await call('POST', `/api/rooms/project/${projectId}/save?force=true`, {
        createList: [{ projectId, roomTypeId: 8, label: `Room-${RUN_ID}`, ceilingHeight: 2.6, floorArea: 20, wallArea: 50, perimeter: 18, doorCount: 1, windowCount: 0, doorHeight: 2, doorWidth: 0.9 }],
      });
      roomId = saved.created[0];
      await call('POST', `/api/estimates/project/${projectId}/assignments`, { edits: [{ kind: 'APPLY_PACKAGE', packageCode: 'norm' }] });
      await use({ projectId, roomId });
    } finally {
      if (roomId) await call('POST', `/api/rooms/project/${projectId}/save?force=true`, { deleteIds: [roomId] });
      await call('DELETE', `/api/projects/${projectId}`);
    }
  },
});

describe('FOR-05-16 estimate package prices', { tags: ['for-05-16', 'ui'], session: 'admin' }, () => {
  projectTest('TC-B06 the header shows the package price and the over-package price', async ({ app, screen, fx }) => {
    await app.open(`/projects/${fx.projectId}/estimate`);
    await screen.getByTestId('estimate-package-summary').waitFor();

    await expect(screen.getByTestId('estimate-package-two-prices')).toBeVisible();
    await expect(screen.getByTestId('estimate-package-price')).toBeVisible();
    await expect(screen.getByTestId('estimate-over-package-price')).toBeVisible();
  });

  projectTest('TC-B06 the package price equals the package price per m2 times the area', async ({ app, screen, fx }) => {
    const packages = (await call('GET', '/api/offer-packages')).content as Array<{ code: string; zlM2: number }>;
    const zl = packages.find((p) => p.code === 'norm')!.zlM2;
    await app.open(`/projects/${fx.projectId}/estimate`);
    await screen.getByTestId('estimate-package-two-prices').waitFor();

    const area = num(await screen.getByTestId('estimate-package-area').textContent());
    const price = num(await screen.getByTestId('estimate-package-price').textContent());

    expect(price).toBeCloseTo(round2(zl * area), 0);
  });

  projectTest('TC-B06 the stored price per m2 of the package matches the package works table', async ({ fx }) => {
    const tab = (await call('GET', '/api/assortment/package-works')) as { packages: Array<{ code: string; prices: { pricePerM2: number } }> };
    const packages = (await call('GET', '/api/offer-packages')).content as Array<{ code: string; zlM2: number }>;

    expect(packages.find((p) => p.code === 'norm')!.zlM2).toBeCloseTo(tab.packages.find((p) => p.code === 'norm')!.prices.pricePerM2, 2);
    expect(fx.projectId).toBeGreaterThan(0);
  });
});
