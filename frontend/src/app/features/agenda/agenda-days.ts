import { AgendaView } from '../../core/preferences/agenda-options';
import { fromIsoDate, toIsoDate } from '../../shared/forms/dates';
import { zonedDay } from '../../shared/time-grid/zoned-day';

// Days are `yyyy-mm-dd` texts: calendar days of the clinic, never instants. They only become a
// `Date` at local midnight to count days and to be written, and instants with the clinic's zone.

const WEEK_DAYS = 7;

function localDate(date: string): Date {
  const day = fromIsoDate(date);
  if (day === null) {
    throw new Error('agenda: the date is not yyyy-mm-dd');
  }
  return day;
}

export function addDays(date: string, days: number): string {
  const day = localDate(date);
  return toIsoDate(new Date(day.getFullYear(), day.getMonth(), day.getDate() + days));
}

/** The days a view shows: the one chosen, or its whole week, from Monday to Sunday. */
export function daysOf(view: AgendaView, date: string): readonly string[] {
  if (view !== 'WEEK') {
    return [date];
  }
  const monday = addDays(date, -((localDate(date).getDay() + 6) % WEEK_DAYS));
  return Array.from({ length: WEEK_DAYS }, (_, index) => addDays(monday, index));
}

/** The day to go to with «anterior» (-1) and «siguiente» (1): a day or a week away. */
export function stepFrom(view: AgendaView, date: string, direction: -1 | 1): string {
  return addDays(date, direction * (view === 'WEEK' ? WEEK_DAYS : 1));
}

/** From the first instant of the first day to the first one after the last, in the clinic's zone. */
export function periodOf(days: readonly string[], timeZone: string): { from: string; to: string } {
  return {
    from: new Date(zonedDay(days[0], timeZone).start).toISOString(),
    to: new Date(zonedDay(days[days.length - 1], timeZone).end).toISOString(),
  };
}

const FULL_DAY = new Intl.DateTimeFormat('es-ES', { dateStyle: 'full' });
const LONG_DAY = new Intl.DateTimeFormat('es-ES', { dateStyle: 'long' });
const SHORT_DAY = new Intl.DateTimeFormat('es-ES', {
  weekday: 'short',
  day: 'numeric',
  month: 'short',
});

/** «martes, 12 de enero de 2027», or «11–17 de enero de 2027». */
export function periodText(days: readonly string[]): string {
  const first = localDate(days[0]);
  return days.length === 1
    ? FULL_DAY.format(first)
    : LONG_DAY.formatRange(first, localDate(days[days.length - 1]));
}

/** «mar, 12 ene»: the heading of a day of the week. */
export function shortDayText(date: string): string {
  return SHORT_DAY.format(localDate(date));
}
