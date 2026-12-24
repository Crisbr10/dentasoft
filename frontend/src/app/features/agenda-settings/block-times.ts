import { dateIn, zonedDay } from '../../shared/time-grid/zoned-day';
import { addDays } from '../agenda/agenda-days';
import { instantAt, timeAt } from '../agenda/clinic-times';

// A block is two instants for the backend; a person writes days and hours of the clinic. Days are
// `yyyy-mm-dd` texts and times `HH:mm`, always in the clinic's time zone.

/** When a block is, as the form asks for it. `endsOn` is included. */
export interface BlockPeriod {
  readonly allDay: boolean;
  readonly startsOn: string;
  readonly endsOn: string;
  /** Only when it is not for whole days. */
  readonly startTime: string;
  readonly endTime: string;
}

export interface Interval {
  readonly startsAt: string;
  /** Not included. */
  readonly endsAt: string;
}

/** How many days the list covers: the backend accepts 366, and a clock change may add an hour. */
const LIST_DAYS = 365;

/** Whole days go from midnight to midnight, whatever they last; null if a time does not exist. */
export function intervalOf(period: BlockPeriod, timeZone: string): Interval | null {
  const start = period.allDay
    ? zonedDay(period.startsOn, timeZone).start
    : instantAt(period.startsOn, period.startTime, timeZone, 'start');
  const end = period.allDay
    ? zonedDay(period.endsOn, timeZone).end
    : instantAt(period.endsOn, period.endTime, timeZone, 'end');
  return start === null || end === null
    ? null
    : { startsAt: new Date(start).toISOString(), endsAt: new Date(end).toISOString() };
}

/** The days and hours of a block, which is for whole days if it goes from midnight to midnight. */
export function blockPeriod(startsAt: string, endsAt: string, timeZone: string): BlockPeriod {
  const start = Date.parse(startsAt);
  const end = Date.parse(endsAt);
  const startsOn = dateIn(start, timeZone);
  const lastDay = dateIn(end - 1, timeZone);
  if (zonedDay(startsOn, timeZone).start === start && zonedDay(lastDay, timeZone).end === end) {
    return { allDay: true, startsOn, endsOn: lastDay, startTime: '', endTime: '' };
  }
  return {
    allDay: false,
    startsOn,
    endsOn: dateIn(end, timeZone),
    startTime: timeAt(start, timeZone),
    endTime: timeAt(end, timeZone),
  };
}

/** The period of the list that starts on a day. */
export function listPeriod(
  date: string,
  timeZone: string,
): { readonly from: string; readonly to: string; readonly lastDay: string } {
  const lastDay = addDays(date, LIST_DAYS - 1);
  return {
    from: new Date(zonedDay(date, timeZone).start).toISOString(),
    to: new Date(zonedDay(lastDay, timeZone).end).toISOString(),
    lastDay,
  };
}
