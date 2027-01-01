import { mkdirSync } from 'node:fs';
import { join } from 'node:path';

import { expect, Page, test } from '@playwright/test';

import { createClinic, inventedClinic, inviteOwner, joinClinic, platformAccount } from '../support/clinic.ts';
import { passKeycloak } from '../support/keycloak.ts';
import { attemptId, inventedAccount } from '../support/people.ts';
import { Viewport } from '../support/screens.ts';

// The icons and the texts of the top bar share its middle line, with one clinic and with several
// (#329). Only a real browser lays them out. Texts are the ones of frontend/src/assets/i18n/es.json.

const VIEWPORTS: readonly Viewport[] = [
  { name: '1440x900', width: 1440, height: 900 },
  { name: 'tablet-1024x768', width: 1024, height: 768 },
  { name: 'movil-390x844', width: 390, height: 844 },
];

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

test('the icons and the texts of the top bar are aligned', { tag: '@screens' }, async ({ browser }, testInfo) => {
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

  const check = async (state: string) => {
    await page.goto('/');
    for (const viewport of VIEWPORTS) {
      await page.setViewportSize(viewport);
      await expect(name).toBeVisible();
      await expect(page.locator('[role=progressbar]')).toHaveCount(0);
      await page.evaluate(() => document.fonts.ready);
      for (const [part, offset] of Object.entries(await offsets(page))) {
        if (Math.abs(offset) > 1) problems.push(`${viewport.name} ${state}: ${part} is ${offset}px off`);
      }
      const folder = join(testInfo.project.outputDir, 'screens', viewport.name);
      mkdirSync(folder, { recursive: true });
      await page.screenshot({ path: join(folder, `barra-${state}.png`), animations: 'disabled' });
    }
  };

  await expect(button).not.toHaveAttribute('aria-haspopup');
  await check('una-clinica');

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
  // A long name still ends in an ellipsis.
  await expect(name).toHaveCSS('text-overflow', 'ellipsis');
  expect(await isCut()).toBe(true);

  await page.context().close();
  expect(problems).toEqual([]);
});
