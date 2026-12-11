import { Injectable, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatDatepickerIntl } from '@angular/material/datepicker';
import { TranslocoService } from '@jsverse/transloco';

/** The texts of a Material datepicker, from Transloco (`forms.datepicker`) instead of English. */
@Injectable()
export class DatepickerIntl extends MatDatepickerIntl {
  private readonly transloco = inject(TranslocoService);

  constructor() {
    super();
    this.transloco
      .selectTranslation()
      .pipe(takeUntilDestroyed())
      .subscribe(() => {
        this.calendarLabel = this.text('calendar');
        this.openCalendarLabel = this.text('openCalendar');
        this.closeCalendarLabel = this.text('closeCalendar');
        this.prevMonthLabel = this.text('previousMonth');
        this.nextMonthLabel = this.text('nextMonth');
        this.prevYearLabel = this.text('previousYear');
        this.nextYearLabel = this.text('nextYear');
        this.prevMultiYearLabel = this.text('previousYears');
        this.nextMultiYearLabel = this.text('nextYears');
        this.switchToMonthViewLabel = this.text('monthView');
        this.switchToMultiYearViewLabel = this.text('multiYearView');
        this.changes.next();
      });
  }

  override formatYearRange(start: string, end: string): string {
    return this.transloco.translate('forms.datepicker.yearRange', { start, end });
  }

  override formatYearRangeLabel(start: string, end: string): string {
    return this.transloco.translate('forms.datepicker.yearRangeLabel', { start, end });
  }

  private text(key: string): string {
    return this.transloco.translate(`forms.datepicker.${key}`);
  }
}
