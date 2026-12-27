import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { getAppointmentSpecialCase } from '../../api/fn/appointments-controller/get-appointment-special-case';
import { SpecialCaseMark as Mark } from '../../api/models/special-case-mark';
import { DetailGrid } from '../../shared/layout/detail-grid';
import { DetailItem } from '../../shared/layout/detail-item';
import { LoadState, failedState } from '../../shared/state/load-state';
import { TabState } from '../../shared/state/tab-state';
import { dateIn } from '../../shared/time-grid/zoned-day';
import { periodText } from './agenda-days';
import { timeAt } from './clinic-times';

/**
 * Why an appointment is a special case, who marked it and when (M06-T05). The list of the agenda only
 * says that it is one: this reads the rest, which the audit log records, when it is opened.
 */
@Component({
  selector: 'app-special-case-mark',
  imports: [DetailGrid, DetailItem, TabState, TranslocoPipe],
  template: `
    <section [attr.aria-labelledby]="'special-case-mark-title'">
      <h3 id="special-case-mark-title" class="special-case-mark__title">
        {{ 'agenda.specialCase' | transloco }}
      </h3>
      <p>{{ 'agenda.specialCaseHelp' | transloco }}</p>
      <app-tab-state [state]="state()" [notFoundKey]="'agenda.mark.gone'" (retry)="load()">
        @if (mark(); as mark) {
          <app-detail-grid>
            <div
              app-detail-item
              class="special-case-mark__reason"
              [labelKey]="'agenda.special.reason'"
            >
              {{ mark.reason }}
            </div>
            <div app-detail-item [labelKey]="'agenda.mark.by'">
              {{ mark.markedByName ?? ('agenda.mark.unknown' | transloco) }}
            </div>
            <div app-detail-item [labelKey]="'agenda.mark.at'">
              {{ 'agenda.mark.when' | transloco: when(mark) }}
            </div>
          </app-detail-grid>
        }
      </app-tab-state>
    </section>
  `,
  styles: `
    .special-case-mark__title {
      margin-block: var(--ds-space-4) var(--ds-space-2);
      font: var(--ds-font-section-title);
    }

    // Its line breaks are part of what was written.
    .special-case-mark__reason {
      white-space: pre-line;
      overflow-wrap: anywhere;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SpecialCaseMark implements OnInit {
  private readonly api = inject(Api);

  readonly appointmentId = input.required<string>();
  readonly timeZone = input.required<string>();

  protected readonly state = signal<LoadState>('loading');
  protected readonly mark = signal<Mark | null>(null);

  ngOnInit(): void {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.state.set('loading');
    try {
      this.mark.set(await this.api.invoke(getAppointmentSpecialCase, { id: this.appointmentId() }));
      this.state.set('ready');
    } catch (error) {
      this.state.set(failedState(error));
    }
  }

  /** On the clinic's clock. */
  protected when({ markedAt }: Mark): { date: string; time: string } {
    const instant = Date.parse(markedAt ?? '');
    const timeZone = this.timeZone();
    return { date: periodText([dateIn(instant, timeZone)]), time: timeAt(instant, timeZone) };
  }
}
