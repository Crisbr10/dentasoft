import { randomUUID } from 'node:crypto';

import { expect, Locator, Page } from '@playwright/test';

// An agenda with something in it. The practitioner and the room are created on their screens, as a
// person does. The appointments of today go through the API, with the session of the browser and only
// invented data: their times are fixed, and the search of the screen never offers past ones.

export interface InventedAgenda {
  readonly practitioner: string;
  readonly room: string;
  /** Gives the patient another check-up today, with that practitioner and in that room. */
  giveToday(this: void, start: string, end: string): Promise<void>;
}

/**
 * A clinic with a practitioner, a room and a schedule: it opens on Monday mornings, and the
 * practitioner works then.
 */
export async function prepareSchedule(page: Page): Promise<{ practitioner: string; room: string }> {
  const names = { practitioner: 'Dra. Alba Prueba', room: 'Gabinete Prueba' };
  await addPractitioner(page, names.practitioner);

  await page.goto('/configuracion/clinica');
  const room = page.getByRole('region', { name: 'Nuevo gabinete' });
  await room.locator('[formcontrolname=name]').fill(names.room);
  await room.getByRole('button', { name: 'Añadir gabinete' }).click();
  await expect(page.getByText(`${names.room} se ha añadido a los gabinetes.`)).toBeVisible();

  await giveSchedule(page, names.practitioner);
  return names;
}

export async function addPractitioner(page: Page, name: string): Promise<void> {
  await page.goto('/configuracion/profesionales');
  const practitioner = page.getByRole('form', { name: 'Nuevo profesional' });
  await practitioner.locator('[formcontrolname=displayName]').fill(name);
  await practitioner.locator('[formcontrolname=specialty]').click();
  await page.getByRole('option', { name: 'Higiene dental' }).click();
  await practitioner.getByRole('button', { name: 'Añadir profesional' }).click();
  await expect(page.getByText(`${name} se ha añadido a los profesionales.`)).toBeVisible();
}

/** Leaves today's agenda of the clinic with three appointments of the patient, one of them cancelled. */
export async function prepareAgenda(page: Page, patientId: string): Promise<InventedAgenda> {
  const names = await prepareSchedule(page);

  const api = await clinicApi(page);
  const practitionerRoleId = await api.onlyId('/practitioner-roles');
  const locationId = await api.onlyId('/locations');
  const give = (start: string, end: string, more: object) =>
    api.post('/appointments', {
      patientId,
      practitionerRoleId,
      startsAt: todayAt(start),
      endsAt: todayAt(end),
      ...more,
    });
  await give('09:00', '09:45', { locationId, visitType: 'CHECK_UP' });
  // Short, and without a room.
  await give('10:00', '10:15', { visitType: 'EMERGENCY' });
  const cancelled = await give('11:00', '11:30', { locationId, visitType: 'TREATMENT' });
  await api.post(`/appointments/${cancelled.id}/status`, {
    version: cancelled.version,
    status: 'CANCELLED',
  });
  return {
    ...names,
    // With a session of its own each time: the token of the first one does not last the whole test.
    giveToday: async (start, end) => {
      const { post } = await clinicApi(page);
      await post('/appointments', {
        patientId,
        practitionerRoleId,
        locationId,
        startsAt: todayAt(start),
        endsAt: todayAt(end),
        visitType: 'CHECK_UP',
      });
    },
  };
}

/**
 * Blocks the whole clinic today, and leaves in sight the two appointments of today it overlaps: the
 * cancelled one does not count (M06-T07).
 */
export async function blockToday(page: Page): Promise<void> {
  const [year, month, day] = todayAt('00:00').slice(0, 10).split('-');
  await blockClinic(page, `${day}/${month}/${year}`);
  await expect(page.getByText('Al guardar el bloqueo, pisaba 2 citas.')).toBeVisible();
}

/** Blocks the whole clinic a day (`dd/mm/yyyy`), as a holiday. */
export async function blockClinic(page: Page, day: string): Promise<void> {
  await page.goto('/configuracion/agenda');
  const block = page.getByRole('form', { name: 'Nuevo bloqueo' });
  await block.getByRole('combobox', { name: 'Qué se bloquea' }).click();
  await page.getByRole('option', { name: 'Toda la clínica' }).click();
  await block.getByRole('combobox', { name: 'Motivo' }).click();
  await page.getByRole('option', { name: 'Festivo' }).click();
  await block.locator('[formcontrolname=startsOn]').fill(day);
  await block.locator('[formcontrolname=startsOn]').blur();
  await block.getByRole('button', { name: 'Añadir bloqueo' }).click();
}

/** Fills «Nueva cita» for a check-up of the patient, all but its time (M06-T05). */
export async function fillAppointment(page: Page, patient: string, practitioner: string): Promise<Locator> {
  await page.goto('/agenda/nueva');
  const form = page.getByRole('form', { name: 'Datos de la nueva cita' });
  await form.getByRole('combobox', { name: 'Paciente' }).fill(patient);
  await page.getByRole('option', { name: new RegExp(patient) }).click();
  await form.getByRole('combobox', { name: 'Tipo de visita' }).click();
  await page.getByRole('option', { name: 'Revisión' }).click();
  await form.getByRole('combobox', { name: 'Profesional' }).click();
  await page.getByRole('option', { name: practitioner }).click();
  return form;
}

/** The point in the middle of what is on screen, or `down` pixels below it. */
async function middle(item: Locator, down = 0): Promise<{ x: number; y: number }> {
  await item.scrollIntoViewIfNeeded();
  const box = await item.boundingBox();
  if (!box) {
    throw new Error('The appointment is not on screen');
  }
  return { x: box.x + box.width / 2, y: box.y + box.height / 2 + down };
}

/** Drags an appointment with the mouse. The grid draws two pixels a minute. */
export async function dragDown(page: Page, item: Locator, minutes: number): Promise<void> {
  const from = await middle(item);
  await page.mouse.move(from.x, from.y);
  await page.mouse.down();
  await page.mouse.move(from.x, from.y + minutes * 2, { steps: 8 });
  await page.mouse.up();
}

/** Holds an appointment at the bottom edge of the grid until it has scrolled some hours, and lets it go. */
export async function dragToEdge(page: Page, item: Locator, scroller: Locator): Promise<string> {
  const scrolled = () => scroller.evaluate((element) => element.scrollTop);
  const from = await middle(item);
  const before = await scrolled();
  const bottom = await scroller.evaluate((element) =>
    Math.min(window.innerHeight, element.getBoundingClientRect().bottom),
  );
  await page.mouse.move(from.x, from.y);
  await page.mouse.down();
  await page.mouse.move(from.x, bottom - 5, { steps: 8 });
  await expect.poll(scrolled).toBeGreaterThan(before + 400);
  // Away from the edge it stops, so what is read is where it lands.
  await page.mouse.move(from.x, bottom - 120, { steps: 4 });
  const target = await scroller.locator('.time-grid__target').innerText();
  await page.mouse.up();
  return target.slice(0, 5);
}

/** A finger on an appointment that moves down or, with a negative distance, up. */
export async function touch(page: Page, item: Locator, distance: number, restMs: number): Promise<void> {
  const from = await middle(item);
  const browser = await page.context().newCDPSession(page);
  const send = (type: 'touchStart' | 'touchMove' | 'touchEnd', y?: number) =>
    browser.send('Input.dispatchTouchEvent', {
      type,
      touchPoints: y === undefined ? [] : [{ x: from.x, y }],
    });
  await browser.send('Emulation.setTouchEmulationEnabled', { enabled: true });
  try {
    await send('touchStart', from.y);
    // How long it rests is what tells moving an appointment from scrolling.
    await page.waitForTimeout(restMs);
    for (let step = 1; step <= 10; step++) {
      await send('touchMove', from.y + (distance * step) / 10);
    }
    await send('touchEnd');
  } finally {
    await browser.send('Emulation.setTouchEmulationEnabled', { enabled: false });
    await browser.detach();
  }
}

/** Opens the clinic on Monday mornings, and gives the practitioner a slot then (M06-T07). */
async function giveSchedule(page: Page, practitioner: string): Promise<void> {
  const monday = page.locator('fieldset[data-day=MONDAY]');
  await monday.getByRole('button', { name: 'Añadir tramo' }).click();
  await monday.locator('[formcontrolname=openingTime]').fill('09:00');
  await monday.locator('[formcontrolname=closingTime]').fill('14:00');
  const hours = page.getByRole('region', { name: 'Horario de apertura' });
  await hours.getByRole('button', { name: 'Guardar', exact: true }).click();
  await expect(page.getByText('Horario guardado.')).toBeVisible();

  await page.goto('/configuracion/agenda');
  await expect(page.getByRole('combobox', { name: 'Profesional' })).toContainText(practitioner);
  const slot = page.getByRole('form', { name: 'Nueva franja' });
  await slot.getByRole('combobox', { name: 'Día' }).click();
  await page.getByRole('option', { name: 'Lunes' }).click();
  await expect(slot).toContainText('La clínica abre 09:00–14:00.');
  await slot.locator('[formcontrolname=startTime]').fill('09:30');
  await slot.locator('[formcontrolname=endTime]').fill('13:30');
  await slot.getByRole('button', { name: 'Añadir franja' }).click();
  await expect(page.getByText('Franja añadida al horario.')).toBeVisible();
  await expect(page.getByRole('row', { name: /^Lunes .*09:30–13:30/ })).toBeVisible();
}

/** The API as the application calls it: its address, token and clinic come from one of its requests. */
async function clinicApi(page: Page) {
  const asked = page.waitForRequest((request) => request.url().includes('/clinic/appointments?'));
  await page.goto('/agenda');
  const request = await asked;
  const base = request.url().replace(/\/appointments\?.*$/, '');
  const { authorization = '', 'x-clinic-id': clinic = '' } = await request.allHeaders();
  const headers = { authorization, 'x-clinic-id': clinic };
  return {
    async onlyId(path: string): Promise<string> {
      const response = await page.request.get(base + path, { headers });
      expect(response.status()).toBe(200);
      const { content } = (await response.json()) as { content: { id: string }[] };
      expect(content).toHaveLength(1);
      return content[0]?.id ?? '';
    },
    async post(path: string, data: object): Promise<{ id: string; version: number }> {
      const response = await page.request.post(base + path, {
        headers: { ...headers, 'idempotency-key': randomUUID() },
        data,
      });
      expect(response.ok(), `${path} answered ${response.status()}`).toBe(true);
      return (await response.json()) as { id: string; version: number };
    },
  };
}

/** Today at a time of the clinic, which is in Madrid, wherever the tests run. */
function todayAt(time: string): string {
  const parts = new Intl.DateTimeFormat('en-US', {
    timeZone: 'Europe/Madrid',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    timeZoneName: 'longOffset',
  }).formatToParts(new Date());
  const part = (type: string) => parts.find((candidate) => candidate.type === type)?.value ?? '';
  const offset = part('timeZoneName').replace('GMT', '');
  return `${part('year')}-${part('month')}-${part('day')}T${time}:00${offset}`;
}
