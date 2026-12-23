/**
 * A calendar day in the time zone of the clinic, whatever the zone of the browser, with the clock
 * change it may have. `Temporal` would do this, but Safari does not have it yet, so the offsets
 * come from `Intl`. All instants are epoch milliseconds, and all wall times are minutes from the
 * day's midnight on the clock.
 */
export interface ZonedDay {
  /** First instant of the day, and first instant of the next one. */
  readonly start: number;
  readonly end: number;
  /** Local midnight as if it were UTC: what turns a local time into wall minutes. */
  readonly midnight: number;
  /** UTC offset before and after the clock change, in milliseconds; equal on any other day. */
  readonly before: number;
  readonly after: number;
  /** When the clock changes, or null if it does not change this day. */
  readonly change: number | null;
}

/** A stretch of the clock, in wall minutes: `from` included, `to` excluded. */
export interface WallRange {
  readonly from: number;
  readonly to: number;
}

export const MINUTE = 60_000;
export const DAY_MINUTES = 1_440;
const DAY = DAY_MINUTES * MINUTE;

const formats = new Map<string, Intl.DateTimeFormat>();

function formatOf(timeZone: string): Intl.DateTimeFormat {
  let format = formats.get(timeZone);
  if (!format) {
    format = new Intl.DateTimeFormat('en-US', {
      timeZone,
      calendar: 'gregory',
      numberingSystem: 'latn',
      hourCycle: 'h23',
      year: 'numeric',
      month: 'numeric',
      day: 'numeric',
      hour: 'numeric',
      minute: 'numeric',
      second: 'numeric',
    });
    formats.set(timeZone, format);
  }
  return format;
}

/** What the calendar and the clock of the zone show at an instant. */
function partsAt(
  instant: number,
  timeZone: string,
): (type: Intl.DateTimeFormatPartTypes) => number {
  const parts = new Map(
    formatOf(timeZone)
      .formatToParts(instant)
      .map(({ type, value }) => [type, Number(value)]),
  );
  return (type) => parts.get(type) ?? 0;
}

/** How far the zone's clock is ahead of UTC at an instant, in milliseconds. */
function offsetAt(instant: number, timeZone: string): number {
  const second = Math.floor(instant / 1_000) * 1_000;
  const part = partsAt(second, timeZone);
  const local = Date.UTC(
    part('year'),
    part('month') - 1,
    part('day'),
    part('hour'),
    part('minute'),
    part('second'),
  );
  return local - second;
}

/** The first instant of the local day whose midnight, read as UTC, is `midnight`. */
function firstInstant(midnight: number, timeZone: string): number {
  const before = offsetAt(midnight - DAY, timeZone);
  const after = offsetAt(midnight + DAY, timeZone);
  const early = midnight - before;
  if (offsetAt(early, timeZone) === before) {
    return early;
  }
  const late = midnight - after;
  // Neither fits when the clock skips midnight: the day starts at the change itself.
  return offsetAt(late, timeZone) === after ? late : early;
}

/** The day `yyyy-mm-dd` it is in a time zone at an instant. */
export function dateIn(instant: number, timeZone: string): string {
  const part = partsAt(instant, timeZone);
  const two = (value: number) => String(value).padStart(2, '0');
  return `${String(part('year')).padStart(4, '0')}-${two(part('month'))}-${two(part('day'))}`;
}

/** The day `yyyy-mm-dd` in a time zone. */
export function zonedDay(date: string, timeZone: string): ZonedDay {
  const midnight = Date.parse(`${date}T00:00:00Z`);
  if (Number.isNaN(midnight)) {
    throw new Error('zonedDay: the date is not yyyy-mm-dd');
  }
  const start = firstInstant(midnight, timeZone);
  const end = firstInstant(midnight + DAY, timeZone);
  const before = offsetAt(start, timeZone);
  const after = offsetAt(end - 1, timeZone);
  return {
    start,
    end,
    midnight,
    before,
    after,
    change: before === after ? null : changeBetween(start, end, before, timeZone),
  };
}

function changeBetween(start: number, end: number, before: number, timeZone: string): number {
  let low = start;
  let high = end;
  while (high - low > 1_000) {
    const middle = Math.floor((low + high) / 2_000) * 1_000;
    if (offsetAt(middle, timeZone) === before) {
      low = middle;
    } else {
      high = middle;
    }
  }
  return high;
}

/** What the clock says at an instant of the day; its end is 24:00. */
export function wallMinutes(day: ZonedDay, instant: number): number {
  if (instant >= day.end) {
    return DAY_MINUTES;
  }
  const inside = Math.max(day.start, instant);
  const offset = day.change !== null && inside >= day.change ? day.after : day.before;
  return (inside + offset - day.midnight) / MINUTE;
}

/** The hours the clock shows twice this day (the October change), or null. */
export function repeatedHours(day: ZonedDay): WallRange | null {
  if (day.change === null || day.after > day.before) {
    return null;
  }
  const to = (day.change + day.before - day.midnight) / MINUTE;
  return { from: to - (day.before - day.after) / MINUTE, to };
}

/** The hours the clock skips this day (the March change), or null. */
export function skippedHours(day: ZonedDay): WallRange | null {
  const first = wallMinutes(day, day.start);
  if (first > 0) {
    return { from: 0, to: first };
  }
  if (day.change === null || day.after < day.before) {
    return null;
  }
  const from = (day.change + day.before - day.midnight) / MINUTE;
  return { from, to: from + (day.after - day.before) / MINUTE };
}
