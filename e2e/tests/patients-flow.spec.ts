import { expect, test } from '@playwright/test';

import { createClinic, inventedClinic, inviteOwner, joinClinic, platformAccount } from '../support/clinic.ts';
import { passKeycloak } from '../support/keycloak.ts';
import { attemptId, inventedAccount, inventedTaxId } from '../support/people.ts';

// The main flow of the patients' screens (M04-T06), as a dentist does it: search, register a
// patient, open their record and see the allergy alert in its header. The birth date is 03/04/1980,
// which a field in the browser's language would save as 4 March (#234). Only invented data; texts
// are the ones of frontend/src/assets/i18n/es.json.

test('a dentist registers a patient and sees the allergy alert of the record', async ({ page, browser }) => {
  // Two people sign up with OTP, and the platform administrator signs in with one.
  test.setTimeout(240_000);
  const attempt = attemptId();
  const clinic = inventedClinic(attempt);
  const owner = inventedAccount('odontologa', attempt);
  const patient = { given: 'Lucía', family: `Inventada ${attempt}`, nationalId: inventedTaxId() };
  const fullName = `${patient.family}, ${patient.given}`;

  await test.step('the platform creates a clinic and invites its owner dentist', async () => {
    await page.goto('/');
    await passKeycloak(page, platformAccount());
    await expect(page.getByRole('heading', { name: 'Clínicas', exact: true })).toBeVisible();
    await createClinic(page, clinic);
    await inviteOwner(page, clinic, owner);
  });

  const context = await browser.newContext();
  const dentist = await context.newPage();
  await test.step('the owner joins the clinic', async () => {
    await joinClinic(dentist, owner, clinic.name, ['Administración de la clínica', 'Odontología']);
  });

  const search = dentist.getByRole('search', { name: 'Buscar pacientes' });
  await test.step('searches the patient, who is not there yet', async () => {
    await dentist.getByRole('link', { name: 'Pacientes', exact: true }).click();
    await expect(dentist.getByRole('heading', { name: 'Pacientes', exact: true })).toBeVisible();
    await search.getByRole('searchbox', { name: 'Buscar paciente' }).fill(patient.family);
    await search.getByRole('button', { name: 'Buscar' }).click();
    await expect(dentist.getByText('No hay pacientes que coincidan con la búsqueda.')).toBeVisible();
    // The terms travel in the body of the request, never in the address.
    expect(dentist.url()).not.toContain(attempt);
  });

  await test.step('registers the patient and lands on the record, by its id only', async () => {
    await dentist.getByRole('link', { name: 'Nuevo paciente' }).click();
    const form = dentist.getByRole('form', { name: 'Datos del nuevo paciente' });
    await form.locator('[formcontrolname=givenName]').fill(patient.given);
    await form.locator('[formcontrolname=familyName]').fill(patient.family);
    await expect.poll(() => dentist.evaluate(() => navigator.language)).toBe('es-ES');
    await form.locator('[formcontrolname=birthDate]').fill('03/04/1980');
    await form.locator('[formcontrolname=nationalId]').fill(patient.nationalId);
    await form.locator('[formcontrolname=phone]').fill('600 000 002');
    await form.getByRole('button', { name: 'Dar de alta' }).click();

    await expect(dentist.getByRole('heading', { name: fullName })).toBeVisible();
    expect(new URL(dentist.url()).pathname).toMatch(/^\/pacientes\/[0-9a-f-]{36}$/);
    // 3 April, the day typed, in the header and in the details.
    await expect(dentist.getByText('Fecha de nacimiento: 03/04/1980')).toBeVisible();
  });

  const alert = dentist.getByRole('region', { name: 'Aviso de alergias' });
  await test.step('the record warns that nobody has asked about allergies', async () => {
    await expect(alert).toContainText('Alergias: no consta.');
  });

  await test.step('a severe allergy shows in the header at once', async () => {
    await dentist.getByRole('tab', { name: 'Antecedentes y alergias' }).click();
    const add = dentist.getByRole('form', { name: 'Añadir una alergia' });
    await add.locator('[formcontrolname=substance]').fill('Penicilina');
    await add.getByRole('combobox', { name: 'Gravedad' }).click();
    await dentist.getByRole('option', { name: 'Grave', exact: true }).click();
    await add.getByRole('button', { name: 'Añadir alergia' }).click();

    await expect(dentist.getByText('Alergia añadida.')).toBeVisible();
    await expect(alert).toContainText('Alergias graves: Penicilina');
    await expect(alert).not.toContainText('no consta');
  });

  await test.step('finds the patient and opens the record again, with the alert', async () => {
    // The way back to the list is the breadcrumb of the record.
    await dentist
      .getByRole('navigation', { name: 'Migas de pan' })
      .getByRole('link', { name: 'Pacientes', exact: true })
      .click();
    await search.getByRole('searchbox', { name: 'Buscar paciente' }).fill(patient.nationalId);
    await search.getByRole('button', { name: 'Buscar' }).click();
    await dentist.getByRole('link', { name: fullName }).click();

    await expect(dentist.getByRole('heading', { name: fullName })).toBeVisible();
    await expect(alert).toContainText('Alergias graves: Penicilina');
  });

  await test.step('a late answer of one patient never lands on the record of another (#293)', async () => {
    const patientId = new URL(dentist.url()).pathname.split('/').at(-1)!;
    const other = { given: 'Marta', family: `Distinta ${attempt}` };
    const otherName = `${other.family}, ${other.given}`;
    await dentist.goto('/pacientes/nuevo');
    const form = dentist.getByRole('form', { name: 'Datos del nuevo paciente' });
    await form.locator('[formcontrolname=givenName]').fill(other.given);
    await form.locator('[formcontrolname=familyName]').fill(other.family);
    await form.getByRole('button', { name: 'Dar de alta' }).click();
    await expect(dentist.getByRole('heading', { name: otherName })).toBeVisible();
    await expect(alert).toContainText('Alergias: no consta.');

    // From here on, what the first patient's record reads waits until it is released.
    let release = (): void => undefined;
    const released = new Promise<void>((resolve) => (release = resolve));
    const reads = [`/patients/${patientId}`, `/patients/${patientId}/clinical`];
    const isRead = (url: URL) => reads.some((path) => url.pathname.endsWith(path));
    await dentist.route(isRead, async (route) => {
      await released;
      await route.continue();
    });
    const late = reads.map((path) =>
      dentist.waitForResponse(
        (response) =>
          response.request().method() === 'GET' && new URL(response.url()).pathname.endsWith(path),
      ),
    );

    // The search of the top bar goes from one record to another without leaving the screen.
    const jumpTo = async (family: string, name: string) => {
      await dentist.getByRole('combobox', { name: 'Buscar paciente por nombre' }).fill(family);
      await dentist.getByRole('option', { name }).click();
    };
    await jumpTo(patient.family, fullName);
    await expect(dentist).toHaveURL(new RegExp(`/pacientes/${patientId}$`));
    // Nothing of the previous patient stays while the next one loads.
    await expect(dentist.getByRole('heading', { name: 'Ficha del paciente' })).toBeVisible();
    await expect(dentist.getByRole('heading', { name: otherName })).toHaveCount(0);
    await expect(alert).toHaveCount(0);

    await jumpTo(other.family, otherName);
    await expect(dentist.getByRole('heading', { name: otherName })).toBeVisible();
    await expect(alert).toContainText('Alergias: no consta.');

    release();
    for (const response of await Promise.all(late)) {
      expect(response.status()).toBe(200);
      await response.finished();
    }
    // Two frames: the application has had the time to draw them, had it kept them.
    await dentist.evaluate(
      () => new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(done))),
    );
    await expect(dentist.getByRole('heading', { name: otherName })).toBeVisible();
    await expect(dentist.getByRole('heading', { name: fullName })).toHaveCount(0);
    await expect(alert).toContainText('Alergias: no consta.');
    await expect(alert).not.toContainText('Penicilina');
  });

  await context.close();
});
