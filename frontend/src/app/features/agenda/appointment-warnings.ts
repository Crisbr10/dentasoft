import { AgendaBlock } from '../../api/models/agenda-block';
import { ScheduleSlot } from '../../api/models/schedule-slot';
import { Slot } from '../../api/models/slot';
import {
  DAY_MINUTES,
  MINUTE,
  dateIn,
  wallMinutes,
  zonedDay,
} from '../../shared/time-grid/zoned-day';

// The backend gives an appointment at any time (ADR 0040): it is the screen that says it falls
// outside the schedules, on a block or in the past, and asks before going on.

/** Why someone may not want an appointment there. */
export type AppointmentWarning =
  | { readonly kind: 'past' }
  | { readonly kind: 'closed' }
  | { readonly kind: 'notWorking' }
  | {
      readonly kind: 'block';
      readonly scope: NonNullable<AgendaBlock['scope']>;
      readonly reason: NonNullable<AgendaBlock['reason']>;
    };

/** Where and when an appointment would be. */
export interface AppointmentPlace {
  /** Instants in milliseconds; the end is not included. */
  readonly start: number;
  readonly end: number;
  readonly practitionerRoleId: string;
  readonly locationId: string | null;
}

export interface AgendaRules {
  readonly timeZone: string;
  /** The instant it is asked at, in milliseconds. */
  readonly now: number;
  readonly openingHours: readonly Slot[];
  readonly schedules: readonly ScheduleSlot[];
  readonly blocks: readonly AgendaBlock[];
}

/** A stretch of the clock, in minutes from midnight; the end is not included. */
interface Stretch {
  readonly from: number;
  readonly to: number;
}

const DAYS: readonly NonNullable<Slot['dayOfWeek']>[] = [
  'SUNDAY',
  'MONDAY',
  'TUESDAY',
  'WEDNESDAY',
  'THURSDAY',
  'FRIDAY',
  'SATURDAY',
];

/**
 * What is unusual about the time of an appointment. It has already passed, or, by the same rules as
 * the search of free slots, the clinic is closed, the practitioner does not work then, or a block of the clinic, of the
 * practitioner or of its room takes it. None if it is an ordinary one.
 */
export function warningsOf(place: AppointmentPlace, rules: AgendaRules): AppointmentWarning[] {
  const date = dateIn(place.start, rules.timeZone);
  const day = zonedDay(date, rules.timeZone);
  const weekday = DAYS[new Date(`${date}T00:00:00Z`).getUTCDay()];
  // One that goes on after midnight is outside the hours of its day.
  const time: Stretch = {
    from: wallMinutes(day, place.start),
    to: place.end > day.end ? Infinity : wallMinutes(day, place.end),
  };
  const opening = rules.openingHours
    .filter(({ dayOfWeek }) => dayOfWeek === weekday)
    .map(({ openingTime, closingTime }) => stretch(openingTime, closingTime));
  const working = rules.schedules
    .filter(
      (slot) =>
        slot.practitionerRoleId === place.practitionerRoleId &&
        slot.dayOfWeek === weekday &&
        (slot.validFrom ?? '') <= date &&
        // The backend sends null for a schedule without an end.
        (!slot.validTo || date <= slot.validTo),
    )
    .map(({ startTime, endTime }) => stretch(startTime, endTime));

  const warnings: AppointmentWarning[] = [];
  // By the minute, as the clock shows it: one that starts right now is not past.
  if (place.start < Math.floor(rules.now / MINUTE) * MINUTE) {
    warnings.push({ kind: 'past' });
  }
  if (!covers(opening, time)) {
    warnings.push({ kind: 'closed' });
  }
  if (!covers(working, time)) {
    warnings.push({ kind: 'notWorking' });
  }
  for (const block of rules.blocks) {
    if (blocks(block, place)) {
      warnings.push({
        kind: 'block',
        scope: block.scope ?? 'CLINIC',
        reason: block.reason ?? 'OTHER',
      });
    }
  }
  return warnings;
}

function blocks(block: AgendaBlock, place: AppointmentPlace): boolean {
  const overlaps =
    Date.parse(block.startsAt ?? '') < place.end && Date.parse(block.endsAt ?? '') > place.start;
  switch (block.scope) {
    case 'PRACTITIONER':
      return overlaps && block.practitionerRoleId === place.practitionerRoleId;
    case 'ROOM':
      return overlaps && place.locationId !== null && block.locationId === place.locationId;
    default:
      return overlaps;
  }
}

/** Whether the stretches cover a time between them: two that meet count as one. */
function covers(stretches: readonly Stretch[], time: Stretch): boolean {
  let reached = time.from;
  for (const { from, to } of [...stretches].sort((a, b) => a.from - b.from)) {
    if (from <= reached && to > reached) {
      reached = to;
    }
  }
  return reached > time.from && reached >= time.to;
}

function stretch(from: string | undefined, to: string | undefined): Stretch {
  return { from: minutesOf(from), to: minutesOf(to) };
}

/** `09:30` or `09:30:00` in minutes. */
function minutesOf(time: string | undefined): number {
  const [hour, minute] = (time ?? '').split(':').map(Number);
  return Math.min(hour * 60 + minute, DAY_MINUTES);
}
