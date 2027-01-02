import { AxeBuilder } from '@axe-core/playwright';
import { expect, Page, test } from '@playwright/test';

import { addPractitioner } from '../support/agenda.ts';
import { createClinic, inventedClinic, inviteOwner, joinClinic, platformAccount } from '../support/clinic.ts';
import { passKeycloak } from '../support/keycloak.ts';
import { attemptId, inventedAccount } from '../support/people.ts';

// «Inicio» (M00-T29): the setup of a new clinic for its administrator, hidden and shown again, and
// what another role gets instead. Every step done until the first appointment is in
// guide-first-steps.spec.ts. Texts are the ones of frontend/src/assets/i18n/es.json.

const SETUP = '/api/v1/clinic/setup';

const heading = (page: Page, name: string) => page.getByRole('heading', { name, exact: true });
const home = (page: Page) =>
  page.getByRole('navigation', { name: 'Navegación principal' }).getByRole('link', { name: 'Inicio' });
const step = (page: Page, id: string) => page.locator(`app-setup-list [data-step=${id}]`);

async function accessible(page: Page): Promise<void> {
  const { violations } = await new AxeBuilder({ page }).analyze();
  expect(violations.map(({ id, nodes }) => `${id}: ${nodes[0]?.target.join(' ')}`)).toEqual([]);
}

test('a new clinic is set up from «Inicio», and the list is hidden and shown again', async ({ page, browser }) => {
  test.setTimeout(180_000);
  const attempt = attemptId();
  const clinic = inventedClinic(attempt);
  const owner = inventedAccount('inicio', attempt);
  const receptionist = inventedAccount('recepcion', attempt);

  await page.goto('/');
  await passKeycloak(page, platformAccount());
  await createClinic(page, clinic);
  await inviteOwner(page, clinic, owner, false);
  const admin = await (await browser.newContext()).newPage();
  await joinClinic(admin, owner, clinic.name, ['Administración de la clínica']);

  await test.step('a new clinic has everything pending, and the first step stands out', async () => {
    await admin.getByRole('link', { name: 'Empezar a trabajar' }).click();
    await expect(heading(admin, 'Pon en marcha tu clínica')).toBeVisible();
    await expect(admin.getByText('Pendiente', { exact: true })).toHaveCount(5);
    await expect(step(admin, 'OPENING_HOURS')).toHaveAttribute('aria-current', 'step');
    await accessible(admin);
  });

  await test.step('a step leads to its part of the screen, and is done on coming back', async () => {
    await admin.getByRole('link', { name: 'Añadir gabinetes' }).click();
    await expect(heading(admin, 'Gabinetes')).toBeFocused();
    await expect(heading(admin, 'Gabinetes')).toBeInViewport();
    const room = admin.getByRole('region', { name: 'Nuevo gabinete' });
    await room.locator('[formcontrolname=name]').fill('Gabinete Prueba');
    await room.getByRole('button', { name: 'Añadir gabinete' }).click();
    await expect(admin.getByText('Gabinete Prueba se ha añadido a los gabinetes.')).toBeVisible();

    await home(admin).click();
    await expect(step(admin, 'ROOMS')).toHaveAttribute('data-state', 'DONE');
    await expect(admin.getByText('1 de 5 hechos.')).toBeVisible();
  });

  await test.step('hidden with the keyboard, it is undone at once', async () => {
    await admin.getByRole('button', { name: 'Ocultar esta lista' }).focus();
    await admin.keyboard.press('Enter');
    const show = admin.getByRole('button', { name: 'Mostrar la puesta en marcha' });
    await expect(show).toBeFocused();
    await accessible(admin);
    await admin.keyboard.press('Enter');
    await expect(heading(admin, 'Pon en marcha tu clínica')).toBeFocused();
  });

  await test.step('hidden, it stays so on another computer, where nothing is asked', async () => {
    await admin.getByRole('button', { name: 'Ocultar esta lista' }).click();
    await expect(admin.getByRole('button', { name: 'Mostrar la puesta en marcha' })).toBeVisible();
    const other = await (await browser.newContext()).newPage();
    const asked: string[] = [];
    other.on('request', (request) => asked.push(new URL(request.url()).pathname));
    await other.goto('/');
    await passKeycloak(other, owner);
    await expect(other.getByRole('button', { name: 'Mostrar la puesta en marcha' })).toBeVisible();
    expect(asked).not.toContain(SETUP);
    await other.context().close();
  });

  await test.step('a receptionist has the shortcuts, and nothing is asked', async () => {
    await addPractitioner(admin, 'Dra. Alba Prueba');
    await admin.goto('/configuracion/usuarios');
    const form = admin.getByRole('form', { name: 'Invitar a una persona' });
    await form.locator('[formcontrolname=email]').fill(receptionist.email);
    await form.locator('[formcontrolname=firstName]').fill('Rita');
    await form.locator('[formcontrolname=lastName]').fill('Recepcionista Prueba');
    await form.getByRole('option', { name: 'Recepción' }).click();
    await form.getByRole('button', { name: 'Enviar invitación' }).click();
    await expect(admin.getByText(`Invitación enviada a ${receptionist.email}.`)).toBeVisible();

    const desk = await (await browser.newContext()).newPage();
    await joinClinic(desk, receptionist, clinic.name, ['Recepción']);
    const asked: string[] = [];
    desk.on('request', (request) => asked.push(new URL(request.url()).pathname));
    await desk.goto('/');
    await expect(desk.locator('app-shortcuts a')).toHaveCount(5);
    await accessible(desk);
    expect(asked).toContain('/api/v1/clinic/preferences');
    expect(asked).not.toContain(SETUP);

    // On its edge, not on its text.
    await desk.locator('app-shortcuts a').first().click({ position: { x: 4, y: 4 } });
    await expect(desk).toHaveURL(/\/agenda\/nueva$/);
    await desk.context().close();
  });

  await admin.context().close();
});
