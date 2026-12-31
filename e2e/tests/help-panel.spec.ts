import { join } from 'node:path';

import { expect, Page, test } from '@playwright/test';

import { addPractitioner, fillAppointment, InventedAgenda, prepareAgenda } from '../support/agenda.ts';
import { createClinic, inventedClinic, inviteOwner, joinClinic, platformAccount } from '../support/clinic.ts';
import { passKeycloak } from '../support/keycloak.ts';
import { attemptId, inventedAccount, inventedTaxId } from '../support/people.ts';
import { checkAccessibility, Viewport } from '../support/screens.ts';

// The Help beside the screens of the application, and over them (M00-T25, docs/guia/diseno.md): what
// is written stays, the screen behind is used or is out of reach, and the agenda fits what is left.
// Texts are the ones of frontend/src/assets/i18n/es.json and docs/guia/dar-una-cita.md.

const WIDE: Viewport = { name: '1440x900', width: 1440, height: 900 };
const LAPTOP: Viewport = { name: 'tablet-1024x768', width: 1024, height: 768 };
const TABLET: Viewport = { name: 'tablet-768x1024', width: 768, height: 1024 };
const PHONE: Viewport = { name: 'movil-390x844', width: 390, height: 844 };
const VIEWPORTS = [WIDE, LAPTOP, TABLET, PHONE] as const;

const GUIDE = 'Dar una cita y buscar un hueco';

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

/** The clinic, its owner's session and what they gave: one for the whole file. */
let page: Page;
let agenda: InventedAgenda;
let recordPath: string;
let family: string;

test.beforeAll(async ({ browser }) => {
  test.setTimeout(300_000);
  const attempt = attemptId();
  const clinic = inventedClinic(attempt);
  const owner = inventedAccount('ayuda', attempt);
  family = `Inventada ${attempt}`;

  const platform = await (await browser.newContext()).newPage();
  await platform.goto('/');
  await passKeycloak(platform, platformAccount());
  await createClinic(platform, clinic);
  await inviteOwner(platform, clinic, owner);
  await platform.context().close();

  page = await (await browser.newContext({ viewport: WIDE })).newPage();
  await joinClinic(page, owner, clinic.name, ['Administración de la clínica', 'Odontología']);
  await page.goto('/pacientes/nuevo');
  const form = page.getByRole('form', { name: 'Datos del nuevo paciente' });
  await form.locator('[formcontrolname=givenName]').fill('Lucía');
  await form.locator('[formcontrolname=familyName]').fill(family);
  await form.locator('[formcontrolname=birthDate]').fill('06/05/1990');
  await form.locator('[formcontrolname=nationalId]').fill(inventedTaxId());
  await form.locator('[formcontrolname=phone]').fill('600 000 003');
  await form.getByRole('button', { name: 'Dar de alta' }).click();
  await expect(page).toHaveURL(/\/pacientes\/[0-9a-f-]{36}$/);
  recordPath = new URL(page.url()).pathname;
  agenda = await prepareAgenda(page, recordPath.replace('/pacientes/', ''));
  // Enough columns for the day not to fit beside the panel.
  for (const name of ['Dr. Bruno Prueba', 'Dra. Carla Prueba', 'Dr. Darío Prueba', 'Dra. Elsa Prueba', 'Dr. Fermín Prueba']) {
    await addPractitioner(page, name);
  }
});

test.afterAll(async () => {
  await page?.context().close();
});

const help = () => page.getByRole('banner').getByRole('button', { name: 'Ayuda', exact: true });
const panel = () => page.getByRole('dialog', { name: 'Ayuda', exact: true });
const guideTitle = () => panel().getByRole('heading', { name: GUIDE });
const isOver = () => panel().evaluate((dialog) => dialog.matches(':modal'));
const focusIsInside = () => panel().evaluate((dialog) => dialog.contains(document.activeElement));

async function openHelp(): Promise<void> {
  await help().click();
  await expect(panel()).toBeVisible();
}

/** Everything a screen reader finds on the page. */
async function spoken(): Promise<string[]> {
  const browser = await page.context().newCDPSession(page);
  const { nodes } = await browser.send('Accessibility.getFullAXTree');
  await browser.detach();
  return nodes.filter(({ ignored }) => !ignored).map(({ name }) => String(name?.value ?? ''));
}

/** Turns the tablet and resizes the window with the panel open, and ends with room for both. */
async function resizeAround(): Promise<void> {
  for (const [viewport, over] of [
    [TABLET, true],
    [LAPTOP, false],
    [PHONE, true],
    [WIDE, false],
  ] as const) {
    await page.setViewportSize(viewport);
    await expect.poll(isOver).toBe(over);
    await expect(panel()).toBeVisible();
  }
}

for (const { name, path, control, text } of [
  { name: 'the new patient', path: '/pacientes/nuevo', control: 'familyName', text: 'Apellido a medias' },
  { name: 'the new appointment', path: '/agenda/nueva', control: 'time', text: '10:35' },
]) {
  test(`${name}: opening, resizing and closing keep what is written, without a warning`, async () => {
    await page.setViewportSize(WIDE);
    await page.goto(path);
    if (path === '/agenda/nueva') {
      await fillAppointment(page, family, agenda.practitioner);
    }
    const field = page.locator(`[formcontrolname=${control}]`);
    await field.fill(text);
    // The very same field, and not another one filled again.
    await field.evaluate((element) => element.setAttribute('data-first', ''));

    await openHelp();
    await resizeAround();
    await help().click();
    await expect(panel()).toBeHidden();
    await expect(help()).toBeFocused();

    await expect(field).toHaveValue(text);
    await expect(field).toHaveAttribute('data-first', '');
    await expect(page.getByText('Hay cambios sin guardar')).toHaveCount(0);
    if (path === '/agenda/nueva') {
      const form = page.getByRole('form', { name: 'Datos de la nueva cita' });
      await expect(form.getByRole('combobox', { name: 'Paciente' })).toHaveValue(new RegExp(family));
      await expect(form.getByRole('combobox', { name: 'Profesional' })).toContainText(agenda.practitioner);
      return;
    }
    // Leaving for real still asks, also with the panel open.
    await openHelp();
    await page.getByRole('navigation').getByRole('link', { name: 'Agenda' }).click();
    await expect(page.getByText('Hay cambios sin guardar en esta página.')).toBeVisible();
    await page.getByRole('button', { name: 'Salir sin guardar' }).click();
    await expect(page).toHaveURL(/\/agenda$/);
    // And the panel has followed to the new screen.
    await expect(guideTitle()).toBeVisible();
  });
}

test('beside the screen, both are used', async () => {
  await page.setViewportSize(LAPTOP);
  await page.goto('/agenda/nueva');
  await expect(page.getByRole('form', { name: 'Datos de la nueva cita' })).toBeVisible();
  await openHelp();
  expect(await isOver()).toBe(false);
  expect(await focusIsInside()).toBe(true);
  await expect(guideTitle()).toBeVisible();
  expect(await spoken()).toEqual(expect.arrayContaining(['Nueva cita', GUIDE]));

  const time = page.locator('[formcontrolname=time]');
  await time.click();
  await page.keyboard.type('11:20');
  await expect(time).toHaveValue('11:20');
  // Its Escape is of the screen, not of the panel.
  await page.keyboard.press('Escape');
  await expect(panel()).toBeVisible();

  // Every link opens another tab.
  const links = await panel().getByRole('link').all();
  expect(links.length).toBeGreaterThan(1);
  for (const link of links) {
    await expect(link).toHaveAttribute('target', '_blank');
  }
  const opened = page.context().waitForEvent('page');
  await panel().getByRole('link', { name: 'Abrir la guía completa' }).click();
  const tab = await opened;
  await expect(tab.getByRole('heading', { name: GUIDE, level: 1 })).toBeVisible();
  await tab.close();
  await expect(time).toHaveValue('11:20');

  await panel().getByRole('button', { name: 'Cerrar la Ayuda' }).focus();
  await page.keyboard.press('Escape');
  await expect(panel()).toBeHidden();
  await expect(help()).toBeFocused();
});

test('over the screen, nothing behind is reached with the keyboard or a screen reader', async () => {
  await page.setViewportSize(TABLET);
  await page.goto('/agenda/nueva');
  const time = page.locator('[formcontrolname=time]');
  await expect(time).toBeVisible();
  await openHelp();
  expect(await isOver()).toBe(true);
  await expect(guideTitle()).toBeVisible();

  const stops = (await panel().locator('a, button').count()) + 3;
  for (const key of ['Tab', 'Shift+Tab']) {
    for (let stop = 0; stop < stops; stop++) {
      await page.keyboard.press(key);
      // Between the last and the first, the browser itself has it: never the screen.
      expect(
        await panel().evaluate((dialog) =>
          document.activeElement === document.body || dialog.contains(document.activeElement),
        ),
      ).toBe(true);
    }
  }
  await time.evaluate((field: HTMLElement) => field.focus());
  await expect(time).not.toBeFocused();
  const names = await spoken();
  expect(names).toContain(GUIDE);
  expect(names).not.toContain('Nueva cita');

  await page.mouse.click(100, 500);
  await expect(panel()).toBeHidden();
  await expect(help()).toBeFocused();

  await openHelp();
  await page.keyboard.press('Escape');
  await expect(panel()).toBeHidden();
  await expect(help()).toBeFocused();
});

/** What is wrong with the grid of the agenda: columns out of place, cut or out of reach. */
function gridProblems(): Promise<string[]> {
  return page.evaluate(() => {
    const problems: string[] = [];
    const all = (selector: string) => [...document.querySelectorAll<HTMLElement>(selector)];
    const near = (a: number, b: number) => Math.abs(a - b) <= 1;
    const grid = document.querySelector<HTMLElement>('.time-grid')!;
    const main = document.querySelector('main')!.getBoundingClientRect();
    const box = grid.getBoundingClientRect();
    if (box.left < main.left - 1 || box.right > main.right + 1) problems.push('the grid leaves the page');
    if (document.documentElement.scrollWidth > window.innerWidth) problems.push('the page is too wide');

    const names = all('.time-grid__name').map((name) => name.getBoundingClientRect());
    const columns = all('.time-grid__column');
    if (names.length !== columns.length) problems.push('a column without its name');
    columns.forEach((column, index) => {
      const { left, right, width } = column.getBoundingClientRect();
      const name = names[index];
      if (!name || !near(name.left, left) || !near(name.right, right)) problems.push(`name of column ${index}`);
      if (width < 143) problems.push(`column ${index} is ${width}px`);
      for (const slot of column.querySelectorAll('.time-grid__slot')) {
        const item = slot.getBoundingClientRect();
        if (item.left < left - 1 || item.right > right + 1 || item.width < 20) problems.push(`appointment of column ${index}`);
      }
    });
    const before = grid.scrollLeft;
    grid.scrollLeft = grid.scrollWidth;
    const last = columns.at(-1)!.getBoundingClientRect();
    if (last.right > grid.getBoundingClientRect().right + 1) problems.push('the last column is out of reach');
    grid.scrollLeft = before;
    return problems;
  });
}

for (const viewport of [WIDE, LAPTOP]) {
  for (const { view, columns } of [
    { view: 'Día por profesional', columns: 6 },
    { view: 'Semana', columns: 7 },
  ]) {
    test(`the agenda fits beside the panel: ${view} at ${viewport.width} px`, async () => {
      await page.setViewportSize(viewport);
      await page.goto('/agenda');
      const appointments = page.getByRole('application').getByRole('button', { name: new RegExp(family) });
      await expect(appointments.first()).toBeVisible();
      await page.getByRole('combobox', { name: 'Vista' }).click();
      await page.getByRole('option', { name: view, exact: true }).click();
      await expect(page.locator('.time-grid__column')).toHaveCount(columns);
      await expect(appointments).toHaveCount(2);
      const grid = page.locator('.time-grid');
      const place = async () => ({
        day: await page.getByRole('textbox', { name: 'Fecha' }).or(page.getByRole('combobox', { name: 'Fecha' })).inputValue(),
        top: await grid.evaluate((element) => element.scrollTop),
        // The rows keep their height, so the same position is the same hour.
        hours: await grid.evaluate((element) => element.scrollHeight),
      });
      await grid.evaluate((element) => (element.scrollTop = 1000));
      await grid.evaluate((element) => element.setAttribute('data-first', ''));
      const before = await place();
      const width = await grid.evaluate((element) => element.clientWidth);
      expect(await gridProblems()).toEqual([]);

      await openHelp();
      await expect.poll(() => grid.evaluate((element) => element.clientWidth)).toBeLessThan(width);
      expect(await gridProblems()).toEqual([]);
      expect(await place()).toEqual(before);

      await help().click();
      await expect(panel()).toBeHidden();
      await expect.poll(() => grid.evaluate((element) => element.clientWidth)).toBe(width);
      expect(await gridProblems()).toEqual([]);
      expect(await place()).toEqual(before);
      await expect(grid).toHaveAttribute('data-first', '');
    });
  }
}

test('explains a new version without loading the page again', async () => {
  await page.setViewportSize(LAPTOP);
  await page.goto('/agenda/nueva');
  const time = page.locator('[formcontrolname=time]');
  await time.fill('12:10');
  // What a tab open since before a deployment finds: the server answers, but not with these files.
  await page.route(/\/chunk-.*\.js$/, (route) => route.fulfill({ status: 404 }));
  try {
    await openHelp();
    await panel().getByRole('button', { name: 'Reintentar' }).click();
    const notice = panel().getByRole('alert');
    await expect(notice).toContainText('seguramente hay una versión nueva de Dentasoft');
    await expect(notice).toContainText('Guarda lo que estés haciendo y recarga la página.');
    await expect(notice.getByRole('button')).toHaveCount(0);
    const link = notice.getByRole('link', { name: 'Abrir la guía completa' });
    await expect(link).toHaveAttribute('href', '/ayuda/dar-una-cita');
    await expect(link).toHaveAttribute('target', '_blank');
    await expect(time).toHaveValue('12:10');
  } finally {
    await page.unroute(/\/chunk-.*\.js$/);
  }
});

test('the panel at every width, with its accessibility check', { tag: '@screens' }, async ({}, testInfo) => {
  test.setTimeout(240_000);
  const failures: string[] = [];
  const screens = [
    { name: 'panel-agenda', path: '/agenda', ready: () => page.getByRole('application') },
    { name: 'panel-agenda-nueva', path: '/agenda/nueva', ready: () => page.getByRole('form', { name: 'Datos de la nueva cita' }) },
    { name: 'panel-ficha', path: recordPath, ready: () => page.getByRole('region', { name: 'Aviso de alergias' }) },
  ];
  for (const viewport of VIEWPORTS) {
    await page.setViewportSize(viewport);
    for (const { name, path, ready } of screens) {
      await page.goto(path);
      await expect(ready()).toBeVisible();
      await openHelp();
      await expect(
        path === recordPath ? panel().getByText('No hay una guía de esta pantalla.') : guideTitle(),
      ).toBeVisible();
      await expect(page.locator('[role=progressbar]')).toHaveCount(0);
      const violations = await checkAccessibility(page, testInfo, viewport, { name, open: path, ready: () => [] });
      failures.push(...violations.map(({ id, example }) => `${viewport.name} ${name}: ${id} ${example}`));
      // As it is seen: the window, not the whole length of the screen.
      await page.screenshot({
        path: join(testInfo.project.outputDir, 'screens', viewport.name, `${name}.png`),
        animations: 'disabled',
      });
    }
  }
  expect(failures).toEqual([]);
});
