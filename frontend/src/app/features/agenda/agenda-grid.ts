import { AppointmentSummary } from '../../api/models/appointment-summary';
import { LocationDetails } from '../../api/models/location-details';
import { PractitionerDetails } from '../../api/models/practitioner-details';
import { AgendaColorBy, AgendaView } from '../../core/preferences/agenda-options';
import { TimeGridColumn, TimeGridItem, TimeGridMove } from '../../shared/time-grid/time-grid';
import { dateIn } from '../../shared/time-grid/zoned-day';
import { shortDayText } from './agenda-days';
import { AppointmentPlace } from './appointment-warnings';

export type AppointmentStatus = NonNullable<AppointmentSummary['status']>;

/** The column of the appointments without a room. No room has this id: theirs are UUIDs. */
export const NO_ROOM = 'no-room';

/**
 * The colour of each status, from the tokens of DESIGN.md. It never says the status alone: the
 * item has it in writing too.
 */
export const STATUS_COLORS: Record<AppointmentStatus, string> = {
  SCHEDULED: 'var(--ds-color-info)',
  CONFIRMED: 'var(--ds-color-primary)',
  ARRIVED: 'var(--ds-color-warning)',
  IN_PROGRESS: 'var(--ds-color-success)',
  FULFILLED: 'var(--ds-color-text-secondary)',
  NO_SHOW: 'var(--ds-color-error)',
  CANCELLED: 'var(--ds-color-text-disabled)',
};

/** The statuses that let an appointment move, as the backend has them (ADR 0038). */
const MOVABLE: readonly AppointmentStatus[] = ['SCHEDULED', 'CONFIRMED', 'ARRIVED'];

export function isMovable({ status = 'SCHEDULED' }: AppointmentSummary): boolean {
  return MOVABLE.includes(status);
}

/** Translates a key of es.json. */
export type Translate = (key: string, params?: Record<string, unknown>) => string;

/** What the agenda shows, and with whose names and colours. */
export interface AgendaContent {
  readonly view: AgendaView;
  readonly days: readonly string[];
  readonly timeZone: string;
  readonly practitioners: readonly PractitionerDetails[];
  readonly rooms: readonly LocationDetails[];
  /** Only this practitioner, or this room, in the day views; null for all of them. */
  readonly practitionerId: string | null;
  readonly roomId: string | null;
  readonly colorBy: AgendaColorBy;
  readonly appointments: readonly AppointmentSummary[];
  /** The appointment drawn where the user left it, which is not saved there. */
  readonly unsavedId: string | null;
  readonly translate: Translate;
}

/** The patient's name, or «Paciente dado de baja» for who may not see it (ADR 0029). */
export function patientName({ patient }: AppointmentSummary, translate: Translate): string {
  return patient?.familyName || patient?.givenName
    ? translate('patients.list.name', { family: patient.familyName, given: patient.givenName })
    : translate('agenda.patientDeactivated');
}

export function practitionerName(content: AgendaContent, id: string | undefined): string {
  const found = content.practitioners.find((practitioner) => practitioner.id === id);
  return found?.displayName ?? content.translate('agenda.unknownPractitioner');
}

export function roomName(content: AgendaContent, id: string | undefined): string {
  if (!id) {
    return content.translate('agenda.noRoom');
  }
  return (
    content.rooms.find((room) => room.id === id)?.name ?? content.translate('agenda.unknownRoom')
  );
}

/**
 * The columns. By practitioner or by room, every active one has its own, even without appointments;
 * an inactive one, or one created since the names were read, only if it has any: no appointment is
 * ever left out for want of a column.
 */
export function columnsOf(content: AgendaContent): TimeGridColumn[] {
  const { view, days, practitioners, rooms, practitionerId, roomId, appointments } = content;
  const date = days[0];
  if (view === 'WEEK') {
    return days.map((day) => ({ id: day, name: shortDayText(day), date: day }));
  }
  if (view === 'DAY') {
    const ids = columnIds(
      practitioners,
      practitionerId,
      appointments.map((appointment) => appointment.practitionerRoleId),
    );
    return ids.map((id) => ({
      id,
      name: practitionerName(content, id),
      date,
      color: practitioners.find((practitioner) => practitioner.id === id)?.agendaColor,
    }));
  }
  const ids = columnIds(
    rooms,
    roomId,
    appointments.map((appointment) => appointment.locationId),
  );
  const columns: TimeGridColumn[] = ids.map((id) => ({
    id,
    name: roomName(content, id),
    date,
    color: rooms.find((room) => room.id === id)?.color,
  }));
  return roomId === null
    ? [...columns, { id: NO_ROOM, name: content.translate('agenda.noRoom'), date }]
    : columns;
}

function columnIds(
  known: readonly { id?: string; status?: 'ACTIVE' | 'INACTIVE' }[],
  only: string | null,
  used: readonly (string | null | undefined)[],
): string[] {
  if (only !== null) {
    return [only];
  }
  const ids = known
    .filter(({ id, status }) => status === 'ACTIVE' || used.includes(id))
    .map(({ id }) => id);
  return [...new Set([...ids, ...used])].filter((id) => !!id) as string[];
}

export function itemsOf(content: AgendaContent): TimeGridItem[] {
  return content.appointments.map((appointment) => itemOf(content, appointment));
}

function itemOf(content: AgendaContent, appointment: AppointmentSummary): TimeGridItem {
  const { view, timeZone, colorBy, practitioners, translate } = content;
  const { status = 'SCHEDULED', visitType = 'OTHER', practitionerRoleId, locationId } = appointment;
  const start = new Date(appointment.startsAt ?? '');
  const columnId = {
    DAY: practitionerRoleId,
    DAY_ROOM: locationId ?? NO_ROOM,
    WEEK: dateIn(start.getTime(), timeZone),
  }[view];
  return {
    id: appointment.id ?? '',
    columnId: columnId ?? '',
    start,
    end: new Date(appointment.endsAt ?? ''),
    title: patientName(appointment, translate),
    detail: [
      ...(appointment.id === content.unsavedId ? [translate('agenda.move.unsaved')] : []),
      translate(`agenda.statuses.${status}`),
      ...(appointment.specialCase ? [translate('agenda.specialCase')] : []),
      translate(`agenda.visitTypes.${visitType}`),
      view === 'DAY_ROOM'
        ? practitionerName(content, practitionerRoleId)
        : roomName(content, locationId),
    ].join(' · '),
    color:
      colorBy === 'STATUS'
        ? STATUS_COLORS[status]
        : practitioners.find((practitioner) => practitioner.id === practitionerRoleId)?.agendaColor,
    fixed: !isMovable(appointment),
    dimmed: status === 'NO_SHOW' || status === 'CANCELLED',
  };
}

/**
 * Where a move of the grid leaves an appointment: its column is a practitioner, a room or a day, and
 * whatever the column does not say stays as it was.
 */
export function placeAfter(
  view: AgendaView,
  { practitionerRoleId, locationId }: AppointmentSummary,
  { columnId, start, end }: TimeGridMove,
): AppointmentPlace {
  const roomId = view === 'DAY_ROOM' ? columnId : (locationId ?? null);
  return {
    start: start.getTime(),
    end: end.getTime(),
    practitionerRoleId: view === 'DAY' ? columnId : (practitionerRoleId ?? ''),
    locationId: roomId === NO_ROOM ? null : roomId,
  };
}

/** The appointment as it would be in another place. */
export function atPlace(
  appointment: AppointmentSummary,
  { start, end, practitionerRoleId, locationId }: AppointmentPlace,
): AppointmentSummary {
  return {
    ...appointment,
    startsAt: new Date(start).toISOString(),
    endsAt: new Date(end).toISOString(),
    practitionerRoleId,
    locationId: locationId ?? undefined,
  };
}
