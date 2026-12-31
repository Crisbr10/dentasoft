import { existsSync, mkdirSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';

import { expect, Locator, Page, test } from '@playwright/test';

import { addPractitioner, blockClinic, prepareSchedule } from '../support/agenda.ts';
import { createClinic, inventedClinic, inviteOwner, joinClinic, platformAccount } from '../support/clinic.ts';
import { BEFORE, writeReport } from '../support/guide-report.ts';
import { CHANGED_FOLDER, captureStep, surrounding, takeCapture } from '../support/guide.ts';
import { passKeycloak } from '../support/keycloak.ts';
import { attemptId, inventedAccount } from '../support/people.ts';

// Follows the pages of the user guide (docs/guia/) step by step, and takes their captures (ADR
// 0045). A page that changes its steps changes them here too.
//   bash infra/e2e/stack.sh guia     writes the captures that are new or look different
// Everything on a capture is invented and always the same: the people, and a Monday far away
// instead of today. The name of the clinic, which is another each time, stays out of them.

const MONDAY = { iso: '2030-01-07', text: '07/01/2030' };
/** Another Monday, on which the clinic is closed for a holiday. */
const HOLIDAY = '14/01/2030';
const PATIENT = { given: 'Lucía', family: 'Inventada Prueba', nationalId: '00000000T' };
const OTHER_PRACTITIONER = 'Dr. Bruno Prueba';

test.describe('the area of a capture', () => {
  const limits = { x: 100, y: 50, width: 900, height: 700 };

  test('has a margin around everything, in whole pixels', () => {
    const boxes = [
      { x: 300.4, y: 200.6, width: 50, height: 20 },
      { x: 400, y: 150, width: 100, height: 30 },
    ];
    expect(surrounding(boxes, limits)).toEqual({ x: 284, y: 134, width: 232, height: 103 });
  });

  test('never leaves the content of the screen', () => {
    expect(surrounding([{ x: 100, y: 50, width: 900, height: 700 }], limits)).toEqual(limits);
  });
});

test('a capture that is missing fails, and one that looks different is only reported', async ({ page }, testInfo) => {
  test.skip(testInfo.config.updateSnapshots === 'changed', 'It would write its capture in the guide');
  const name = 'prueba';
  const stored = testInfo.snapshotPath(name, 'boton.png');
  const reports = join(testInfo.project.outputDir, CHANGED_FOLDER);
  const reported = join(reports, name, 'boton.png');
  const mark = page.getByRole('button');
  const step = { page: name, step: 'boton', mark, around: [] };
  await page.setContent(
    '<main style="padding: 40px"><button style="font: 14px system-ui; width: 120px; text-align: left">Mas huecos</button></main>',
  );
  try {
    await expect(captureStep(page, testInfo, step)).rejects.toThrow('has no capture');

    mkdirSync(dirname(stored), { recursive: true });
    writeFileSync(stored, await takeCapture(page, step));
    await captureStep(page, testInfo, step);
    expect(existsSync(reported)).toBe(false);

    // The smallest changes of a text: an accent and a full stop.
    for (const text of ['Más huecos', 'Mas huecos.']) {
      await mark.evaluate((button) => (button.textContent = 'Mas huecos'));
      writeFileSync(stored, await takeCapture(page, step));
      await mark.evaluate((button, value) => (button.textContent = value), text);
      await captureStep(page, testInfo, step);
      expect(existsSync(reported), text).toBe(true);
      rmSync(reported);
    }
  } finally {
    // The report of the CI is only for the guide.
    for (const folder of [dirname(stored), join(reports, name), join(reports, BEFORE, name)]) {
      rmSync(folder, { recursive: true, force: true });
    }
    writeReport(reports);
  }
});

test('«Dar una cita y buscar un hueco»', { tag: '@guia' }, async ({ page, browser }, testInfo) => {
  // Two people sign up with OTP before the page starts.
  test.setTimeout(240_000);
  const attempt = attemptId();
  const clinic = inventedClinic(attempt);
  const owner = inventedAccount('guia', attempt);

  await test.step('a clinic with a patient, two practitioners, a room and a holiday', async () => {
    await page.goto('/');
    await passKeycloak(page, platformAccount());
    await createClinic(page, clinic);
    await inviteOwner(page, clinic, owner);
  });
  const context = await browser.newContext();
  const user = await context.newPage();
  // A step that cannot be followed says so at once, and not when the whole test runs out of time.
  user.setDefaultTimeout(15_000);
  await test.step('that opens on Monday mornings', async () => {
    await joinClinic(user, owner, clinic.name, ['Administración de la clínica', 'Odontología']);
    await registerPatient(user);
  });
  const { practitioner, room } = await prepareSchedule(user);
  await addPractitioner(user, OTHER_PRACTITIONER);
  await blockClinic(user, HOLIDAY);
  await expect(user.getByText('Bloqueo añadido. Queda fuera del periodo que se muestra.')).toBeVisible();

  const capture = (step: string, mark: Locator, ...around: Locator[]) =>
    captureStep(user, testInfo, { page: 'dar-una-cita', step, mark, around });
  const heading = (name: string) => user.getByRole('heading', { name, exact: true });
  const form = user.getByRole('form', { name: 'Datos de la nueva cita' });
  const field = (name: string) => form.getByRole('combobox', { name, exact: true });
  const control = (name: string) => form.locator(`[formcontrolname=${name}]`);
  const button = (name: string | RegExp) => user.getByRole('button', { name, exact: true });
  const give = form.getByRole('button', { name: 'Dar cita', exact: true });
  const choose = async (name: string, option: string) => {
    await field(name).click();
    await user.getByRole('option', { name: option, exact: true }).click();
  };
  const given = async () => {
    await expect(user.getByText('Cita dada.')).toBeVisible();
    await expect(user).toHaveURL(/\/agenda$/);
  };
  /** From the agenda to the form with everything but when: the first steps of the page. */
  const start = async (who: string, where?: string) => {
    await user.getByRole('link', { name: 'Dar cita' }).click();
    await field('Paciente').fill(PATIENT.family);
    await user.getByRole('option', { name: new RegExp(PATIENT.family) }).click();
    await choose('Tipo de visita', 'Revisión');
    await choose('Profesional', who);
    if (where) {
      await choose('Gabinete', where);
    }
  };
  const at = async (day: string, time: string) => {
    await control('day').fill(day);
    await control('time').fill(time);
    await give.click();
  };

  await test.step('steps 1 to 3: the patient and the visit', async () => {
    await user.goto(`/agenda?dia=${MONDAY.iso}`);
    const open = user.getByRole('link', { name: 'Dar cita' });
    await expect(user.getByRole('application', { name: /^Agenda/ })).toBeVisible();
    await capture('abrir', open, heading('Agenda'), user.getByRole('combobox', { name: 'Vista' }));
    await open.click();

    await field('Paciente').fill('Inventada');
    const found = user.getByRole('option', { name: new RegExp(PATIENT.family) });
    const trail = user.getByRole('main').getByRole('link', { name: 'Agenda', exact: true });
    await capture('paciente', found, trail, field('Tipo de visita'), field('Gabinete'));
    await found.click();
    await choose('Tipo de visita', 'Revisión');
    await choose('Profesional', practitioner);
    await choose('Gabinete', room);
  });

  await test.step('steps 4 to 6: a free slot', async () => {
    const search = button('Buscar huecos');
    await capture('buscar', search, heading('Fecha y hora'), control('durationMinutes'), control('from'));
    await search.click();
    const slot = form.getByRole('button', { name: '10:00', exact: true }).first();
    await capture('elegir', slot, heading('Buscar un hueco'), form.getByRole('list').first());
    await slot.click();
    await expect(control('time')).toHaveValue('10:00');
    await expect(form.getByText('Termina a las 10:30.')).toBeVisible();
  });

  await test.step('step 8: the appointment is given', async () => {
    await capture('dar', give, heading('Motivo y notas'), control('reason'));
    await give.click();
    await given();
    await expect(user.getByRole('button', { name: new RegExp(PATIENT.family) })).toHaveCount(1);
  });

  // Step 7 is optional and comes after step 8 on purpose: the extra slots it lists would move the
  // bottom bar in the capture of step 8. So it opens a second form of its own, and cancels it.
  await test.step('step 7: another search, and more slots', async () => {
    await start(practitioner, room);
    const slot = form.getByRole('button', { name: '09:30', exact: true }).first();
    await button('Buscar huecos').click();
    await expect(slot).toBeVisible();
    // Changing the search hides the slots until it is asked for again.
    await choose('Franja', 'Mañana');
    await expect(slot).toBeHidden();
    await button('Buscar huecos').click();
    await expect(slot).toBeVisible();
    const days = form.getByRole('list');
    const seen = await days.count();
    await button('Ver más huecos').click();
    await expect.poll(() => days.count()).toBeGreaterThan(seen);
    await form.getByRole('button', { name: 'Cancelar' }).click();
  });

  await test.step('what is missing is said, and so is a patient that was not chosen', async () => {
    await user.getByRole('link', { name: 'Dar cita' }).click();
    await field('Paciente').fill('Inventada');
    await field('Paciente').press('Escape');
    await give.click();
    await expect(form.getByText('Elige un paciente de la lista.')).toBeVisible();
    await expect(form.getByText('Revisa los campos marcados.')).toBeVisible();
    await form.getByRole('button', { name: 'Cancelar' }).click();
  });

  await test.step('without a schedule there are no slots, and a past hour asks first', async () => {
    await start(OTHER_PRACTITIONER);
    await button('Buscar huecos').click();
    await expect(form.getByText(/^\s*No hay huecos hasta el /)).toBeVisible();
    await at('07/01/2020', '10:00');
    const dialog = user.getByRole('alertdialog', { name: 'Revisa la hora de la cita' });
    await expect(dialog).toContainText('La cita queda en el pasado: esa hora ya ha pasado.');
    await button('Volver a la cita').click();
    await form.getByRole('button', { name: 'Cancelar' }).click();
  });

  await test.step('outside the hours it asks first', async () => {
    await start(practitioner);
    await at(MONDAY.text, '20:00');
    const dialog = user.getByRole('alertdialog', { name: 'Revisa la hora de la cita' });
    await expect(dialog).toContainText('La clínica está cerrada a esa hora.');
    await expect(dialog).toContainText('El profesional no trabaja a esa hora, según su horario.');
    await capture('fuera-de-horario', button('Dar cita igualmente'), dialog);
    await button('Dar cita igualmente').click();
    await given();
  });

  await test.step('on a block too, and going back keeps the form', async () => {
    await start(practitioner);
    await at(HOLIDAY, '10:00');
    const dialog = user.getByRole('alertdialog', { name: 'Revisa la hora de la cita' });
    await expect(dialog).toContainText('La clínica tiene un bloqueo a esa hora (Festivo).');
    await button('Volver a la cita').click();
    await expect(control('time')).toHaveValue('10:00');
    // Nor does the search offer that day.
    await control('from').fill(HOLIDAY);
    await button('Buscar huecos').click();
    await expect(user.getByRole('heading', { name: 'lunes, 21 de enero de 2030' })).toBeVisible();
    await expect(user.getByRole('heading', { name: 'lunes, 14 de enero de 2030' })).toHaveCount(0);
  });

  await test.step('a busy practitioner: only as a special case, with a reason', async () => {
    await user.goto(`/agenda?dia=${MONDAY.iso}`);
    await start(practitioner);
    await at(MONDAY.text, '10:00');
    const dialog = user.getByRole('alertdialog', { name: 'El profesional ya tiene una cita a esa hora' });
    await expect(dialog).toBeVisible();
    await dialog.getByLabel('Motivo del caso especial').fill('Dolor agudo');
    await capture('caso-especial', button('Dar igualmente como caso especial'), dialog);
    await button('Volver a la cita').click();
    await expect(form.getByText('Franja ocupada')).toBeVisible();
    await give.click();
    await button('Dar igualmente como caso especial').click();
    await expect(dialog.getByText('Este campo es obligatorio.')).toBeVisible();
    await dialog.getByLabel('Motivo del caso especial').fill('Dolor agudo');
    await button('Dar igualmente como caso especial').click();
    await given();
  });

  await test.step('a busy room: never, not even as a special case', async () => {
    await start(OTHER_PRACTITIONER, room);
    await at(MONDAY.text, '10:00');
    await button('Dar cita igualmente').click();
    await expect(form.getByText('Gabinete ocupado')).toBeVisible();
    await choose('Gabinete', 'Sin gabinete');
    await give.click();
    await button('Dar cita igualmente').click();
    await given();
  });
});

async function registerPatient(page: Page): Promise<void> {
  await page.goto('/pacientes/nuevo');
  const form = page.getByRole('form', { name: 'Datos del nuevo paciente' });
  await form.locator('[formcontrolname=givenName]').fill(PATIENT.given);
  await form.locator('[formcontrolname=familyName]').fill(PATIENT.family);
  await form.locator('[formcontrolname=birthDate]').fill('06/05/1990');
  await form.locator('[formcontrolname=nationalId]').fill(PATIENT.nationalId);
  await form.locator('[formcontrolname=phone]').fill('600 000 002');
  await form.getByRole('button', { name: 'Dar de alta' }).click();
  await expect(page).toHaveURL(/\/pacientes\/[0-9a-f-]{36}$/);
}
