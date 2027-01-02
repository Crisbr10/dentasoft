import { expect, Page, test } from '@playwright/test';

import {
  blockToday,
  dragDown,
  dragToEdge,
  fillAppointment,
  prepareAgenda,
  touch,
} from '../support/agenda.ts';
import { createClinic, inventedClinic, inviteOwner, joinClinic, platformAccount } from '../support/clinic.ts';
import { passKeycloak } from '../support/keycloak.ts';
import { attemptId, inventedAccount, inventedTaxId } from '../support/people.ts';
import {
  blocking,
  captureScreen,
  checkAccessibility,
  openScreen,
  Screen,
  VIEWPORTS,
} from '../support/screens.ts';

// Screenshots of every screen of the application at the two resolutions of the design (M00-T16),
// each one checked with axe. They only come from this stack, so everything on them is invented:
// the clinic, its people and the patient. Run only this file with
//   bash infra/e2e/stack.sh test --grep @screens
// The screenshots and the axe findings land in e2e/test-results/screens/<resolution>/.
// Texts are the ones of frontend/src/assets/i18n/es.json.

const heading = (page: Page, name: string, level?: number) =>
  page.getByRole('heading', { name, exact: true, level });

test('every screen at 1440×900 and 1366×768, with its accessibility check', { tag: '@screens' }, async ({
  page,
  browser,
}, testInfo) => {
  // Two people sign up with OTP, the platform administrator signs in with one, and then every
  // screen is opened twice.
  test.setTimeout(600_000);
  const attempt = attemptId();
  const clinic = inventedClinic(attempt);
  const owner = inventedAccount('administradora', attempt);
  const patient = { given: 'Lucía', family: `Inventada ${attempt}`, nationalId: inventedTaxId() };
  const fullName = `${patient.family}, ${patient.given}`;

  await test.step('the platform creates a clinic and invites its owner', async () => {
    await page.goto('/');
    await passKeycloak(page, platformAccount());
    await expect(heading(page, 'Clínicas')).toBeVisible();
    await createClinic(page, clinic);
    await inviteOwner(page, clinic, owner);
  });

  const context = await browser.newContext();
  const dentist = await context.newPage();
  await test.step('the owner joins the clinic', async () => {
    await joinClinic(dentist, owner, clinic.name, ['Administración de la clínica', 'Odontología']);
  });

  await test.step('the owner registers an invented patient', async () => {
    await dentist.goto('/pacientes/nuevo');
    const form = dentist.getByRole('form', { name: 'Datos del nuevo paciente' });
    await form.locator('[formcontrolname=givenName]').fill(patient.given);
    await form.locator('[formcontrolname=familyName]').fill(patient.family);
    await form.locator('[formcontrolname=birthDate]').fill('06/05/1990');
    await form.locator('[formcontrolname=nationalId]').fill(patient.nationalId);
    await form.locator('[formcontrolname=phone]').fill('600 000 002');
    await form.getByRole('button', { name: 'Dar de alta' }).click();
    await expect(heading(dentist, fullName)).toBeVisible();
    await expect(dentist).toHaveURL(/\/pacientes\/[0-9a-f-]{36}$/);
  });
  const recordPath = new URL(dentist.url()).pathname;
  const agenda = await test.step('the clinic gets a practitioner, a room and appointments', () =>
    prepareAgenda(dentist, recordPath.replace('/pacientes/', '')));

  const grid = (page: Page) => page.getByRole('application', { name: /^Agenda/ });
  const appointments = (page: Page) => grid(page).getByRole('button', { name: new RegExp(fullName) });
  await test.step('a block shows the appointments it overlaps, and leads to their day', async () => {
    await blockToday(dentist);
    await dentist.getByRole('link', { name: /^Ver en la agenda el/ }).click();
    // Not cancelled: both are still there, and the day has left the address.
    await expect(appointments(dentist)).toHaveCount(2);
    await expect(dentist).toHaveURL(/\/agenda$/);
  });
  const freeSlots = (page: Page) => page.getByRole('button', { name: /^09:30/ });
  const chooseView = async (page: Page, view: string) => {
    await page.getByRole('combobox', { name: 'Vista' }).click();
    await page.getByRole('option', { name: view, exact: true }).click();
  };
  /** Today, by practitioner: what is chosen lasts until the page is loaded again. */
  const openAgenda = async (page: Page, view?: string) => {
    await page.goto('/agenda');
    await expect(appointments(page).first()).toBeVisible();
    if (view) {
      await chooseView(page, view);
    }
  };

  /** The heading of a section of «Configuración», which has its own h1. */
  const section = (title: string) => (page: Page) => [
    heading(page, 'Configuración', 1),
    heading(page, title, 2),
  ];

  const ownerScreens: Screen[] = [
    // With a session; without one, in help.spec.ts.
    {
      name: 'ayuda',
      open: '/ayuda',
      ready: (page) => [heading(page, '¿Qué quieres hacer?', 1), heading(page, 'Agenda', 3)],
    },
    {
      name: 'inicio',
      open: '/',
      ready: (page) => [heading(page, 'Inicio', 1), page.locator('app-setup-list [data-step=TEAM][data-state=PENDING]')],
    },
    {
      name: 'clinica-selector',
      open: '/clinica',
      ready: (page) => [heading(page, 'Elige una clínica', 1), page.locator('[data-clinic]')],
    },
    {
      name: 'agenda-dia',
      open: (page) => openAgenda(page),
      ready: (page) => [heading(page, 'Agenda', 1), appointments(page).first()],
    },
    {
      name: 'agenda-gabinetes',
      open: async (page) => {
        await openAgenda(page, 'Día por gabinete');
        await page.getByRole('checkbox', { name: 'Mostrar canceladas (1)' }).check();
      },
      ready: (page) => [
        grid(page).getByRole('list', { name: 'Sin gabinete' }),
        appointments(page).filter({ hasText: 'Cancelada' }),
      ],
    },
    {
      name: 'agenda-semana',
      open: (page) => openAgenda(page, 'Semana'),
      ready: (page) => [heading(page, 'Agenda', 1), appointments(page).first()],
    },
    {
      name: 'agenda-cita',
      open: async (page) => {
        await openAgenda(page);
        await appointments(page).first().click();
      },
      ready: (page) => [page.getByRole('dialog', { name: fullName })],
    },
    {
      name: 'agenda-mover',
      open: async (page) => {
        await openAgenda(page);
        await appointments(page).first().click();
        await page.getByRole('button', { name: 'Mover cita…' }).click();
      },
      ready: (page) => [
        page.getByRole('dialog', { name: `Mover la cita de ${fullName}` }).getByLabel('Hora de inicio'),
      ],
    },
    {
      name: 'agenda-mover-ocupado',
      // From 09:00 to 10:00, where there is another one. Today is a holiday: it asks first.
      open: async (page) => {
        await openAgenda(page);
        await appointments(page).first().focus();
        for (const key of ['Space', 'Shift+ArrowDown', 'Enter']) {
          await page.keyboard.press(key);
        }
        await page.getByRole('button', { name: 'Mover igualmente', exact: true }).click();
        await page.getByRole('button', { name: 'Elegir otra hora' }).click();
      },
      ready: (page) => [
        page.getByRole('alert').filter({ hasText: 'Franja ocupada' }),
        appointments(page).filter({ hasText: 'Sin guardar' }),
        page.getByRole('button', { name: 'Dejarla donde estaba' }),
      ],
    },
    {
      name: 'agenda-nueva',
      open: async (page) => {
        const form = await fillAppointment(page, patient.family, agenda.practitioner);
        await form.getByRole('button', { name: 'Buscar huecos' }).click();
        await freeSlots(page).first().click();
      },
      ready: (page) => [heading(page, 'Nueva cita', 1), freeSlots(page).first()],
    },
    {
      name: 'agenda-nueva-aviso',
      // At night: outside every schedule, whatever day it is.
      open: async (page) => {
        const form = await fillAppointment(page, patient.family, agenda.practitioner);
        await form.locator('[formcontrolname=time]').fill('23:00');
        await form.getByRole('button', { name: 'Dar cita' }).click();
      },
      ready: (page) => [
        page
          .getByRole('alertdialog', { name: 'Revisa la hora de la cita' })
          .getByText('La clínica está cerrada a esa hora.'),
      ],
    },
    {
      name: 'pacientes',
      open: '/pacientes',
      ready: (page) => [
        heading(page, 'Pacientes', 1),
        page.getByRole('search', { name: 'Buscar pacientes' }),
      ],
    },
    {
      name: 'pacientes-resultados',
      // A search is part of the screen's state, not of its address: it is made here.
      open: async (page) => {
        await page.goto('/pacientes');
        const search = page.getByRole('search', { name: 'Buscar pacientes' });
        await search.getByRole('searchbox', { name: 'Buscar paciente' }).fill(patient.nationalId);
        await search.getByRole('button', { name: 'Buscar' }).click();
      },
      ready: (page) => [heading(page, 'Pacientes', 1), page.getByRole('link', { name: fullName })],
    },
    {
      name: 'pacientes-nuevo',
      open: '/pacientes/nuevo',
      ready: (page) => [
        heading(page, 'Nuevo paciente', 1),
        page.getByRole('form', { name: 'Datos del nuevo paciente' }),
      ],
    },
    {
      name: 'paciente-ficha',
      open: recordPath,
      ready: (page) => [
        heading(page, fullName, 1),
        page.getByRole('region', { name: 'Aviso de alergias' }),
      ],
    },
    {
      name: 'paciente-documentos',
      // The tab is part of the record's state, not of its address: it is chosen here.
      open: async (page) => {
        await page.goto(recordPath);
        await page.getByRole('tab', { name: 'Documentos' }).click();
      },
      ready: (page) => [
        heading(page, fullName, 1),
        page.getByRole('tabpanel', { name: 'Documentos' }).getByText('Este paciente no tiene documentos.'),
      ],
    },
    { name: 'configuracion-clinica', open: '/configuracion/clinica', ready: section('Clínica') },
    {
      name: 'configuracion-usuarios',
      open: '/configuracion/usuarios',
      ready: section('Usuarios y roles'),
    },
    {
      name: 'configuracion-profesionales',
      open: '/configuracion/profesionales',
      ready: section('Profesionales'),
    },
    {
      name: 'configuracion-agenda',
      open: '/configuracion/agenda',
      ready: (page) => [
        ...section('Agenda')(page),
        page.getByRole('row', { name: /^Lunes .*09:30–13:30/ }),
      ],
    },
    {
      name: 'configuracion-agenda-bloqueo',
      open: blockToday,
      ready: (page) => [
        page.getByRole('row', { name: /Toda la clínica.*Festivo/ }).first(),
        page.getByRole('link', { name: /^Ver en la agenda el/ }),
      ],
    },
    {
      name: 'configuracion-privacidad',
      open: '/configuracion/privacidad',
      ready: section('Privacidad y RGPD'),
    },
    {
      name: 'configuracion-seguridad',
      open: '/configuracion/seguridad',
      ready: section('Registro de auditoría'),
    },
    {
      name: 'configuracion-preferencias',
      open: '/configuracion/preferencias',
      ready: section('Preferencias'),
    },
  ];

  const dialogOf = (page: Page) => page.getByRole('dialog', { name: fullName });
  /** Opens the appointment of today in that status, at midnight, and chooses what it becomes. */
  const changeStatus = async (page: Page, from: string, action: string) => {
    await appointments(page).filter({ hasText: from }).filter({ hasText: '00:00' }).click();
    await dialogOf(page).getByRole('button', { name: action, exact: true }).click();
  };
  const chooseNoRoom = async (page: Page) => {
    const question = page.getByRole('alertdialog', { name: 'El gabinete ya tiene una cita a esa hora' });
    await question.getByRole('combobox', { name: 'Gabinete' }).click();
    await page.getByRole('option', { name: 'Sin gabinete' }).click();
    await question.getByRole('button', { name: 'Pasar a «En sala»' }).click();
  };
  const specialReason = 'El paciente ha llegado tarde';
  // What the agenda asks and shows while the status of an appointment changes (M06-T05). Only once
  // there is a missed appointment whose slot has been taken since.
  const statusScreens: Screen[] = [
    {
      name: 'agenda-cita-cancelar',
      open: async (page) => {
        await openAgenda(page);
        await changeStatus(page, 'Programada', 'Cancelar cita…');
      },
      ready: (page) => [
        page
          .getByRole('alertdialog', { name: 'Cancelar la cita' })
          .getByRole('button', { name: 'No cancelarla' }),
      ],
    },
    {
      name: 'agenda-cita-otro-gabinete',
      open: async (page) => {
        await openAgenda(page);
        await changeStatus(page, 'No presentada', 'Pasar a «En sala»');
      },
      ready: (page) => [
        page
          .getByRole('alertdialog', { name: 'El gabinete ya tiene una cita a esa hora' })
          .getByRole('combobox', { name: 'Gabinete' }),
      ],
    },
  ];
  /** Once it has no room: only its practitioner is busy. */
  const arrivalScreen: Screen = {
    name: 'agenda-cita-llegada-caso-especial',
    open: async (page) => {
      await openAgenda(page);
      await changeStatus(page, 'No presentada', 'Pasar a «En sala»');
    },
    ready: (page) => [
      page
        .getByRole('alertdialog', { name: 'El profesional ya tiene una cita a esa hora' })
        .getByLabel('Motivo del caso especial'),
    ],
  };
  const markScreen: Screen = {
    name: 'agenda-cita-caso-especial',
    open: async (page) => {
      await openAgenda(page);
      await appointments(page).filter({ hasText: 'Caso especial' }).click();
    },
    ready: (page) => [
      dialogOf(page).getByText(specialReason),
      dialogOf(page).getByText('Alba Administradora Prueba'),
    ],
  };

  const deactivation = (page: Page) => page.getByRole('alertdialog', { name: '¿Dar de baja al paciente?' });
  const askToDeactivate = async (page: Page) => {
    await page.goto(recordPath);
    await page.getByRole('button', { name: 'Dar de baja', exact: true }).click();
  };
  // What the deactivation of a patient says about their appointments (M04-T10).
  const refusedDeactivation: Screen = {
    name: 'paciente-baja-cita-en-sala',
    open: askToDeactivate,
    ready: (page) => [
      page.getByRole('alert').filter({ hasText: 'tiene una cita en sala o en curso' }).getByRole('link'),
    ],
  };
  const deactivationWarning: Screen = {
    name: 'paciente-baja-con-citas',
    open: askToDeactivate,
    ready: (page) => [
      deactivation(page).getByText(/se anulan todas sus citas futuras \(\d+\)/),
      deactivation(page).getByText(/^lunes, .*12:30$/),
      deactivation(page).getByText(/citas pasadas sin cerrar \(\d+\)/),
    ],
  };
  const reactivation: Screen = {
    name: 'paciente-reactivar',
    open: async (page) => {
      await page.goto(recordPath);
      await page.getByRole('button', { name: 'Reactivar', exact: true }).click();
    },
    ready: (page) => [
      page
        .getByRole('alertdialog', { name: '¿Reactivar al paciente?' })
        .getByText('Las citas que se anularon al darlo de baja no se recuperan'),
      // Behind the dialog, and not as an error: nobody is given their clinical data (#302).
      page
        .locator('.record__alerts')
        .getByText('Los datos clínicos, incluidas las alergias, no están disponibles'),
    ],
  };

  // A deactivated patient who still has appointments to come (M04-T10). Deactivating cancels them, so
  // only data from before that has any: the screens get invented answers, and the backend tests
  // check the real ones.
  const patientId = recordPath.replace('/pacientes/', '');
  const leftPath = '/clinic/patients/deactivated-with-appointments';
  const leftAnswers: Record<string, object> = {
    [`${leftPath}/count`]: { total: 1 },
    [leftPath]: {
      content: [
        {
          id: patientId,
          recordNumber: 1,
          givenName: 'Prueba',
          familyName: 'Con Citas',
          upcomingAppointments: 1,
        },
      ],
      page: { number: 0, size: 10, totalElements: 1, totalPages: 1 },
    },
    [`/clinic/patients/${patientId}/pending-appointments`]: {
      timeZone: 'Europe/Madrid',
      upcoming: [
        {
          id: '0190a1b2-0000-7000-8000-0000000000a1',
          version: 0,
          startsAt: '2035-03-05T09:00:00Z',
          endsAt: '2035-03-05T09:30:00Z',
        },
      ],
      underWay: [],
      unclosed: [],
    },
  };
  const leftAnswer = (url: URL) =>
    Object.entries(leftAnswers).find(([path]) => url.pathname.endsWith(path))?.[1];
  const isLeftRead = (url: URL) => leftAnswer(url) !== undefined;
  const leftScreens: Screen[] = [
    {
      name: 'pacientes-de-baja-con-citas',
      open: async (page) => {
        await page.goto('/pacientes');
        await page.getByRole('button', { name: 'Ver pacientes', exact: true }).click();
      },
      ready: (page) => [
        page.getByText('Hay 1 paciente dado de baja que sigue teniendo citas futuras.'),
        page.getByRole('link', { name: 'Con Citas, Prueba' }),
      ],
    },
    {
      name: 'paciente-de-baja-con-citas-futuras',
      open: recordPath,
      ready: (page) => [
        page.getByRole('link', { name: 'lunes, 5 de marzo de 2035, 10:00' }),
        page.getByRole('button', { name: 'Anular citas futuras' }),
        page.getByRole('button', { name: 'Reactivar', exact: true }),
      ],
    },
  ];

  // Only the platform administrator sees this section, and the clinics the platform has created.
  const platformScreens: Screen[] = [
    {
      name: 'configuracion-plataforma',
      open: '/configuracion/plataforma',
      ready: (page) => [
        heading(page, 'Configuración', 1),
        heading(page, 'Clínicas', 2),
        page.locator('tr[data-clinic]').filter({ hasText: clinic.name }),
      ],
    },
  ];

  type Size = (typeof VIEWPORTS)[number];
  /** Opens a screen, checks it with axe and takes its picture; what is wrong with it is a soft failure. */
  const look = (visitor: Page, screen: Screen, viewport: Size) =>
    test.step(screen.name, async () => {
      try {
        await openScreen(visitor, screen);
      } catch (error) {
        expect.soft(String(error), `${screen.name} at ${viewport.name} never got ready`).toBe('');
        // What it looked like instead, to see why.
        await captureScreen(visitor, testInfo, viewport, screen).catch(() => undefined);
        return;
      }
      // At the resolution itself; the screenshot may grow the viewport to show it whole.
      const violations = await checkAccessibility(visitor, testInfo, viewport, screen);
      await captureScreen(visitor, testInfo, viewport, screen);
      if (violations.length > 0) {
        testInfo.annotations.push({
          type: `axe ${viewport.name} ${screen.name}`,
          description: violations
            .map((v) => `${v.id} (${v.impact}, ${v.nodes}): ${v.example}`)
            .join('; '),
        });
      }
      expect
        .soft(
          blocking(violations),
          `${screen.name} at ${viewport.name}: critical or serious accessibility violations`,
        )
        .toEqual([]);
    });
  /** The screens of the owner that only exist at one point of the test, at every resolution. */
  const lookNow = async (screens: readonly Screen[]) => {
    for (const viewport of VIEWPORTS) {
      await dentist.setViewportSize(viewport);
      for (const screen of screens) {
        await look(dentist, screen, viewport);
      }
    }
  };

  try {
    // Every screen is looked at before the test fails, so one finding never hides the others: a
    // screen that never gets ready is a soft failure too, and the loop goes on with the next one.
    for (const viewport of VIEWPORTS) {
      await test.step(`screens at ${viewport.name}`, async () => {
        await dentist.setViewportSize(viewport);
        await page.setViewportSize(viewport);
        const visits: [Page, Screen][] = [
          ...ownerScreens.map((screen): [Page, Screen] => [dentist, screen]),
          ...platformScreens.map((screen): [Page, Screen] => [page, screen]),
        ];
        for (const [visitor, screen] of visits) {
          await look(visitor, screen, viewport);
        }
      });
    }

    await test.step('the agenda leads to the record, only with the keyboard, and back (M06-T05)', async () => {
      await openAgenda(dentist, 'Día por gabinete');
      const room = grid(dentist).getByRole('list', { name: agenda.room });
      const roomless = grid(dentist).getByRole('list', { name: 'Sin gabinete' });
      // The cancelled one waits behind its filter.
      await expect(room.getByRole('button')).toHaveCount(1);
      await expect(roomless.getByRole('button')).toHaveCount(1);

      await room.getByRole('button').focus();
      await dentist.keyboard.press('ArrowRight');
      await expect(roomless.getByRole('button')).toBeFocused();
      await dentist.keyboard.press('Enter');
      const dialog = dentist.getByRole('dialog', { name: fullName });
      await expect(dialog).toContainText('10:00 – 10:15');
      await expect(dialog).toContainText(agenda.practitioner);
      await dentist.keyboard.press('Escape');
      await expect(roomless.getByRole('button')).toBeFocused();

      await dentist.keyboard.press('Enter');
      await dialog.getByRole('link', { name: 'Abrir ficha del paciente' }).click();
      await expect(heading(dentist, fullName, 1)).toBeVisible();
      await dentist.goBack();
      await expect(roomless.getByRole('button')).toHaveCount(1);
    });

    await test.step('a free slot becomes an appointment of the agenda (M06-T05)', async () => {
      await openAgenda(dentist);
      await dentist.getByRole('link', { name: 'Dar cita' }).click();
      await expect(dentist).toHaveURL(/\/agenda\/nueva$/);
      const form = await fillAppointment(dentist, patient.family, agenda.practitioner);
      await form.getByRole('button', { name: 'Buscar huecos' }).click();
      // The schedule is of Mondays, and today is a holiday: the first one is another day's.
      await freeSlots(dentist).first().click();
      await form.getByRole('button', { name: 'Dar cita' }).click();
      await expect(dentist.getByText('Cita dada.')).toBeVisible();
      await expect(dentist).toHaveURL(/\/agenda$/);
      await expect(appointments(dentist)).toHaveCount(1);
      await appointments(dentist).first().click();
      await expect(dentist.getByRole('dialog', { name: fullName })).toContainText('09:30 – 10:00');
      await dentist.keyboard.press('Escape');
    });

    await test.step('that appointment moves in every way there is (M06-T05)', async () => {
      const appointment = appointments(dentist);
      const at = (time: string) => expect(appointment).toHaveAccessibleName(new RegExp(`^${time}`));
      const moved = (time: string) =>
        expect(dentist.getByText(new RegExp(`^\\s*Cita movida: lunes, .* a las ${time}\\.`))).toBeVisible();
      const said = dentist.locator('.cdk-live-announcer-element');
      const scroller = dentist.getByRole('region', { name: /^Agenda/ });
      /** Leaves the appointment away from the edges, where dragging it would scroll the grid. */
      const scrollTo = (top: number) =>
        scroller.evaluate((element, position) => {
          element.scrollTop = position;
        }, top);

      await test.step('with the keyboard, saying each step', async () => {
        await appointment.focus();
        await dentist.keyboard.press('Space');
        await expect(said).toContainText(`Moviendo ${fullName}`);
        await dentist.keyboard.press('Shift+ArrowDown');
        await expect(said).toContainText(`10:30, ${agenda.practitioner}`);
        await dentist.keyboard.press('Escape');
        await expect(said).toContainText('Movimiento cancelado');
        await at('09:30');

        await dentist.keyboard.press('Space');
        await dentist.keyboard.press('Shift+ArrowDown');
        await dentist.keyboard.press('Enter');
        await moved('10:30');
        await at('10:30');
        await expect(appointment).toBeFocused();
      });

      await test.step('with the mouse, also to the hours out of sight', async () => {
        await scrollTo(200);
        await dragDown(dentist, appointment, 30);
        await moved('11:00');
        await at('11:00');

        await scrollTo(200);
        const target = await dragToEdge(dentist, appointment, scroller);
        // Past the schedule of the morning: it is drawn there, and it asks.
        const question = dentist.getByRole('alertdialog', { name: 'Revisa la hora de la cita' });
        await expect(question).toContainText('La clínica está cerrada a esa hora.');
        // By its element: behind a dialog nothing has a role.
        await expect(dentist.locator('[data-item]')).toContainText(target);
        await question.getByRole('button', { name: 'No moverla' }).click();
        await expect(dentist.getByText('La cita sigue donde estaba.')).toBeVisible();
        await at('11:00');
      });

      await test.step('with the form', async () => {
        await appointment.click();
        await dentist.getByRole('button', { name: 'Mover cita…' }).click();
        const form = dentist.getByRole('dialog', { name: `Mover la cita de ${fullName}` });
        await form.locator('[formcontrolname=time]').fill('12:00');
        await form.getByRole('button', { name: 'Mover cita', exact: true }).click();
        await moved('12:00');
        await at('12:00');
      });

      await test.step('with a finger, which scrolls unless it rests on it', async () => {
        const scrolled = () => scroller.evaluate((element) => element.scrollTop);
        await scrollTo(300);
        await touch(dentist, appointment, -100, 0);
        await expect.poll(scrolled).toBeGreaterThan(330);
        await at('12:00');

        // Once the scroll has died down.
        let last = -1;
        await expect
          .poll(async () => {
            const before = last;
            last = await scrolled();
            return last === before;
          })
          .toBe(true);
        await touch(dentist, appointment, 60, 600);
        await moved('12:30');
        await at('12:30');
      });
    });

    await test.step('the status of an appointment changes from the agenda (M06-T05)', async () => {
      // From midnight, so it has started whatever the time is.
      await agenda.giveToday('00:00', '00:15');
      await openAgenda(dentist);
      const first = appointments(dentist).filter({ hasText: '00:00' });
      const status = (name: string) =>
        expect(
          dentist.getByRole('status').filter({ hasText: `ha pasado a «${name}»` }),
        ).toBeVisible();

      await changeStatus(dentist, 'Programada', 'Confirmar');
      await status('Confirmada');
      await expect(first).toBeFocused();
      await changeStatus(dentist, 'Confirmada', 'No presentada');
      await status('No presentada');

      // Its slot is free, and somebody else takes it.
      await agenda.giveToday('00:00', '00:15');
      await lookNow(statusScreens);

      // Its room is busy, and nothing lets two share it; without one, its practitioner still is.
      await openAgenda(dentist);
      await changeStatus(dentist, 'No presentada', 'Pasar a «En sala»');
      await chooseNoRoom(dentist);
      const question = dentist.getByRole('alertdialog', {
        name: 'El profesional ya tiene una cita a esa hora',
      });
      await question.getByRole('button', { name: 'Dejarla como no presentada' }).click();
      await expect(
        dentist.getByText('La cita sigue como no presentada, pero su gabinete ha cambiado: Sin gabinete.'),
      ).toBeVisible();
      await lookNow([arrivalScreen]);

      await openAgenda(dentist);
      await changeStatus(dentist, 'No presentada', 'Pasar a «En sala»');
      await question.getByLabel('Motivo del caso especial').fill(specialReason);
      await question.getByRole('button', { name: 'Pasar como caso especial' }).click();
      await status('En sala');
      // While the patient is in the waiting room, nobody deactivates them (M04-T10).
      await lookNow([markScreen, refusedDeactivation]);

      await openAgenda(dentist);
      await changeStatus(dentist, 'En sala', 'Empezar');
      await status('En curso');
      await changeStatus(dentist, 'En curso', 'Finalizar');
      await status('Finalizada');

      // The one that took its place: cancelled, it waits behind its filter.
      await changeStatus(dentist, 'Programada', 'Cancelar cita…');
      await dentist
        .getByRole('alertdialog', { name: 'Cancelar la cita' })
        .getByRole('button', { name: 'Cancelar cita', exact: true })
        .click();
      await status('Cancelada');
      await expect(dentist.getByRole('checkbox', { name: 'Mostrar canceladas (2)' })).toBeVisible();
      await expect(first).toHaveCount(1);
    });

    await test.step('deactivating the patient cancels their appointments to come (M04-T10)', async () => {
      // Ended, and nobody said whether the patient came.
      await agenda.giveToday('00:20', '00:35');
      await lookNow([deactivationWarning]);

      await askToDeactivate(dentist);
      await deactivation(dentist).getByRole('radio', { name: 'Trasladado a otra clínica' }).check();
      await deactivation(dentist).getByRole('button', { name: 'Dar de baja', exact: true }).click();
      await expect(dentist.getByText('El paciente se ha dado de baja.')).toBeVisible();
      await lookNow([reactivation]);

      // Nothing was left behind, so the list of patients says nothing.
      const counted = dentist.waitForResponse((response) => response.url().endsWith(`${leftPath}/count`));
      await dentist.goto('/pacientes');
      expect(await (await counted).json()).toEqual({ total: 0 });
      await expect(heading(dentist, 'Pacientes', 1)).toBeVisible();
      await expect(dentist.getByRole('button', { name: 'Ver pacientes', exact: true })).toHaveCount(0);
      await dentist.route(isLeftRead, (route) =>
        route.request().method() === 'GET'
          ? route.fulfill({
              json: leftAnswer(new URL(route.request().url())),
              headers: { 'Access-Control-Allow-Origin': new URL(dentist.url()).origin },
            })
          : route.fallback(),
      );
      await lookNow(leftScreens);
      await dentist.unroute(isLeftRead);

      // The one nobody closed is still there, and can still be closed.
      await openAgenda(dentist);
      await appointments(dentist).filter({ hasText: '00:20' }).click();
      await dialogOf(dentist).getByRole('button', { name: 'No presentada', exact: true }).click();
      await expect(
        dentist.getByRole('status').filter({ hasText: 'ha pasado a «No presentada»' }),
      ).toBeVisible();
    });

    await test.step('changing section with unsaved changes asks first (M00-T18)', async () => {
      await dentist.goto('/configuracion/clinica');
      const data = dentist.getByRole('region', { name: 'Datos de la clínica' });
      const name = data.locator('[formcontrolname=name]');
      await name.fill(`${clinic.name} cambiada`);
      const privacy = dentist.getByRole('link', { name: 'Privacidad y RGPD' });
      const leave = dentist.getByRole('alertdialog', { name: 'Cambios sin guardar' });

      await privacy.click();
      await expect(leave).toBeVisible();
      await leave.getByRole('button', { name: 'Cancelar' }).click();
      await expect(dentist).toHaveURL(/\/configuracion\/clinica$/);
      await expect(name).toHaveValue(`${clinic.name} cambiada`);

      await privacy.click();
      await leave.getByRole('button', { name: 'Salir sin guardar' }).click();
      await expect(heading(dentist, 'Privacidad y RGPD', 2)).toBeVisible();
    });
  } finally {
    await context.close();
  }
});
