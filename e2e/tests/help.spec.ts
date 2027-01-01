import { expect, Page, test } from '@playwright/test';

import { environment } from '../support/env.ts';
import {
  blocking,
  captureScreen,
  checkAccessibility,
  openScreen,
  Screen,
  Viewport,
} from '../support/screens.ts';

// The Help (M00-T25, ADR 0046) in a real browser and in the image that is deployed: without a
// session, with the keyboard, on a tablet, on paper and when something is not downloaded. Texts are
// the ones of frontend/src/assets/i18n/es.json and docs/guia/dar-una-cita.md.

const GUIDE = '/ayuda/dar-una-cita';
const TITLE = 'Dar una cita y buscar un hueco';

const VIEWPORTS: readonly Viewport[] = [
  { name: '1440x900', width: 1440, height: 900 },
  { name: 'tablet-1024x768', width: 1024, height: 768 },
  { name: 'tablet-768x1024', width: 768, height: 1024 },
  { name: 'movil-390x844', width: 390, height: 844 },
];

const heading = (page: Page, name: string, level?: number) =>
  page.getByRole('heading', { name, exact: true, level });
const search = (page: Page) => page.getByRole('combobox', { name: 'Buscar en la Ayuda' });
const steps = (page: Page) => page.getByRole('main').locator('ol[role=list] > li');

const SCREENS: readonly Screen[] = [
  {
    name: 'ayuda-portada',
    open: '/ayuda',
    ready: (page) => [heading(page, '¿Qué quieres hacer?', 1), heading(page, 'Agenda', 3)],
  },
  {
    name: 'ayuda-pagina',
    open: GUIDE,
    ready: (page) => [heading(page, TITLE, 1), steps(page).first()],
  },
];

/** The captures below the fold are only downloaded on getting there. */
async function seeCaptures(page: Page): Promise<void> {
  for (const image of await page.locator('app-guide-capture img').all()) {
    await image.scrollIntoViewIfNeeded();
    await expect(image).toHaveJSProperty('complete', true);
    expect(
      await image.evaluate((element: HTMLImageElement) => element.naturalWidth),
    ).toBeGreaterThan(0);
  }
  await page.evaluate(() => window.scrollTo(0, 0));
}

test('opens without a session, asking only the application for its own files', async ({ page }) => {
  const origins = new Set<string>();
  const problems: string[] = [];
  page.on('request', (request) => origins.add(new URL(request.url()).origin));
  page.on('console', (message) => message.type() === 'error' && problems.push(message.text()));
  page.on('pageerror', (error) => problems.push(error.message));

  await page.goto('/ayuda');
  await expect(heading(page, '¿Qué quieres hacer?', 1)).toBeVisible();
  await page.getByRole('main').getByRole('link', { name: TITLE }).first().click();
  await expect(heading(page, TITLE, 1)).toBeVisible();
  await seeCaptures(page);
  await expect(page).toHaveTitle(`${TITLE} · Ayuda · Dentasoft`);
  await page.goto('/ayuda/no-existe');
  await expect(page.getByText('No encontramos esa guía.')).toBeVisible();

  expect([...origins]).toEqual([new URL(environment.appUrl).origin]);
  expect(problems).toEqual([]);

  // The rest of the application still asks for a session.
  await page.getByRole('link', { name: 'Volver a Dentasoft' }).click();
  await page.waitForURL((url) => url.href.startsWith(`${environment.authUrl}/realms/dentasoft/`));
});

test('finds a guide with the keyboard, without writing in the address what is typed', async ({
  page,
}) => {
  await page.goto('/ayuda');
  await expect(heading(page, '¿Qué quieres hacer?', 1)).toBeVisible();
  await page.keyboard.press('Control+k');
  await expect(search(page)).toBeFocused();

  // A word of the text, without its accent.
  await page.keyboard.type('NUMERO de historia');
  const found = page.getByRole('option', { name: TITLE });
  await expect(found).toBeVisible();
  expect(new URL(page.url()).search + new URL(page.url()).hash).toBe('');
  // Other guides have those words too: down to this one, wherever it is.
  const id = (await found.getAttribute('id')) ?? '';
  for (let presses = 0; presses < (await page.getByRole('option').count()); presses++) {
    const active = (await search(page).getAttribute('aria-activedescendant')) ?? '';
    if (active === id) break;
    await page.keyboard.press('ArrowDown');
    await expect(search(page)).not.toHaveAttribute('aria-activedescendant', active);
  }
  await expect(search(page)).toHaveAttribute('aria-activedescendant', id);
  await page.keyboard.press('Enter');
  await expect(heading(page, TITLE, 1)).toBeVisible();

  await page.keyboard.press('Control+k');
  await expect(search(page)).toBeFocused();
  await page.keyboard.press('Escape');

  // Past the bar and the menu of guides, in one step.
  const skip = page.getByRole('button', { name: 'Saltar al contenido' });
  await skip.focus();
  await expect(skip).toBeInViewport();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('main')).toBeFocused();

  const contents = page.getByRole('navigation', { name: 'En esta página' });
  await contents.getByRole('link', { name: 'Si algo no sale' }).focus();
  await page.keyboard.press('Enter');
  await expect(heading(page, 'Si algo no sale', 2)).toBeFocused();
  await expect(heading(page, 'Si algo no sale', 2)).toBeInViewport();
  await page.keyboard.press('Tab');
  const answers = page.locator('details');
  await expect(answers.first()).toHaveAttribute('open', '');
  await page.keyboard.press('Tab');
  await page.keyboard.press('Enter');
  await expect(answers.nth(1)).toHaveAttribute('open', '');
});

test(
  'is read whole on a desktop, a tablet and a phone',
  { tag: '@screens' },
  async ({ page }, testInfo) => {
    test.setTimeout(180_000);
    const failures: string[] = [];
    for (const viewport of VIEWPORTS) {
      await page.setViewportSize(viewport);
      for (const screen of SCREENS) {
        await openScreen(page, screen);
        await seeCaptures(page);
        const overflow = await page.evaluate(
          () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
        );
        if (overflow > 0) failures.push(`${viewport.name} ${screen.name}: ${overflow}px too wide`);
        const violations = await checkAccessibility(page, testInfo, viewport, screen);
        failures.push(
          ...violations.map(
            ({ id, example }) => `${viewport.name} ${screen.name}: ${id} ${example}`,
          ),
        );
        expect(blocking(violations)).toEqual([]);
        await captureScreen(page, testInfo, viewport, screen);
      }
      const menu = page.getByRole('navigation', { name: 'Guías de la Ayuda' });
      if (viewport.width >= 1024) {
        await expect(menu).toBeVisible();
      } else {
        await page.getByRole('button', { name: 'Todas las guías' }).click();
        const dialog = page.getByRole('dialog', { name: 'Todas las guías' });
        await dialog.getByRole('link', { name: TITLE }).click();
        await expect(dialog).toBeHidden();
      }
    }
    // Every finding of axe, not only the serious ones: the criterion of the task is none.
    expect(failures).toEqual([]);
  },
);

test('«Conviene saber» reads as the rest of the text, with only its icon and background in blue', async ({
  page,
}) => {
  await page.goto(GUIDE);
  await expect(steps(page).first()).toBeVisible();
  const colour = (selector: string, property: 'color' | 'backgroundColor') =>
    page
      .locator(selector)
      .first()
      .evaluate((element, name) => getComputedStyle(element)[name], property);
  const text = await colour('.blocks__steps .blocks__text', 'color');
  expect(await colour('.alert--info li .blocks__text', 'color')).toBe(text);
  expect(await colour('.alert__icon--info', 'color')).not.toBe(text);
  expect(await colour('.alert--info', 'backgroundColor')).not.toBe(
    await colour('body', 'backgroundColor'),
  );
});

test('says what was not downloaded, and brings it back on trying again', async ({
  page,
  context,
}) => {
  await page.goto('/ayuda');
  await expect(heading(page, '¿Qué quieres hacer?', 1)).toBeVisible();
  await context.setOffline(true);

  await search(page).fill('urgencia');
  await expect(page.getByText('No se ha podido descargar el buscador.')).toBeVisible();
  await page.keyboard.press('Escape');
  await page.getByRole('main').getByRole('link', { name: TITLE }).first().click();
  const notice = page.getByRole('alert');
  await expect(heading(page, TITLE, 1)).toBeVisible();
  const retry = notice.getByRole('button', { name: 'Reintentar' });
  // Its last step is to ask the server for anything: until that fails, this try has not ended.
  const ended = page.waitForEvent('requestfailed', (request) =>
    request.url().endsWith('/config.json'),
  );
  await retry.click();
  await ended;
  // Still offline: the notice stays, not the error page of the browser.
  await expect(retry).toBeVisible();

  await context.setOffline(false);
  await retry.click();
  await expect(steps(page).first()).toBeVisible();
});

test('gets the new version when the old files are gone', async ({ page }) => {
  await page.goto('/ayuda');
  await expect(heading(page, '¿Qué quieres hacer?', 1)).toBeVisible();
  // What a tab open since before a deployment finds: the server answers, but not with these files.
  await page.route(/\/chunk-.*\.js$/, (route) => route.fulfill({ status: 404 }));
  await page.route(/\/media\/guia\//, (route) => route.fulfill({ status: 404 }));
  await page.getByRole('main').getByRole('link', { name: TITLE }).first().click();
  const retry = page.getByRole('button', { name: 'Reintentar' });
  await expect(retry).toBeVisible();

  await page.unroute(/\/chunk-.*\.js$/);
  const reloaded = page.waitForEvent('load');
  // The retry itself may be enough, depending on what the browser remembers.
  await retry.click();
  await Promise.race([reloaded, steps(page).first().waitFor()]);
  await expect(steps(page).first()).toBeVisible();

  const broken = page
    .getByRole('status')
    .filter({ hasText: 'No se ha podido descargar esta captura' });
  await expect(broken.first()).toContainText('el botón «Dar cita» marcado');
  await page.unroute(/\/media\/guia\//);
  await broken.first().getByRole('button', { name: 'Reintentar' }).click();
  await expect(page.locator('app-guide-capture img').first()).toBeVisible();
});

test('prints the whole guide and nothing else', async ({ page }) => {
  await page.goto(GUIDE);
  await expect(steps(page).first()).toBeVisible();
  // The dialog of the browser would stop the test: what matters is that it is asked for, and when.
  await page.evaluate(() => {
    window.print = () => {
      const images = [...document.querySelectorAll('img')];
      document.body.dataset['printed'] = String(images.every((image) => image.naturalWidth > 0));
    };
  });
  await page.getByRole('button', { name: 'Imprimir esta guía' }).click();
  await expect(page.locator('body')).toHaveAttribute('data-printed', 'true');

  await page.emulateMedia({ media: 'print' });
  await expect(page.getByRole('link', { name: 'Volver a Dentasoft' })).toBeHidden();
  await expect(page.getByRole('navigation', { name: 'Guías de la Ayuda' })).toBeHidden();
  await expect(heading(page, TITLE, 1)).toBeVisible();
  // A box with its own scroll would leave everything after the first sheet out.
  const pdf = (await page.pdf({ format: 'A4' })).toString('latin1');
  expect(pdf.match(/\/Type\s*\/Page\b/g)?.length ?? 0).toBeGreaterThan(2);
});
