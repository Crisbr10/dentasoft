import { Injectable, Provider } from '@angular/core';
import {
  DateAdapter,
  MAT_DATE_FORMATS,
  MAT_DATE_LOCALE,
  MAT_NATIVE_DATE_FORMATS,
  MatDateFormats,
  NativeDateAdapter,
} from '@angular/material/core';
import { MatDatepickerIntl } from '@angular/material/datepicker';

import { DatepickerIntl } from './datepicker-intl';

/**
 * Calendar days without a time (a birth date, a filter day) are `Date` objects at local midnight
 * in the form and `yyyy-mm-dd` text in the API. Both conversions read and write the local
 * year, month and day only: `toISOString()` and `new Date('yyyy-mm-dd')` work in UTC and move the
 * day by one in any time zone west or east of it.
 */

const ISO_DATE = /^(\d{4})-(\d{2})-(\d{2})$/;
const DAY_MONTH_YEAR = /^(\d{2})\/(\d{2})\/(\d{4})$/;

/** The `yyyy-mm-dd` text of a day, from its local year, month and day. */
export function toIsoDate(date: Date): string {
  const year = String(date.getFullYear()).padStart(4, '0');
  return `${year}-${twoDigits(date.getMonth() + 1)}-${twoDigits(date.getDate())}`;
}

/** The day of a `yyyy-mm-dd` text at local midnight, or null if the text is not a real day. */
export function fromIsoDate(text: string): Date | null {
  const match = ISO_DATE.exec(text);
  return match ? localDay(Number(match[1]), Number(match[2]), Number(match[3])) : null;
}

/** Today at local midnight. */
export function today(): Date {
  const now = new Date();
  return new Date(now.getFullYear(), now.getMonth(), now.getDate());
}

/**
 * The day at local midnight, or null if it does not exist (31/02) or its year is below 100,
 * which `new Date` would read as 19xx.
 */
function localDay(year: number, month: number, day: number): Date | null {
  const date = new Date(year, month - 1, day);
  const exists =
    date.getFullYear() === year && date.getMonth() === month - 1 && date.getDate() === day;
  return exists ? date : null;
}

function twoDigits(value: number): string {
  return String(value).padStart(2, '0');
}

/** How a date field shows its value. Any other display format is a calendar label. */
const DATE_INPUT = 'dd/mm/yyyy';

const DATE_FORMATS: MatDateFormats = {
  parse: { dateInput: DATE_INPUT },
  display: { ...MAT_NATIVE_DATE_FORMATS.display, dateInput: DATE_INPUT },
};

/**
 * Date fields read and write `dd/mm/yyyy` whatever the browser's language (#234). The native
 * adapter reads typed text with `Date.parse`, which takes 03/04/1980 as 4 March in English, and
 * corrects a day that does not exist; this one accepts only `dd/mm/yyyy` and a real day, and any
 * other text is an invalid date, which the datepicker reports as `matDatepickerParse`.
 */
@Injectable()
export class DayMonthYearDateAdapter extends NativeDateAdapter {
  override parse(value: unknown): Date | null {
    if (value instanceof Date) {
      return this.clone(value);
    }
    const text = typeof value === 'string' ? value.trim() : '';
    if (!text) {
      return null;
    }
    const match = DAY_MONTH_YEAR.exec(text);
    const date = match ? localDay(Number(match[3]), Number(match[2]), Number(match[1])) : null;
    return date ?? this.invalid();
  }

  override format(date: Date, displayFormat: unknown): string {
    if (displayFormat !== DATE_INPUT) {
      return super.format(date, displayFormat as object);
    }
    if (!this.isValid(date)) {
      throw new Error('DayMonthYearDateAdapter: cannot format an invalid date');
    }
    const year = String(date.getFullYear()).padStart(4, '0');
    return `${twoDigits(date.getDate())}/${twoDigits(date.getMonth() + 1)}/${year}`;
  }

  /** A `yyyy-mm-dd` text is a local day, not UTC midnight as the native adapter reads it. */
  override deserialize(value: unknown): Date | null {
    if (typeof value === 'string' && ISO_DATE.test(value)) {
      return fromIsoDate(value) ?? this.invalid();
    }
    return super.deserialize(value);
  }
}

/**
 * Date fields in Spanish and `dd/mm/yyyy`, with the calendar's texts from Transloco. Every
 * component with a calendar has it in its own `providers` (`design-rules.test.mjs` checks it), not
 * the app or the route (#231): `MatDatepickerModule` brings its own English texts, which hide
 * theirs, and a dialog does not see the providers of a route. It also keeps the datepicker out of
 * the initial bundle.
 */
export function provideDates(): Provider[] {
  return [
    { provide: MAT_DATE_LOCALE, useValue: 'es-ES' },
    { provide: DateAdapter, useClass: DayMonthYearDateAdapter },
    { provide: MAT_DATE_FORMATS, useValue: DATE_FORMATS },
    { provide: MatDatepickerIntl, useClass: DatepickerIntl },
  ];
}
