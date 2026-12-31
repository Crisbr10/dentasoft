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
    const register = dentist.getByRole('link', { name: 'Nuevo paciente' });
    // A button of Material that is a link keeps its own colour.
    await expect(register).toHaveCSS('color', 'rgb(255, 255, 255)');
    await expect(register).toHaveCSS('text-decoration-line', 'none');
    await register.click();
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

  const breadcrumbs = dentist.getByRole('navigation', { name: 'Migas de pan' });
  await test.step('the breadcrumbs have the colours of DESIGN.md, not those of the browser', async () => {
    // The list was already visited. The browser does not tell a script the colour of a visited link:
    // the captures of the guide show it.
    const list = breadcrumbs.getByRole('link', { name: 'Pacientes', exact: true });
    await expect(list).toHaveCSS('color', 'rgb(15, 118, 110)');
    await expect(list).toHaveCSS('text-decoration-line', 'underline');
    await list.hover();
    await expect(list).toHaveCSS('color', 'rgb(17, 94, 89)');
    // The focus is only marked for the keyboard.
    await dentist.keyboard.press('Shift');
    await list.focus();
    await expect(list).toHaveCSS('outline', '2px solid rgb(15, 118, 110)');

    const current = breadcrumbs.getByRole('link', { name: fullName });
    await current.hover();
    await expect(current).toHaveCSS('color', 'rgb(15, 23, 42)');
    await expect(current).toHaveCSS('text-decoration-line', 'none');
  });

  await test.step('finds the patient and opens the record again, with the alert', async () => {
    // The way back to the list is the breadcrumb of the record.
    await breadcrumbs.getByRole('link', { name: 'Pacientes', exact: true }).click();
    await search.getByRole('searchbox', { name: 'Buscar paciente' }).fill(patient.nationalId);
    await search.getByRole('button', { name: 'Buscar' }).click();
    await dentist.getByRole('link', { name: fullName }).click();

    await expect(dentist.getByRole('heading', { name: fullName })).toBeVisible();
    await expect(alert).toContainText('Alergias graves: Penicilina');
  });

  // The search of the top bar goes from one record to another without leaving the screen.
  const jumpTo = async (family: string, name: string) => {
    await dentist.getByRole('combobox', { name: 'Buscar paciente por nombre' }).fill(family);
    await dentist.getByRole('option', { name }).click();
  };
  const other = { given: 'Marta', family: `Distinta ${attempt}` };
  const otherName = `${other.family}, ${other.given}`;

  await test.step('a late answer of one patient never lands on the record of another (#293)', async () => {
    const patientId = new URL(dentist.url()).pathname.split('/').at(-1)!;
    await dentist.goto('/pacientes/nuevo');
    const form = dentist.getByRole('form', { name: 'Datos del nuevo paciente' });
    await form.locator('[formcontrolname=givenName]').fill(other.given);
    await form.locator('[formcontrolname=familyName]').fill(other.family);
    await form.getByRole('button', { name: 'Dar de alta' }).click();
    await expect(dentist.getByRole('heading', { name: otherName })).toBeVisible();
    await expect(alert).toContainText('Alergias: no consta.');

    // One at a time: the clinical data are only read once the patient is known (#302).
    for (const held of ['patient', 'clinical'] as const) {
      const path = `/patients/${patientId}${held === 'clinical' ? '/clinical' : ''}`;
      const isRead = (url: URL) => url.pathname.endsWith(path);
      // From here on, that read of the first patient's record waits until it is released.
      let release = (): void => undefined;
      const released = new Promise<void>((resolve) => (release = resolve));
      await dentist.route(isRead, async (route) => {
        await released;
        await route.continue();
      });
      const late = dentist.waitForResponse(
        (response) => response.request().method() === 'GET' && isRead(new URL(response.url())),
      );

      await jumpTo(patient.family, fullName);
      await expect(dentist).toHaveURL(new RegExp(`/pacientes/${patientId}$`));
      // Nothing of the previous patient stays while the next one loads.
      if (held === 'patient') {
        await expect(dentist.getByRole('heading', { name: 'Ficha del paciente' })).toBeVisible();
        await expect(alert).toHaveCount(0);
      } else {
        await expect(dentist.getByRole('heading', { name: fullName })).toBeVisible();
        await expect(alert).toHaveText('Comprobando alergias…');
      }
      await expect(dentist.getByRole('heading', { name: otherName })).toHaveCount(0);

      await jumpTo(other.family, otherName);
      await expect(dentist.getByRole('heading', { name: otherName })).toBeVisible();
      await expect(alert).toContainText('Alergias: no consta.');

      release();
      const response = await late;
      expect(response.status()).toBe(200);
      await response.finished();
      // Two frames: the application has had the time to draw them, had it kept them.
      await dentist.evaluate(
        () => new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(done))),
      );
      await expect(dentist.getByRole('heading', { name: otherName })).toBeVisible();
      await expect(dentist.getByRole('heading', { name: fullName })).toHaveCount(0);
      await expect(alert).toContainText('Alergias: no consta.');
      await expect(alert).not.toContainText('Penicilina');
      await dentist.unroute(isRead);
    }
  });

  await test.step('going to another record asks before losing what is half written (#296)', async () => {
    const clinicalTab = dentist.getByRole('tab', { name: 'Antecedentes y alergias' });
    const history = dentist.getByRole('form', { name: 'Antecedentes', exact: true });
    const conditions = history.locator('[formcontrolname=conditions]');
    const question = dentist.getByRole('alertdialog', { name: 'Cambios sin guardar' });
    await clinicalTab.click();
    await conditions.fill('Texto inventado a medias');

    await jumpTo(patient.family, fullName);
    await expect(question).toContainText('Antecedentes y alergias');
    await expect(question).not.toContainText('Texto inventado');
    // Behind the question the record is still the same one.
    await expect(dentist.getByRole('heading', { name: otherName, includeHidden: true })).toBeVisible();
    await question.getByRole('button', { name: 'Cancelar' }).click();
    await expect(question).toHaveCount(0);
    await expect(dentist.getByRole('heading', { name: otherName })).toBeVisible();
    await expect(conditions).toHaveValue('Texto inventado a medias');

    await jumpTo(patient.family, fullName);
    await question.getByRole('button', { name: 'Salir sin guardar' }).click();
    await expect(dentist.getByRole('heading', { name: fullName })).toBeVisible();
    await expect(alert).toContainText('Alergias graves: Penicilina');

    // Nothing was saved, and the form of the next record holds nothing of it.
    await clinicalTab.click();
    await expect(conditions).toHaveValue('');
  });

  await test.step('a save that fails after leaving is told on the next screen (#296)', async () => {
    let fail = (): void => undefined;
    const failed = new Promise<void>((resolve) => (fail = resolve));
    await dentist.route(
      (url) => url.pathname.endsWith('/medical-history'),
      async (route) => {
        await failed;
        await route.abort();
      },
    );
    const history = dentist.getByRole('form', { name: 'Antecedentes', exact: true });
    await history.locator('[formcontrolname=conditions]').fill('Texto inventado');
    await history.getByRole('button', { name: 'Guardar antecedentes' }).click();
    await jumpTo(other.family, otherName);
    await dentist
      .getByRole('alertdialog', { name: 'Guardando los cambios' })
      .getByRole('button', { name: 'Salir sin esperar' })
      .click();
    await expect(dentist.getByRole('heading', { name: otherName })).toBeVisible();

    fail();
    const notice = dentist.getByRole('alert').filter({ hasText: 'puede haberse guardado o no' });
    await expect(notice).toBeVisible();
    await expect(notice).not.toContainText(patient.family);
    await notice.getByRole('link', { name: 'Abrir esa ficha' }).click();
    await expect(dentist.getByRole('heading', { name: fullName })).toBeVisible();
    await expect(notice).toHaveCount(0);
  });

  await context.close();
});
