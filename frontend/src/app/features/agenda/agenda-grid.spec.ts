import { AppointmentSummary } from '../../api/models/appointment-summary';
import { es } from '../../../testing/i18n';
import {
  AgendaContent,
  AppointmentStatus,
  NO_ROOM,
  STATUS_COLORS,
  columnsOf,
  itemsOf,
  placeAfter,
} from './agenda-grid';

/** The real texts, as Transloco gives them. */
function translate(key: string, params: Record<string, unknown> = {}): string {
  const text = key
    .split('.')
    .reduce<unknown>((node, part) => (node as Record<string, unknown>)[part], es) as string;
  return text.replace(/{{\s*(\w+)\s*}}/g, (_, name: string) => String(params[name]));
}

// Invented people: never real data, not even in tests (AGENTS.md).
const APPOINTMENT: AppointmentSummary = {
  id: 'cita-1',
  patientId: 'paciente-1',
  patient: { givenName: 'Ana', familyName: 'Prueba Ejemplo', deactivated: false },
  practitionerRoleId: 'p1',
  locationId: 'g1',
  startsAt: '2027-01-12T08:00:00Z',
  endsAt: '2027-01-12T08:30:00Z',
  status: 'CONFIRMED',
  visitType: 'CHECK_UP',
};

function content(change: Partial<AgendaContent> = {}): AgendaContent {
  return {
    view: 'DAY',
    days: ['2027-01-12'],
    timeZone: 'Europe/Madrid',
    practitioners: [
      { id: 'p1', displayName: 'Dra. Uno', agendaColor: '#2563EB', status: 'ACTIVE' },
      { id: 'p2', displayName: 'Dr. Dos', agendaColor: '#DB2777', status: 'ACTIVE' },
      { id: 'p3', displayName: 'Dra. Antigua', agendaColor: '#CA8A04', status: 'INACTIVE' },
    ],
    rooms: [
      { id: 'g1', name: 'Gabinete 1', color: '#7C3AED', status: 'ACTIVE' },
      { id: 'g2', name: 'Gabinete 2', color: '#0891B2', status: 'INACTIVE' },
    ],
    practitionerId: null,
    roomId: null,
    colorBy: 'PRACTITIONER',
    appointments: [APPOINTMENT],
    unsavedId: null,
    translate,
    ...change,
  };
}

const names = (value: AgendaContent) => columnsOf(value).map((column) => column.name);

describe('the columns of the agenda', () => {
  it('has one for each active practitioner, with their colour, also without appointments', () => {
    expect(columnsOf(content())).toEqual([
      { id: 'p1', name: 'Dra. Uno', date: '2027-01-12', color: '#2563EB' },
      { id: 'p2', name: 'Dr. Dos', date: '2027-01-12', color: '#DB2777' },
    ]);
  });

  it('adds whoever has appointments that day, inactive or not known yet', () => {
    const appointments = [
      { ...APPOINTMENT, practitionerRoleId: 'p3' },
      { ...APPOINTMENT, id: 'cita-2', practitionerRoleId: 'nuevo' },
    ];
    const value = content({ appointments });

    expect(names(value)).toEqual([
      'Dra. Uno',
      'Dr. Dos',
      'Dra. Antigua',
      'Profesional sin identificar',
    ]);
    const ids = columnsOf(value).map((column) => column.id);
    expect(itemsOf(value).every((item) => ids.includes(item.columnId))).toBe(true);
  });

  it('has only the practitioner or the room chosen', () => {
    expect(names(content({ practitionerId: 'p2', appointments: [] }))).toEqual(['Dr. Dos']);
    expect(names(content({ view: 'DAY_ROOM', roomId: 'g1' }))).toEqual(['Gabinete 1']);
  });

  it('has the rooms and always «Sin gabinete», where the appointments without one are', () => {
    const roomless = { ...APPOINTMENT, id: 'cita-2', locationId: undefined };
    const value = content({ view: 'DAY_ROOM', appointments: [APPOINTMENT, roomless] });

    expect(names(value)).toEqual(['Gabinete 1', 'Sin gabinete']);
    expect(itemsOf(value).map((item) => item.columnId)).toEqual(['g1', NO_ROOM]);
    expect(names(content({ view: 'DAY_ROOM', appointments: [] }))).toContain('Sin gabinete');
  });

  it('has «Sin gabinete» once when the backend sends the room as null', () => {
    // The generated type says «undefined», but the backend writes the field, with null.
    const roomless = { ...APPOINTMENT, locationId: null as unknown as undefined };
    const value = content({ view: 'DAY_ROOM', appointments: [roomless] });

    expect(names(value)).toEqual(['Gabinete 1', 'Sin gabinete']);
    expect(itemsOf(value)[0].columnId).toBe(NO_ROOM);
  });

  it('has the days of the week, and each appointment in its day of the clinic', () => {
    // 23:30 UTC on Monday is 00:30 on Tuesday in Madrid.
    const late = {
      ...APPOINTMENT,
      startsAt: '2027-01-11T23:30:00Z',
      endsAt: '2027-01-12T00:00:00Z',
    };
    const value = content({
      view: 'WEEK',
      days: ['2027-01-11', '2027-01-12'],
      practitionerId: 'p1',
      appointments: [late],
    });

    expect(names(value)).toEqual(['lun, 11 ene', 'mar, 12 ene']);
    expect(itemsOf(value)[0].columnId).toBe('2027-01-12');
  });
});

describe('the appointments of the agenda', () => {
  const item = (change: Partial<AppointmentSummary> = {}, more: Partial<AgendaContent> = {}) =>
    itemsOf(content({ ...more, appointments: [{ ...APPOINTMENT, ...change }] }))[0];

  it('says who, the status, the type and what the column does not', () => {
    expect(item()).toEqual({
      id: 'cita-1',
      columnId: 'p1',
      start: new Date('2027-01-12T08:00:00Z'),
      end: new Date('2027-01-12T08:30:00Z'),
      title: 'Prueba Ejemplo, Ana',
      detail: 'Confirmada · Revisión · Gabinete 1',
      color: '#2563EB',
      fixed: false,
      dimmed: false,
    });
    expect(item({}, { view: 'DAY_ROOM' }).detail).toBe('Confirmada · Revisión · Dra. Uno');
    expect(item({ locationId: undefined }).detail).toContain('Sin gabinete');
    expect(item({ specialCase: true }).detail).toBe(
      'Confirmada · Caso especial · Revisión · Gabinete 1',
    );
  });

  it('says «Paciente dado de baja» when the backend sends no name', () => {
    expect(item({ patient: { deactivated: true } }).title).toBe('Paciente dado de baja');
    expect(
      item({ patient: { givenName: 'Ana', familyName: 'Prueba', deactivated: true } }).title,
    ).toBe('Prueba, Ana');
  });

  it('takes the colour of the status when the user prefers it, always with its text', () => {
    for (const status of Object.keys(STATUS_COLORS) as AppointmentStatus[]) {
      const drawn = item({ status }, { colorBy: 'STATUS' });
      expect(drawn.color).toBe(STATUS_COLORS[status]);
      expect(drawn.detail).toContain(es.agenda.statuses[status]);
    }
    expect(new Set(Object.values(STATUS_COLORS)).size).toBe(7);
  });

  it('dims only the no-shows and the cancelled ones', () => {
    const dimmed = (Object.keys(STATUS_COLORS) as AppointmentStatus[]).filter(
      (status) => item({ status }).dimmed,
    );
    expect(dimmed).toEqual(['NO_SHOW', 'CANCELLED']);
  });

  it('lets move only the statuses the backend does', () => {
    const movable = (Object.keys(STATUS_COLORS) as AppointmentStatus[]).filter(
      (status) => !item({ status }).fixed,
    );
    expect(movable).toEqual(['SCHEDULED', 'CONFIRMED', 'ARRIVED']);
  });

  it('says first which one is not saved where it is drawn', () => {
    expect(item({}, { unsavedId: 'cita-1' }).detail).toMatch(/^Sin guardar · /);
    expect(item({}, { unsavedId: 'cita-2' }).detail).not.toContain('Sin guardar');
  });
});

describe('where a move leaves an appointment', () => {
  const start = new Date('2027-01-13T09:00:00Z');
  const end = new Date('2027-01-13T09:30:00Z');
  const to = (columnId: string) => ({ id: 'cita-1', columnId, start, end });
  const at = { start: start.getTime(), end: end.getTime() };

  it('changes what the column is, and nothing else', () => {
    const own = { practitionerRoleId: 'p1', locationId: 'g1' };
    expect(placeAfter('DAY', APPOINTMENT, to('p2'))).toEqual({
      ...at,
      ...own,
      practitionerRoleId: 'p2',
    });
    expect(placeAfter('DAY_ROOM', APPOINTMENT, to('g2'))).toEqual({
      ...at,
      ...own,
      locationId: 'g2',
    });
    expect(placeAfter('DAY_ROOM', APPOINTMENT, to(NO_ROOM))).toEqual({
      ...at,
      ...own,
      locationId: null,
    });
    expect(placeAfter('WEEK', APPOINTMENT, to('2027-01-13'))).toEqual({ ...at, ...own });
  });
});
