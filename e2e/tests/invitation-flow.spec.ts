import { BrowserContext, expect, Page, test } from '@playwright/test';

import { environment } from '../support/env.ts';
import { Account, passKeycloak } from '../support/keycloak.ts';
import { invitationLink } from '../support/mailpit.ts';
import { attemptId, inventedAccount, inventedTaxId } from '../support/people.ts';
import { platformAuthenticator } from '../support/state.ts';

// The flow of M02-T08, as a person does it: nothing is created through the API or the database.
// Texts are the ones of frontend/src/assets/i18n/es.json; form fields are found by the name of
// their control, which does not change with the wording.

/**
 * The person accepts the invitation of the email: password and OTP in Keycloak, then the clinic.
 * The invitation and the membership show every one of `roles`.
 */
async function joinClinic(page: Page, account: Account, clinicName: string, roles: string[]) {
  await page.goto(await invitationLink(page.request, account.email));
  const setUp = await passKeycloak(page, account);
  // Keycloak decides the order; both must have been asked for.
  expect(setUp).toContain('new-password');
  expect(setUp).toContain('otp-setup');

  const invitation = page.locator('[data-invitation]').filter({ hasText: clinicName });
  await expect(invitation).toContainText(roles.join(', '));
  await invitation.getByRole('button', { name: 'Aceptar invitación' }).click();

  // Their only clinic, so the application chooses it without asking.
  const membership = page.locator('[data-clinic]').filter({ hasText: clinicName });
  await expect(membership).toContainText(roles.join(', '));
  await expect(membership).toContainText('Clínica actual');
  await expect(page.locator('[data-invitation]')).toHaveCount(0);
}

test('a clinic is created, and its owner dentist and a dentist join it by invitation', async ({
  page,
  browser,
}) => {
  // Six sign-ins with OTP: each code of a secret already used waits for the next 30 s period.
  test.setTimeout(300_000);
  const attempt = attemptId();
  const clinic = {
    name: `Clínica Prueba ${attempt}`,
    legalName: `Clínica Prueba ${attempt} S.L.`,
    taxId: inventedTaxId(),
  };
  const platform: Account = {
    email: environment.platformUser,
    password: environment.platformPassword,
    authenticator: platformAuthenticator.load(),
    // Kept before each code is sent: the retry of an attempt that fails later still signs in.
    onCode: (authenticator) => platformAuthenticator.save(authenticator),
  };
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

    await page.getByRole('button', { name: 'Cerrar sesión' }).click();
    await expect(page.locator('#username')).toBeVisible();
    const again = await passKeycloak(page, platform);
    expect(again).toEqual(['password', 'otp']);
    await expect(page.getByRole('heading', { name: 'Clínicas', exact: true })).toBeVisible();
  });

  await test.step('creates a clinic', async () => {
    const form = page.getByRole('form', { name: 'Nueva clínica' });
    await form.locator('[formcontrolname=name]').fill(clinic.name);
    await form.locator('[formcontrolname=legalName]').fill(clinic.legalName);
    await form.locator('[formcontrolname=taxId]').fill(clinic.taxId);
    await form.getByRole('button', { name: 'Guardar' }).click();

    const row = page.locator('tr[data-clinic]').filter({ hasText: clinic.name });
    await expect(row).toContainText(clinic.taxId);
    await expect(row.locator('[data-status]')).toHaveAttribute('data-status', 'ACTIVE');
  });

  // The owner of the clinic is also its dentist (M02-T13): the platform gives both roles at once.
  await test.step('invites the administrator of the clinic, who is also a dentist', async () => {
    await page.getByRole('button', { name: `Gestionar ${clinic.name}` }).click();
    const form = page.getByRole('form', { name: 'Primer administrador' });
    await form.locator('[formcontrolname=email]').fill(administrator.email);
    await form.locator('[formcontrolname=firstName]').fill('Alba');
    await form.locator('[formcontrolname=lastName]').fill('Administradora Prueba');
    await form.getByRole('option', { name: 'Odontología' }).click();
    await form.getByRole('button', { name: 'Enviar invitación' }).click();

    await expect(page.getByText('Pendiente de aceptar')).toBeVisible();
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
