import {
  DAY_MINUTES,
  MINUTE,
  WallRange,
  ZonedDay,
  repeatedHours,
  skippedHours,
  wallMinutes,
} from './zoned-day';

/** A time on the clock; `pass` says which of the two when the clock shows it twice. */
export interface ClockTime {
  readonly minutes: number;
  readonly pass: 1 | 2 | null;
}

/**
 * The vertical axis the columns of the grid share, in minutes from midnight. On almost every day a
 * position is the time on the clock. On the day the clock goes back, the repeated hour is there
 * twice, one after the other, and the rest of the day comes after it; a column of another day has
 * nothing in the second one. On the day it goes forward, the skipped hour is empty in its column.
 * So a minute has the same height everywhere and the same hours line up in every column.
 */
export class TimeAxis {
  readonly repeated: WallRange | null;
  /** Length of the whole day on the axis: 24 hours, plus the repeated ones. */
  readonly length: number;
  private readonly extra: number;

  constructor(days: readonly ZonedDay[]) {
    this.repeated = days.map(repeatedHours).find((range) => range !== null) ?? null;
    this.extra = this.repeated ? this.repeated.to - this.repeated.from : 0;
    this.length = DAY_MINUTES + this.extra;
  }

  /**
   * Where an instant is. An `end` that falls just when the repeated hour begins stays before it, so
   * an item does not stretch over hours its day does not have.
   */
  positionOf(day: ZonedDay, instant: number, edge: 'start' | 'end' = 'start'): number {
    const wall = wallMinutes(day, instant);
    if (!this.repeated) {
      return wall;
    }
    if (repeatedHours(day) && day.change !== null) {
      return instant < day.change ? wall : wall + this.extra;
    }
    const first = edge === 'end' ? wall <= this.repeated.to : wall < this.repeated.to;
    return first ? wall : wall + this.extra;
  }

  /** The instant at a position. In a stretch the day does not have, the instant that follows it. */
  instantAt(day: ZonedDay, position: number): number {
    const missing = this.missingIn(day);
    const real =
      missing && position >= missing.from && position < missing.to ? missing.to : position;
    if (real >= this.length) {
      return day.end;
    }
    const second = this.repeated !== null && real >= this.repeated.to;
    const wall = second ? real - this.extra : real;
    const changed = repeatedHours(day) ? second : wall >= (skippedHours(day)?.to ?? Infinity);
    return day.midnight + wall * MINUTE - (changed ? day.after : day.before);
  }

  /** The stretch of the axis with no time in a day: its skipped hour, or another day's repeated one. */
  missingIn(day: ZonedDay): WallRange | null {
    const skipped = skippedHours(day);
    if (skipped) {
      return skipped;
    }
    return this.repeated && !repeatedHours(day)
      ? { from: this.repeated.to, to: this.repeated.to + this.extra }
      : null;
  }

  /** The axis position of a time on the clock; one inside the repeated hour, its first pass. */
  positionOfWall(minutes: number): number {
    return this.repeated && minutes >= this.repeated.to ? minutes + this.extra : minutes;
  }

  /** What the clock says at a position of the axis. */
  clockAt(position: number): ClockTime {
    if (!this.repeated || position < this.repeated.from) {
      return { minutes: position, pass: null };
    }
    if (position < this.repeated.to) {
      return { minutes: position, pass: 1 };
    }
    const minutes = position - this.extra;
    return { minutes, pass: minutes < this.repeated.to ? 2 : null };
  }
}

/** What the clock says at an instant of a day. */
export function clockOf(day: ZonedDay, instant: number): ClockTime {
  const minutes = wallMinutes(day, instant);
  const repeated = repeatedHours(day);
  if (!repeated || day.change === null || minutes < repeated.from || minutes >= repeated.to) {
    return { minutes, pass: null };
  }
  return { minutes, pass: instant < day.change ? 1 : 2 };
}

/** `HH:mm`, with 24:00 for the end of the day. */
export function clockText(minutes: number): string {
  const whole = Math.floor(minutes);
  const two = (value: number) => String(value).padStart(2, '0');
  return `${two(Math.floor(whole / 60))}:${two(whole % 60)}`;
}
