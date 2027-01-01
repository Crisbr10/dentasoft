import { mkdirSync } from 'node:fs';
import { join } from 'node:path';

import { expect, Locator, Page, test } from '@playwright/test';

import { createClinic, inventedClinic, inviteOwner, joinClinic, platformAccount } from '../support/clinic.ts';
import { passKeycloak } from '../support/keycloak.ts';
import { attemptId, inventedAccount } from '../support/people.ts';
import { Viewport } from '../support/screens.ts';

// The icons and the texts of the top bar share its middle line, with one clinic and with several
// (#329, #332), and its parts never overlap nor leave it, however narrow it is (#331). Only a real
// browser lays them out. Texts are the ones of frontend/src/assets/i18n/es.json.

/** `names`: there is room for the names of the clinic and the user, and not only for their icons. */
const DESKTOP = { name: '1440x900', width: 1440, height: 900, names: true };
const PHONE = { name: 'movil-390x844', width: 390, height: 844, names: false };
const VIEWPORTS: readonly (Viewport & { readonly names: boolean })[] = [
  DESKTOP,
  { name: 'tablet-1024x768', width: 1024, height: 768, names: true },
  { name: 'tablet-768x1024', width: 768, height: 1024, names: true },
  PHONE,
  { name: 'movil-360x800', width: 360, height: 800, names: false },
];

/** The least a button measures where only its icon is left, in pixels. */
const MIN_BUTTON = 40;
/** The least the search measures: its icon and some letters. */
const MIN_SEARCH = 96;

/** The one `inviteOwner` gives to whoever it invites. */
const USER_NAME = 'Alba Administradora Prueba';

// The captures go to the pull request: with the font a clinic sees, as the ones of the guide.
test.use({
  launchOptions: {
    args: ['--lang=es-ES'],
    env: {
      ...(process.env as Record<string, string>),
      LANGUAGE: 'es_ES',
      FONTCONFIG_FILE: join(import.meta.dirname, '../support/fonts.conf'),
    },
  },
});

/** How far from the middle of the bar each visible part of it is, in pixels: below is positive. */
function offsets(page: Page): Promise<Record<string, number>> {
  return page.evaluate(() => {
    const bar = document.querySelector('.topbar')!;
    const box = bar.getBoundingClientRect();
    // Without the line under the bar, which is not part of the room its content has.
    const middle = box.top + bar.clientTop + bar.clientHeight / 2;
    const found: Record<string, number> = {};
    for (const [name, selector] of Object.entries({
      brand: '.topbar__brand',
      clinicIcon: 'app-clinic-menu button svg',
      clinicName: '.clinic-menu__name',
      search: 'app-patient-search input',
      helpIcon: '.topbar__help svg',
      userIcon: 'app-user-menu button svg',
      userName: '.user-menu__name',
    })) {
      const element = bar.querySelector(selector);
      if (!element) throw new Error(`${name} is not in the top bar`);
      // What is seen, the text or the drawing, and not the box around it.
      const range = document.createRange();
      range.selectNodeContents(element);
      const text = name === 'brand' || name.endsWith('Name');
      const { top, height } = (text ? range : element).getBoundingClientRect();
      if (height > 0) found[name] = Math.round((top + height / 2 - middle) * 100) / 100;
    }
    return found;
  });
}

/** What is wrong with the room of the visible parts of the bar, from left to right. */
function crowding(page: Page, names: boolean): Promise<string[]> {
  return page.evaluate(
    ({ names, minButton, minSearch }) => {
      const bar = document.querySelector('.topbar')!;
      const limits = bar.getBoundingClientRect();
      const found: string[] = [];
      let previous = { name: 'the edge of the bar', right: limits.left };
      for (const [name, selector] of Object.entries({
        menu: '.topbar__toggle',
        brand: '.topbar__brand',
        clinic: 'app-clinic-menu button',
        search: '.patient-search',
        help: '.topbar__help',
        user: 'app-user-menu button',
      })) {
        const element = bar.querySelector(selector);
        if (!element) throw new Error(`${name} is not in the top bar`);
        const box = element.getBoundingClientRect();
        if (box.width === 0) {
          if (name !== 'brand') found.push(`${name} is not visible`);
          continue;
        }
        // Side by side with nothing between them, two buttons are easy to confuse.
        if (box.left - previous.right < 1) found.push(`${name} touches ${previous.name}`);
        if (box.right > limits.right) found.push(`${name} leaves the bar`);
        if (box.top < limits.top || box.bottom > limits.bottom) found.push(`${name} is too high`);
        if (name === 'search' && box.width < minSearch) found.push(`search is ${box.width}px wide`);
        const button = element.matches('button');
        if (button && !names && Math.min(box.width, box.height) < minButton) {
          found.push(`${name} is ${box.width}x${box.height}px`);
        }
        // What is inside the button stays inside it.
        for (const part of button ? element.querySelectorAll('svg, span:not([class^=mat-])') : []) {
          const inner = part.getBoundingClientRect();
          if (inner.width > 0 && (inner.left < box.left || inner.right > box.right)) {
            found.push(`the content of ${name} leaves it`);
          }
        }
        previous = { name, right: box.right };
      }
      for (const selector of ['.clinic-menu__name', '.user-menu__name']) {
        const visible = bar.querySelector(selector)!.getBoundingClientRect().width > 0;
        if (visible !== names) found.push(`${selector} is ${visible ? 'visible' : 'hidden'}`);
      }
      return found;
    },
    { names, minButton: MIN_BUTTON, minSearch: MIN_SEARCH },
  );
}

/** The text is seen whole: no box around it cuts it, with or without an ellipsis. */
async function expectWhole(text: Locator): Promise<void> {
  await expect.soft(text).toBeVisible();
  if (!(await text.isVisible())) return;
  const cut = await text.evaluate((element) => {
    const range = document.createRange();
    range.selectNodeContents(element);
    const { left, right } = range.getBoundingClientRect();
    for (let box: Element | null = element; box; box = box.parentElement) {
      const { left: start, right: end } = box.getBoundingClientRect();
      const clips = getComputedStyle(box).overflowX !== 'visible';
      if (clips && (left < start - 1 || right > end + 1)) return box.className || box.tagName;
    }
    return left < 0 || right > document.documentElement.clientWidth ? 'the window' : null;
  });
  expect.soft(cut, `what cuts «${await text.textContent()}»`).toBeNull();
}

test('the parts of the top bar are aligned and have room', { tag: '@screens' }, async ({ browser }, testInfo) => {
  test.setTimeout(300_000);
  const attempt = attemptId();
  const clinic = inventedClinic(attempt);
  const second = inventedClinic(attemptId());
  const long = { ...second, name: `${second.name} de Odontología Integral y Ortodoncia` };
  const owner = inventedAccount('barra', attempt);
  const roles = ['Administración de la clínica', 'Odontología'];

  const platform = await (await browser.newContext()).newPage();
  await platform.goto('/');
  await passKeycloak(platform, platformAccount());
  await createClinic(platform, clinic);
  await inviteOwner(platform, clinic, owner);

  const page = await (await browser.newContext()).newPage();
  await joinClinic(page, owner, clinic.name, roles);

  const button = page.locator('app-clinic-menu button');
  const name = page.locator('.clinic-menu__name');
  const isCut = () => name.evaluate((element) => element.scrollWidth > element.clientWidth);
  const problems: string[] = [];

  const capture = async (viewport: Viewport, file: string) => {
    const folder = join(testInfo.project.outputDir, 'screens', viewport.name);
    mkdirSync(folder, { recursive: true });
    await page.screenshot({ path: join(folder, `barra-${file}.png`), animations: 'disabled' });
  };

  const check = async (state: string) => {
    await page.goto('/');
    for (const viewport of VIEWPORTS) {
      await page.setViewportSize(viewport);
      await expect(button).toBeVisible();
      await expect(page.locator('[role=progressbar]')).toHaveCount(0);
      await page.evaluate(() => document.fonts.ready);
      for (const [part, offset] of Object.entries(await offsets(page))) {
        if (Math.abs(offset) > 1) problems.push(`${viewport.name} ${state}: ${part} is ${offset}px off`);
      }
      for (const problem of await crowding(page, viewport.names)) {
        problems.push(`${viewport.name} ${state}: ${problem}`);
      }
      await capture(viewport, state);
    }
  };

  await expect(button).not.toHaveAttribute('aria-haspopup');
  await check('una-clinica');

  // With its icon alone, the name is still said, and it is seen by pressing it: with one clinic,
  // on the screen it leads to, which says it is the active one.
  await page.setViewportSize(PHONE);
  await expect(button).toHaveAttribute('aria-label', `Clínica activa: ${clinic.name}. Ver mis clínicas`);
  await button.click();
  await page.waitForURL('**/clinica');
  const active = page.locator('[data-clinic]').filter({ hasText: 'Clínica actual' });
  await expectWhole(active.getByText(clinic.name));
  await capture(PHONE, 'mis-clinicas');

  const user = page.locator('app-user-menu button');
  await expect(user).toHaveAttribute('aria-label', `Menú de usuario: ${USER_NAME}`);
  await user.click();
  await expect(page.getByRole('menuitem', { name: 'Cerrar sesión' })).toBeVisible();
  await expectWhole(page.locator('.mat-mdc-menu-panel').getByText(USER_NAME));
  await capture(PHONE, 'menu-usuario');
  await page.keyboard.press('Escape');

  await platform.goto('/');
  await createClinic(platform, long);
  await inviteOwner(platform, long, owner);
  await platform.context().close();
  await page.goto('/clinica');
  const invitation = page.locator('[data-invitation]').filter({ hasText: long.name });
  await invitation.getByRole('button', { name: 'Aceptar invitación' }).click();
  await expect(page.locator('[data-clinic]')).toHaveCount(2);

  await page.goto('/');
  await expect(button).toHaveAttribute('aria-haspopup', 'menu');
  if (!(await name.textContent())?.includes(clinic.name)) {
    await button.click();
    await page.getByRole('menuitemradio', { name: clinic.name }).click();
  }
  await expect(name).toHaveText(clinic.name);
  await check('varias-clinicas');

  await button.click();
  await page.getByRole('menuitemradio', { name: long.name }).click();
  await expect(name).toHaveText(long.name);
  await check('nombre-largo');
  // And between those widths, with the longest names: the names go at 40rem of bar, and no width
  // where something appears, the brand or a name, leaves the rest without room.
  for (let width = 320; width <= 1440; width += 32) {
    await page.setViewportSize({ width, height: 800 });
    const names = (await page.locator('.topbar').evaluate((bar) => bar.clientWidth)) - 24 >= 640;
    for (const problem of await crowding(page, names)) problems.push(`${width}px: ${problem}`);
  }

  await page.setViewportSize(PHONE);
  await button.click();
  await expectWhole(page.getByRole('menuitemradio', { name: long.name }).getByText(long.name));
  await capture(PHONE, 'menu-clinica');
  await page.getByRole('menuitem', { name: 'Clínicas e invitaciones' }).click();
  await expectWhole(active.getByText(long.name));
  await capture(PHONE, 'mis-clinicas-nombre-largo');

  // A long name still ends in an ellipsis.
  await page.setViewportSize(DESKTOP);
  await expect(name).toHaveCSS('text-overflow', 'ellipsis');
  expect(await isCut()).toBe(true);

  await page.context().close();
  expect(problems).toEqual([]);
});
