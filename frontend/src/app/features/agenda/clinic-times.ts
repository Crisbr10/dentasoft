import { TimeAxis, clockOf, clockText } from '../../shared/time-grid/time-axis';
import { dateIn, repeatedHours, skippedHours, zonedDay } from '../../shared/time-grid/zoned-day';

// Between the clock of the clinic and instants. Days are `yyyy-mm-dd` texts and times `HH:mm`,
// always in the clinic's time zone.

/**
 * The instant of a time of the clinic, or null if its clock skips it that day. An hour the clock
 * shows twice starts in the first pass and ends in the second one, so a period leaves no gap in it.
 */
export function instantAt(
  date: string,
  time: string,
  timeZone: string,
  edge: 'start' | 'end',
): number | null {
  const [hour, minute] = time.split(':').map(Number);
  const minutes = hour * 60 + minute;
  const day = zonedDay(date, timeZone);
  const skipped = skippedHours(day);
  if (skipped && minutes >= skipped.from && minutes < skipped.to) {
    return null;
  }
  const axis = new TimeAxis([day]);
  const repeated = repeatedHours(day);
  const second =
    edge === 'end' && repeated !== null && minutes > repeated.from && minutes < repeated.to;
  return axis.instantAt(
    day,
    second ? minutes + (repeated.to - repeated.from) : axis.positionOfWall(minutes),
  );
}

/** What the clinic's clock says at an instant. */
export function timeAt(instant: number, timeZone: string): string {
  return clockText(clockOf(zonedDay(dateIn(instant, timeZone), timeZone), instant).minutes);
}
