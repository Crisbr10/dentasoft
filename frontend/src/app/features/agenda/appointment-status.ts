import { AppointmentSummary } from '../../api/models/appointment-summary';
import { dateIn } from '../../shared/time-grid/zoned-day';
import { AppointmentStatus } from './agenda-grid';

/** The changes of status the backend allows (ADR 0038), in the order they are offered. */
const NEXT: Record<AppointmentStatus, readonly AppointmentStatus[]> = {
  SCHEDULED: ['CONFIRMED', 'ARRIVED', 'NO_SHOW', 'CANCELLED'],
  CONFIRMED: ['ARRIVED', 'NO_SHOW', 'CANCELLED'],
  ARRIVED: ['IN_PROGRESS', 'CANCELLED'],
  IN_PROGRESS: ['FULFILLED'],
  FULFILLED: [],
  NO_SHOW: ['ARRIVED'],
  CANCELLED: [],
};

/**
 * What an appointment may become now. It is only missed once it has started, and a missed one only
 * comes back on its own day, in the clinic's time zone. The backend checks the same again.
 */
export function nextStatuses(
  { status = 'SCHEDULED', startsAt }: AppointmentSummary,
  now: number,
  timeZone: string,
): readonly AppointmentStatus[] {
  const start = Date.parse(startsAt ?? '');
  if (status === 'NO_SHOW' && dateIn(start, timeZone) !== dateIn(now, timeZone)) {
    return [];
  }
  return NEXT[status].filter((next) => next !== 'NO_SHOW' || now >= start);
}
