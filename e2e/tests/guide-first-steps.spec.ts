import { AxeBuilder } from '@axe-core/playwright';
import { expect, Locator, Page, test, TestInfo } from '@playwright/test';

import { Clinic, createClinic, inventedClinic, inviteOwner, platformAccount } from '../support/clinic.ts';
import { captureStep } from '../support/guide.ts';
import { Account, passKeycloak } from '../support/keycloak.ts';
import { invitationLink } from '../support/mailpit.ts';
import { attemptId, inventedAccount } from '../support/people.ts';
import { Authenticator } from '../support/totp.ts';

// Follows the pages of «Primeros pasos» of the user guide step by step, as guide.spec.ts does with
// the others, and takes their captures (ADR 0045). The clinics always have the same name here, as
// it is on the captures: their tax number tells them apart.

const CLINIC = 'Clínica Dental Prueba';
const OTHER_CLINIC = 'Clínica Dental Ejemplo';
const USER = 'Alba Administradora Prueba';
/** Always the same email, as it is on the captures. They never accept: each clinic invites them again. */
const DENTIST = {
  given: 'Bruno',
  family: 'Ejemplo Prueba',
  agenda: 'Dr. Bruno Ejemplo',
  email: 'bruno@clinica-e2e.test',
};
const ROOM = 'Gabinete 1';
const HOLIDAY = '14/01/2030';
const PATIENT = { given: 'Lucía', family: 'Inventada Prueba' };

const button = (page: Page, name: string) => page.getByRole('button', { name, exact: true });
const heading = (page: Page, name: string) => page.getByRole('heading', { name, exact: true });
const menu = (page: Page, name: string) =>
  page.getByRole('navigation', { name: 'Navegación principal' }).getByRole('link', { name, exact: true });

function named(name: string): Clinic {
  return { ...inventedClinic(attemptId()), name };
}

/** The platform creates the clinic and invites its administrator, as happens before the guide. */
async function invited(page: Page, clinic: Clinic, account: Account, dentist: boolean): Promise<void> {
  await page.goto('/configuracion/plataforma');
  await createClinic(page, clinic);
  await inviteOwner(page, clinic, account, dentist);
}

/**
 * «Aceptar la invitación y entrar», up to the clinic. What Keycloak asks is pressed by the names the
 * page gives, which are not in es.json: if Keycloak changes them, the page is wrong.
 */
async function firstEntry(page: Page, account: Account): Promise<void> {
  await page.goto(await invitationLink(page.request, account.email));
  await page.getByRole('link', { name: 'Haz click aquí para proceder' }).click();

  for (const example of ['Google Authenticator', 'Microsoft Authenticator', 'FreeOTP']) {
    await expect(page.getByText(example)).toBeVisible();
  }
  await expect(page.getByText(/OTP\.$/)).toBeVisible();
  // The fields are found by their id, as in keycloak.ts, and their names as text.
  await expect(page.getByText('Código de un solo uso')).toBeVisible();
  const code = page.locator('#totp');
  await code.fill('000000');
  await button(page, 'Enviar').click();
  await expect(page.getByText('El código de autenticación no es válido.')).toBeVisible();
  await page.getByRole('link', { name: '¿No consigues escanear?' }).click();
  const secret = await page.locator('#kc-totp-secret-key').innerText();
  account.authenticator = new Authenticator(secret.replace(/\s/g, ''));
  await code.fill(await account.authenticator.code());
  await button(page, 'Enviar').click();

  const choose = async (password: string) => {
    await page.locator('#password-new').fill(password);
    await page.locator('#password-confirm').fill(password);
    await button(page, 'Enviar').click();
  };
  await choose('corta');
  await expect(page.getByText('Contraseña incorrecta: longitud mínima 12.')).toBeVisible();
  await choose(account.password);
  await page.getByRole('link', { name: 'Volver a la aplicación' }).click();
  await signIn(page, account);
  await expect(heading(page, 'Elige una clínica')).toBeVisible();
}

/** The content of a screen is centred: in a wide window there is no text of it under the menus of the bar. */
const WIDE = { width: 1920, height: 900 };

/** With the password and a new code: Keycloak takes each code only once. */
async function signIn(page: Page, account: Account): Promise<void> {
  await page.locator('#username').fill(account.email);
  await page.locator('#password').fill(account.password);
  await button(page, 'Iniciar sesión').click();
  await page.locator('#otp').fill((await account.authenticator?.code()) ?? '');
  await button(page, 'Iniciar sesión').click();
}

/** Nothing serious for a keyboard or a screen reader, as screens.ts asks of each screen. */
async function accessible(page: Page): Promise<void> {
  const { violations } = await new AxeBuilder({ page }).analyze();
  const serious = violations.filter(({ impact }) => impact === 'critical' || impact === 'serious');
  expect(serious.map(({ id, nodes }) => `${id}: ${nodes[0]?.target.join(' ')}`)).toEqual([]);
}

function capturing(page: Page, testInfo: TestInfo, name: string, wholeWindow = false) {
  return (step: string, mark: Locator, ...around: Locator[]) =>
    captureStep(page, testInfo, { page: name, step, mark, around, wholeWindow });
}

test('«Aceptar la invitación y entrar» y «Moverse por Dentasoft»', { tag: '@guia' }, async ({ page, browser }, testInfo) => {
  test.setTimeout(300_000);
  const attempt = attemptId();
  const owner = inventedAccount('primeros', attempt);
  await page.goto('/');
  await passKeycloak(page, platformAccount());
  await invited(page, named(CLINIC), owner, true);

  const user = await (await browser.newContext()).newPage();
  user.setDefaultTimeout(15_000);
  const accept = capturing(user, testInfo, 'aceptar-la-invitacion');
  const move = capturing(user, testInfo, 'moverse-por-dentasoft', true);
  const search = user.getByRole('combobox', { name: 'Buscar paciente por nombre' });
  const clinicButton = user.locator('app-clinic-menu button');
  const userButton = user.locator('app-user-menu button');
  const window = user.viewportSize() ?? { width: 1180, height: 1500 };

  await test.step('the first entry, steps 1 to 7', () => firstEntry(user, owner));

  await test.step('steps 8 and 9: the clinic', async () => {
    const press = button(user, 'Aceptar invitación');
    await accept('aceptar', press, heading(user, 'Elige una clínica'), user.locator('[data-invitation]'));
    await press.click();
    await expect(user.getByText('Clínica actual')).toBeVisible();
    const start = user.getByRole('link', { name: 'Empezar a trabajar' });
    // The button pressed is gone: the keyboard goes on from the next one.
    await expect(start).toBeFocused();
    await accept('aceptada', start, heading(user, 'Elige una clínica'), user.locator('[data-clinic]'));
  });

  await test.step('a used link says so', async () => {
    const other = await (await browser.newContext()).newPage();
    await other.goto(await invitationLink(other.request, owner.email));
    await expect(other.getByText(/Acción caducada/)).toBeVisible();
    await other.context().close();
  });

  await test.step('another screen, and a narrower menu', async () => {
    const patients = menu(user, 'Pacientes');
    await move('menu', patients, user.getByRole('group', { name: 'Clínica' }), menu(user, 'Configuración'));
    await patients.click();
    await expect(heading(user, 'Pacientes')).toBeVisible();
    const toggle = button(user, 'Mostrar u ocultar el menú');
    await toggle.click();
    await expect(toggle).toHaveAttribute('aria-expanded', 'false');
    await toggle.click();
    await expect(toggle).toHaveAttribute('aria-expanded', 'true');
  });

  await test.step('a patient, found by name', async () => {
    await registerPatient(user);
    await menu(user, 'Inicio').click();
    await user.keyboard.press('Control+k');
    await expect(search).toBeFocused();
    await search.fill('In');
    await expect(user.getByText('Escribe al menos 3 letras.', { exact: true })).toBeVisible();
    await search.fill('Nadie');
    await expect(user.getByText('Ningún paciente coincide.')).toBeVisible();
    await search.fill('Inventada');
    const found = user.getByRole('option', { name: new RegExp(PATIENT.family) });
    await move('buscar', found, user.getByRole('search'));
    await found.click();
    await expect(user).toHaveURL(/\/pacientes\/[0-9a-f-]{36}$/);
  });

  await test.step('the help of the screen', async () => {
    await menu(user, 'Inicio').click();
    const help = button(user, 'Ayuda');
    await move('ayuda', help, user.getByRole('banner'));
    await help.click();
    // Not which guide it shows: a page is only in the application once it has its captures.
    await expect(user.getByRole('dialog', { name: 'Ayuda', exact: true })).toBeVisible();
    await button(user, 'Cerrar la Ayuda').click();
  });

  await test.step('a second clinic, which sends no email', async () => {
    await invited(page, named(OTHER_CLINIC), owner, true);
    await clinicButton.click();
    await expect(heading(user, 'Invitaciones pendientes')).toBeVisible();
    await button(user, 'Aceptar invitación').click();
    await expect(user.locator('[data-clinic]')).toHaveCount(2);
  });

  await test.step('another clinic, and back to «Inicio» in it', async () => {
    await user.setViewportSize(WIDE);
    await userButton.click();
    await user.getByRole('menuitem', { name: 'Preferencias' }).click();
    await expect(heading(user, 'Preferencias')).toBeVisible();
    await clinicButton.click();
    await expect(user.getByRole('menuitem', { name: 'Clínicas e invitaciones' })).toBeVisible();
    const other = user.getByRole('menuitemradio', { name: OTHER_CLINIC });
    // From the left edge, so that no word of the bar or of the menu is cut.
    const toggle = button(user, 'Mostrar u ocultar el menú');
    await move('clinica', other, toggle, clinicButton, user.locator('.mat-mdc-menu-panel'));
    await other.click();
    await expect(clinicButton).toContainText(OTHER_CLINIC);
    await expect(heading(user, 'Inicio')).toBeVisible();
    await search.fill('Inventada');
    await expect(user.getByText('Ningún paciente coincide.')).toBeVisible();
    await search.fill('');
  });

  await test.step('preferences, and out', async () => {
    await expect(userButton).toContainText(USER);
    await userButton.click();
    await user.getByRole('menuitem', { name: 'Preferencias' }).click();
    await expect(heading(user, 'Preferencias')).toBeVisible();
    await userButton.click();
    const leave = user.getByRole('menuitem', { name: 'Cerrar sesión' });
    await move('salir', leave, userButton, user.locator('.mat-mdc-menu-panel'));
    await leave.click();
    await user.setViewportSize(window);
  });

  await test.step('the other days', async () => {
    await expect(user.getByRole('link', { name: '¿Has olvidado tu contraseña?' })).toBeVisible();
    await user.locator('#username').fill(owner.email);
    await user.locator('#password').fill('no-es-esta-clave');
    await button(user, 'Iniciar sesión').click();
    await expect(user.getByText('Usuario o contraseña incorrectos.')).toBeVisible();
    await signIn(user, owner);
    await expect(userButton).toContainText(USER);
  });
});

test('«Poner en marcha la clínica»', { tag: '@guia' }, async ({ page, browser }, testInfo) => {
  test.setTimeout(300_000);
  const attempt = attemptId();
  const owner = inventedAccount('marcha', attempt);
  await page.goto('/');
  await passKeycloak(page, platformAccount());
  // Only an administrator: who treats the patients is invited on the way.
  await invited(page, named(CLINIC), owner, false);

  const user = await (await browser.newContext()).newPage();
  user.setDefaultTimeout(15_000);
  const capture = capturing(user, testInfo, 'poner-en-marcha');
  const section = async (name: string) => {
    await menu(user, 'Configuración').click();
    await user.getByRole('main').getByRole('link', { name, exact: true }).click();
  };
  const choose = async (form: Locator, name: string, option: string | RegExp) => {
    await form.getByRole('combobox', { name }).click();
    await user.getByRole('option', { name: option }).click();
  };
  const field = (form: Locator, name: string) => form.locator(`[formcontrolname=${name}]`);
  const boxed = (form: Locator, name: string) => form.locator('mat-form-field').filter({ has: user.locator(`[formcontrolname=${name}]`) });

  await firstEntry(user, owner);
  await button(user, 'Aceptar invitación').click();
  await user.getByRole('link', { name: 'Empezar a trabajar' }).click();
  await expect(heading(user, 'Inicio')).toBeVisible();

  const empty = 'Todavía no hay profesionales activos, así que no hay ninguna agenda que mostrar.';
  await test.step('a new clinic has no agenda', async () => {
    await menu(user, 'Agenda').click();
    await expect(user.getByText(empty)).toBeVisible();
  });

  await test.step('the list of «Inicio», and step 1: the opening hours', async () => {
    await menu(user, 'Inicio').click();
    const setup = user.locator('app-setup-list');
    await expect(setup.getByText('Pendiente', { exact: true })).toHaveCount(5);
    const first = setup.getByRole('link', { name: 'Poner el horario' });
    // Only how it begins: the whole list weighs more than a capture may.
    const row = (id: string) => setup.locator(`[data-step=${id}]`);
    await capture('lista', first, heading(user, 'Pon en marcha tu clínica'), row('OPENING_HOURS'), row('ROOMS'));
    await first.click();
    await expect(heading(user, 'Horario de apertura')).toBeFocused();
    const hours = user.getByRole('region', { name: 'Horario de apertura' });
    await expect(hours.getByText('Cerrado', { exact: true })).toHaveCount(7);
    const monday = hours.locator('fieldset[data-day=MONDAY]');
    const add = monday.getByRole('button', { name: 'Añadir tramo' });
    for (const [number, [opens, closes]] of [['09:00', '14:00'], ['16:00', '20:00']].entries()) {
      await add.click();
      await field(monday, 'openingTime').nth(number).fill(opens ?? '');
      await field(monday, 'closingTime').nth(number).fill(closes ?? '');
    }
    await field(monday, 'closingTime').last().blur();
    await capture('horario', add, heading(user, 'Horario de apertura'), field(monday, 'closingTime').first());
    await button(user, 'Guardar').and(hours.getByRole('button')).click();
    await expect(user.getByText('Horario guardado.')).toBeVisible();
  });

  await test.step('step 2: a room', async () => {
    await menu(user, 'Inicio').click();
    await user.getByRole('link', { name: 'Añadir gabinetes' }).click();
    await expect(heading(user, 'Gabinetes')).toBeFocused();
    const room = user.getByRole('region', { name: 'Nuevo gabinete' });
    await field(room, 'name').fill(ROOM);
    const add = room.getByRole('button', { name: 'Añadir gabinete' });
    await room.evaluate((element) => element.scrollIntoView({ block: 'center' }));
    await capture('gabinete', add, room);
    await add.click();
    await expect(user.getByText(`${ROOM} se ha añadido a los gabinetes.`)).toBeVisible();
  });

  await test.step('step 3: the team', async () => {
    await section('Usuarios y roles');
    const form = user.getByRole('form', { name: 'Invitar a una persona' });
    await field(form, 'email').fill(DENTIST.email);
    await field(form, 'firstName').fill(DENTIST.given);
    await field(form, 'lastName').fill(DENTIST.family);
    await form.getByRole('option', { name: 'Odontología' }).click();
    const send = form.getByRole('button', { name: 'Enviar invitación' });
    await capture('invitar', send, heading(user, 'Invitar a una persona'), form);
    await send.click();
    await expect(user.getByText(`Invitación enviada a ${DENTIST.email}.`)).toBeVisible();
    const record = user.getByRole('link', { name: 'Crear su ficha de profesional' });
    await record.scrollIntoViewIfNeeded();
    await capture('ficha', record, user.locator('app-invite-user-form .alert--success'), user.locator('app-invite-user-form .alert--info'));
    await expect(button(user, 'Reenviar invitación').first()).toBeVisible();
    await accessible(user);
    await record.click();
    const chosen = user.getByRole('form', { name: 'Nuevo profesional' });
    await expect(chosen.getByRole('combobox', { name: 'Usuario de Dentasoft' })).toContainText(DENTIST.email);
    await expect(field(chosen, 'displayName')).toBeFocused();
  });

  await test.step('inviting a dentist does not put them in the agenda', async () => {
    await menu(user, 'Agenda').click();
    await expect(user.getByText(empty)).toBeVisible();
    await user.getByRole('link', { name: 'Ir a añadir un profesional' }).click();
  });

  await test.step('step 4: their record, which needs the licence', async () => {
    const form = user.getByRole('form', { name: 'Nuevo profesional' });
    const add = form.getByRole('button', { name: 'Añadir profesional' });
    await field(form, 'displayName').fill(DENTIST.agenda);
    await choose(form, 'Área clínica', 'Odontología general');
    // Only with the keyboard: it sends nothing, says what is missing and goes there.
    await add.focus();
    await user.keyboard.press('Enter');
    await expect(form.getByText('Revisa los campos marcados.')).toBeVisible();
    const province = form.getByRole('combobox', { name: 'Provincia del colegio' });
    await expect(province).toBeFocused();
    await expect(province).toHaveAccessibleDescription(/El colegiado es obligatorio salvo en higiene dental\./);
    await accessible(user);
    await choose(form, 'Provincia del colegio', 'Madrid');
    await add.click();
    await expect(field(form, 'licenseNumber')).toBeFocused();
    await field(form, 'licenseNumber').fill('28009999');
    await choose(form, 'Usuario de Dentasoft', new RegExp(DENTIST.email));
    await capture('profesional', add, form.getByText('Colegiado', { exact: true }), boxed(form, 'userId'));
    await add.click();
    await expect(user.getByText(`${DENTIST.agenda} se ha añadido a los profesionales.`)).toBeVisible();
  });

  await test.step('step 5: their week, inside the opening hours', async () => {
    await section('Agenda');
    await expect(user.getByRole('combobox', { name: 'Profesional' })).toContainText(DENTIST.agenda);
    await expect(user.getByText('Este profesional no tiene horario: no se ofrecen huecos con él.')).toBeVisible();
    const form = user.getByRole('form', { name: 'Nueva franja' });
    const add = form.getByRole('button', { name: 'Añadir franja' });
    await choose(form, 'Día', 'Martes');
    await expect(form.getByText('La clínica no abre este día.')).toBeVisible();
    // The day chosen is not saved yet: the link asks before leaving it.
    const open = form.getByRole('link', { name: 'Ir al horario de apertura' });
    await accessible(user);
    await open.click();
    await user.getByRole('alertdialog').getByRole('button', { name: 'Cancelar' }).click();
    await expect(form.getByRole('combobox', { name: 'Día' })).toContainText('Martes');
    await open.click();
    await user.getByRole('alertdialog').getByRole('button', { name: 'Salir sin guardar' }).click();
    await expect(heading(user, 'Horario de apertura')).toBeFocused();
    await expect(heading(user, 'Horario de apertura')).toBeInViewport();
    await section('Agenda');
    await choose(form, 'Día', 'Lunes');
    await field(form, 'startTime').fill('09:00');
    await field(form, 'endTime').fill('14:00');
    // It starts today: the capture has another day, always the same.
    const first = field(form, 'validFrom');
    const today = await first.inputValue();
    await first.fill('07/01/2030');
    await first.blur();
    await capture('franja', add, heading(user, 'Nueva franja'), form);
    await first.fill(today);
    await add.click();
    await expect(user.getByText('Franja añadida al horario.')).toBeVisible();

    await choose(form, 'Día', 'Lunes');
    await field(form, 'startTime').fill('14:00');
    await field(form, 'endTime').fill('16:00');
    await add.click();
    await expect(user.getByText('Fuera del horario de la clínica')).toBeVisible();
  });

  await test.step('step 6: a holiday', async () => {
    const form = user.getByRole('form', { name: 'Nuevo bloqueo' });
    await choose(form, 'Qué se bloquea', 'Toda la clínica');
    await choose(form, 'Motivo', 'Festivo');
    await field(form, 'startsOn').fill(HOLIDAY);
    await field(form, 'startsOn').blur();
    const add = form.getByRole('button', { name: 'Añadir bloqueo' });
    await capture('festivo', add, heading(user, 'Nuevo bloqueo'), form);
    await add.click();
    await expect(user.getByText(/^\s*Bloqueo añadido\./)).toBeVisible();
    // The slot that was refused is still written, and leaving with it would ask.
    await button(user, 'Descartar cambios').first().click();
  });

  await test.step('step 7: a patient', () =>
    registerPatient(user, async (form) => {
      const add = form.getByRole('button', { name: 'Dar de alta' });
      // A lower window, with the bar of actions over what is not required.
      const window = user.viewportSize();
      await user.setViewportSize({ width: 1180, height: 560 });
      const trail = user.getByRole('main').getByRole('link', { name: 'Pacientes', exact: true });
      await capture('paciente', add, trail, boxed(form, 'familyName'));
      await user.setViewportSize(window ?? { width: 1180, height: 1500 });
    }));

  await test.step('step 8: the first appointment', async () => {
    await menu(user, 'Agenda').click();
    await user.getByRole('link', { name: 'Dar cita' }).click();
    const form = user.getByRole('form', { name: 'Datos de la nueva cita' });
    await form.getByRole('combobox', { name: 'Paciente' }).fill(PATIENT.family);
    await user.getByRole('option', { name: new RegExp(PATIENT.family) }).click();
    await choose(form, 'Tipo de visita', 'Primera visita');
    await choose(form, 'Profesional', DENTIST.agenda);
    await form.getByRole('button', { name: 'Buscar huecos' }).click();
    await form.getByRole('button', { name: '12:00', exact: true }).first().click();
    await form.getByRole('button', { name: 'Dar cita', exact: true }).click();
    await expect(user.getByText('Cita dada.')).toBeVisible();
  });

  await test.step('nothing is left: «Inicio» has the shortcuts', async () => {
    await menu(user, 'Inicio').click();
    await expect(heading(user, '¿Qué quieres hacer?')).toBeVisible();
    await expect(user.locator('app-setup-list')).toHaveCount(0);
  });
});

/** From the menu, as the guide says, with only what is required and a phone. */
async function registerPatient(page: Page, before?: (form: Locator) => Promise<void>): Promise<void> {
  await menu(page, 'Pacientes').click();
  await page.getByRole('link', { name: 'Nuevo paciente' }).first().click();
  const form = page.getByRole('form', { name: 'Datos del nuevo paciente' });
  await form.locator('[formcontrolname=givenName]').fill(PATIENT.given);
  await form.locator('[formcontrolname=familyName]').fill(PATIENT.family);
  await form.locator('[formcontrolname=birthDate]').fill('06/05/1990');
  await form.locator('[formcontrolname=phone]').fill('600 000 002');
  await before?.(form);
  await form.getByRole('button', { name: 'Dar de alta' }).click();
  await expect(page).toHaveURL(/\/pacientes\/[0-9a-f-]{36}$/);
}
