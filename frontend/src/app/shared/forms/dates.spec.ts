import { Component, inject } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { DateAdapter } from '@angular/material/core';
import { MatDatepickerIntl, MatDatepickerModule } from '@angular/material/datepicker';
import { MatDialog } from '@angular/material/dialog';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { translocoTesting } from '../../../testing/i18n';

import { DayMonthYearDateAdapter, fromIsoDate, provideDates, toIsoDate } from './dates';

/**
 * Each zone, with a day on which its clocks change. 1980-04-03 is the case of #234. In
 * America/Sao_Paulo, midnight did not exist on 2018-11-04: the day starts at 01:00.
 */
const ZONES = [
  { zone: 'Europe/Madrid', clockChange: '2024-03-31', offsets: [-60, -120] },
  { zone: 'UTC', clockChange: '2024-03-31', offsets: [0] },
  { zone: 'America/New_York', clockChange: '2024-03-10', offsets: [300, 240] },
  { zone: 'Pacific/Auckland', clockChange: '2024-04-07', offsets: [-780, -720] },
  { zone: 'America/Sao_Paulo', clockChange: '2018-11-04', offsets: [180, 120] },
];

/** Runs the test with the process in this time zone, and checks the zone took effect. */
function inTimeZone(zone: string, offsets: number[], test: () => void): void {
  vi.stubEnv('TZ', zone);
  try {
    expect(offsets).toContain(new Date(2024, 0, 15).getTimezoneOffset());
    test();
  } finally {
    vi.unstubAllEnvs();
  }
}

function adapter(): DateAdapter<Date> {
  TestBed.configureTestingModule({ providers: provideDates() });
  return TestBed.inject(DateAdapter);
}

/** A screen with a calendar, as the ones in features/: it carries `provideDates()` itself. */
@Component({
  selector: 'app-date-page',
  imports: [MatDatepickerModule],
  providers: [provideDates()],
  template: `
    <input [matDatepicker]="picker" [value]="day" />
    <mat-datepicker-toggle [for]="picker" />
    <mat-datepicker #picker />
  `,
})
class DatePage {
  protected readonly day = new Date(1980, 3, 3);
}

/** Opens the same screen as a dialog, from a page that knows nothing about dates. */
@Component({ selector: 'app-dialog-opener', template: '' })
class DialogOpener {
  constructor() {
    inject(MatDialog).open(DatePage);
  }
}

function element<T extends Element>(selector: string): T {
  const found = document.querySelector<T>(selector);
  if (!found) {
    throw new Error(`${selector} is not on the page`);
  }
  return found;
}

describe('dates', () => {
  it('uses the dd/mm/yyyy adapter', () => {
    expect(adapter()).toBeInstanceOf(DayMonthYearDateAdapter);
  });

  for (const { zone, clockChange, offsets } of ZONES) {
    describe(`in ${zone}`, () => {
      it('reads 03/04/1980 as 3 April and sends 1980-04-03', () => {
        inTimeZone(zone, offsets, () => {
          const dates = adapter();
          const date = dates.parse('03/04/1980', null);

          expect(date?.getFullYear()).toBe(1980);
          expect(date?.getMonth()).toBe(3);
          expect(date?.getDate()).toBe(3);
          expect(toIsoDate(date!)).toBe('1980-04-03');
        });
      });

      it('keeps 1980-04-03 through the API, the field and back', () => {
        inTimeZone(zone, offsets, () => {
          const dates = adapter();
          const text = dates.format(fromIsoDate('1980-04-03')!, 'dd/mm/yyyy');

          expect(text).toBe('03/04/1980');
          expect(toIsoDate(dates.parse(text, null)!)).toBe('1980-04-03');
          expect(toIsoDate(dates.deserialize('1980-04-03')!)).toBe('1980-04-03');
        });
      });

      it(`keeps ${clockChange}, a day its clocks change`, () => {
        inTimeZone(zone, offsets, () => {
          const dates = adapter();
          const [year, month, day] = clockChange.split('-');
          const text = `${day}/${month}/${year}`;

          expect(toIsoDate(fromIsoDate(clockChange)!)).toBe(clockChange);
          expect(dates.format(fromIsoDate(clockChange)!, 'dd/mm/yyyy')).toBe(text);
          expect(toIsoDate(dates.parse(text, null)!)).toBe(clockChange);
          expect(toIsoDate(dates.deserialize(clockChange)!)).toBe(clockChange);
        });
      });
    });
  }

  describe('typed text', () => {
    it.each(['31/02/1980', '29/02/1981', '00/04/1980', '03/13/1980', '03/04/0080'])(
      'rejects %s, a day that does not exist',
      (text) => {
        const dates = adapter();
        const date = dates.parse(text, null);

        expect(date).not.toBeNull();
        expect(dates.isValid(date!)).toBe(false);
      },
    );

    it.each(['3/4/1980', '03/04/80', '03/04', '1980-04-03', '03-04-1980', 'abc', '03/04/1980x'])(
      'rejects %s, which is not dd/mm/yyyy',
      (text) => {
        const dates = adapter();
        const date = dates.parse(text, null);

        expect(date).not.toBeNull();
        expect(dates.isValid(date!)).toBe(false);
      },
    );

    it('accepts 29/02 in a leap year and spaces around the text', () => {
      const dates = adapter();

      expect(toIsoDate(dates.parse('29/02/1980', null)!)).toBe('1980-02-29');
      expect(toIsoDate(dates.parse(' 03/04/1980 ', null)!)).toBe('1980-04-03');
    });

    it('reads an empty field as no date', () => {
      const dates = adapter();

      expect(dates.parse('', null)).toBeNull();
      expect(dates.parse('   ', null)).toBeNull();
    });
  });

  it('names the calendar controls in Spanish', () => {
    TestBed.configureTestingModule({ imports: [translocoTesting()], providers: provideDates() });
    const intl = TestBed.inject(MatDatepickerIntl);

    expect(intl.openCalendarLabel).toBe('Abrir el calendario');
    expect(intl.nextMonthLabel).toBe('Mes siguiente');
    expect(intl.formatYearRangeLabel('2016', '2039')).toBe('De 2016 a 2039');
  });

  // The app sets nothing about dates. MatDatepickerModule brings its own English texts, which hide
  // those of the app and of the route, and a dialog does not see the providers of the route (#231).
  describe.each([
    { where: 'a page', component: DatePage },
    { where: 'a dialog', component: DialogOpener },
  ])('in $where', ({ component }) => {
    afterEach(() => TestBed.inject(MatDialog).closeAll());

    it('shows dd/mm/yyyy and a screen reader hears the calendar buttons in Spanish', async () => {
      TestBed.configureTestingModule({
        imports: [translocoTesting()],
        providers: [provideRouter([{ path: 'dates', component }])],
      });
      const harness = await RouterTestingHarness.create('/dates');
      await harness.fixture.whenStable();

      expect(element<HTMLInputElement>('input').value).toBe('03/04/1980');
      const toggle = element<HTMLButtonElement>('mat-datepicker-toggle button');
      expect(toggle.getAttribute('aria-label')).toBe('Abrir el calendario');

      toggle.click();
      await harness.fixture.whenStable();

      const label = (selector: string) => element(selector).getAttribute('aria-label');
      expect(label('.mat-calendar-previous-button')).toBe('Mes anterior');
      expect(label('.mat-calendar-next-button')).toBe('Mes siguiente');
    });
  });

  describe('fromIsoDate', () => {
    it.each(['1980-02-30', '1980-4-3', '03/04/1980', '', '0080-04-03'])('rejects %s', (text) => {
      expect(fromIsoDate(text)).toBeNull();
    });
  });
});
