import { expect, Locator, Page } from '@playwright/test';

import { environment } from './env.ts';
import { Account, passKeycloak } from './keycloak.ts';
import { invitationLink } from './mailpit.ts';
import { inventedTaxId } from './people.ts';
import { platformAuthenticator } from './state.ts';

// Steps several flows share, done as a person does them: nothing is created through the API or
// the database. Texts are the ones of frontend/src/assets/i18n/es.json; form fields are found by
// the name of their control, which does not change with the wording.

/** An invented clinic of one attempt. */
export interface Clinic {
  readonly name: string;
  readonly legalName: string;
  readonly taxId: string;
}

export function inventedClinic(attempt: string): Clinic {
  return {
    name: `Clínica Prueba ${attempt}`,
    legalName: `Clínica Prueba ${attempt} S.L.`,
    taxId: inventedTaxId(),
  };
}

/** The platform administrator of the stack, whose OTP secret survives retries. */
export function platformAccount(): Account {
  return {
    email: environment.platformUser,
    password: environment.platformPassword,
    authenticator: platformAuthenticator.load(),
    // Kept before each code is sent: the retry of an attempt that fails later still signs in.
    onCode: (authenticator) => platformAuthenticator.save(authenticator),
  };
}

/** On the platform's «Clínicas» screen: creates the clinic and checks it is active. */
export async function createClinic(page: Page, clinic: Clinic): Promise<void> {
  const form = page.getByRole('form', { name: 'Nueva clínica' });
  await form.locator('[formcontrolname=name]').fill(clinic.name);
  await form.locator('[formcontrolname=legalName]').fill(clinic.legalName);
  await form.locator('[formcontrolname=taxId]').fill(clinic.taxId);
  await form.getByRole('button', { name: 'Guardar' }).click();

  const row = rowOf(page, clinic);
  await expect(row).toContainText(clinic.name);
  await expect(row.locator('[data-status]')).toHaveAttribute('data-status', 'ACTIVE');
}

/** By its tax number: the clinics of the guide always have the same name. */
function rowOf(page: Page, clinic: Clinic): Locator {
  return page.locator('tr[data-clinic]').filter({ hasText: clinic.taxId });
}

/**
 * On the platform's «Clínicas» screen: invites the first administrator of the clinic, who is also
 * its dentist (M02-T13), the platform gives both roles at once, unless told otherwise.
 */
export async function inviteOwner(page: Page, clinic: Clinic, owner: Account, dentist = true): Promise<void> {
  await rowOf(page, clinic).getByRole('button', { name: `Gestionar ${clinic.name}` }).click();
  const form = page.getByRole('form', { name: 'Primer administrador' });
  await form.locator('[formcontrolname=email]').fill(owner.email);
  await form.locator('[formcontrolname=firstName]').fill('Alba');
  await form.locator('[formcontrolname=lastName]').fill('Administradora Prueba');
  if (dentist) {
    await form.getByRole('option', { name: 'Odontología' }).click();
  }
  await form.getByRole('button', { name: 'Enviar invitación' }).click();

  await expect(page.getByText('Pendiente de aceptar')).toBeVisible();
}

/**
 * The person accepts the invitation of the email: password and OTP in Keycloak, then the clinic.
 * The invitation and the membership show every one of `roles`.
 */
export async function joinClinic(page: Page, account: Account, clinicName: string, roles: string[]) {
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
