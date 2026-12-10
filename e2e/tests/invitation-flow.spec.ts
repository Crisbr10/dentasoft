import { BrowserContext, expect, test } from '@playwright/test';

import { createClinic, inventedClinic, inviteOwner, joinClinic, platformAccount } from '../support/clinic.ts';
import { Account, passKeycloak } from '../support/keycloak.ts';
import { attemptId, inventedAccount } from '../support/people.ts';

// The flow of M02-T08, as a person does it: nothing is created through the API or the database.
// Texts are the ones of frontend/src/assets/i18n/es.json; form fields are found by the name of
// their control, which does not change with the wording.

test('a clinic is created, and its owner dentist and a dentist join it by invitation', async ({
  page,
  browser,
}) => {
  // Six sign-ins with OTP: each code of a secret already used waits for the next 30 s period.
  test.setTimeout(300_000);
  const attempt = attemptId();
  const clinic = inventedClinic(attempt);
  const platform: Account = platformAccount();
  const administrator = inventedAccount('administradora', attempt);
  const dentist = inventedAccount('odontologa', attempt);
  const contexts: BrowserContext[] = [];
  const newPerson = async () => {
    const context = await browser.newContext();
    contexts.push(context);
    return context.newPage();
  };

  await test.step('the platform administrator signs in with password and OTP', async () => {
    await page.goto('/');
    const first = await passKeycloak(page, platform);
    // The very first sign-in of a stack configures the OTP; any later one must give its code.
    expect(first).toEqual(['password', first.includes('otp-setup') ? 'otp-setup' : 'otp']);
    await expect(page.getByRole('heading', { name: 'Clínicas', exact: true })).toBeVisible();

    // «Cerrar sesión» is in the user menu of the top bar.
    await page.getByRole('button', { name: /^Menú de usuario/ }).click();
    await page.getByRole('menuitem', { name: 'Cerrar sesión' }).click();
    await expect(page.locator('#username')).toBeVisible();
    const again = await passKeycloak(page, platform);
    expect(again).toEqual(['password', 'otp']);
    await expect(page.getByRole('heading', { name: 'Clínicas', exact: true })).toBeVisible();
  });

  await test.step('creates a clinic', async () => {
    await createClinic(page, clinic);
  });

  await test.step('invites the administrator of the clinic, who is also a dentist', async () => {
    await inviteOwner(page, clinic, administrator);
  });

  const administratorPage = await newPerson();
  await test.step('the administrator accepts the invitation of the email', async () => {
    await joinClinic(administratorPage, administrator, clinic.name, ['Administración de la clínica', 'Odontología']);
  });

  await test.step('the administrator invites a dentist', async () => {
    await administratorPage.getByRole('link', { name: 'Configuración' }).click();
    await administratorPage.getByRole('link', { name: 'Usuarios y roles' }).click();

    const form = administratorPage.getByRole('form', { name: 'Invitar a una persona' });
    await form.locator('[formcontrolname=email]').fill(dentist.email);
    await form.locator('[formcontrolname=firstName]').fill('Olivia');
    await form.locator('[formcontrolname=lastName]').fill('Odontóloga Prueba');
    await form.getByRole('option', { name: 'Odontología' }).click();
    await form.getByRole('button', { name: 'Enviar invitación' }).click();

    await expect(administratorPage.getByText(`Invitación enviada a ${dentist.email}.`)).toBeVisible();
    const row = administratorPage.locator('tr[data-user]').filter({ hasText: dentist.email });
    await expect(row.locator('[data-status]')).toHaveAttribute('data-status', 'PENDING');
  });

  await test.step('the dentist accepts the invitation of the email', async () => {
    await joinClinic(await newPerson(), dentist, clinic.name, ['Odontología']);
  });

  await test.step('both invitations show as accepted to who sent them', async () => {
    await administratorPage.reload();
    const row = administratorPage.locator('tr[data-user]').filter({ hasText: dentist.email });
    await expect(row).toContainText('Odontología');
    await expect(row.locator('[data-status]')).toHaveAttribute('data-status', 'ACTIVE');

    await page.reload();
    await page.getByRole('button', { name: `Gestionar ${clinic.name}` }).click();
    await expect(page.getByText('El administrador aceptó la invitación')).toBeVisible();
  });

  await Promise.all(contexts.map((context) => context.close()));
});
