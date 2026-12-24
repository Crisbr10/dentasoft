import { ChangeDetectionStrategy, Component, computed, inject, input, output } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { BlockedAppointment } from '../../api/models/blocked-appointment';
import { Alert } from '../../shared/layout/alert';
import { dateIn } from '../../shared/time-grid/zoned-day';
import { periodText } from '../agenda/agenda-days';
import { timeAt } from '../agenda/clinic-times';
import { AgendaNames } from './agenda-names';

/**
 * The appointments a block overlaps, by day, with a link to that day in the agenda. The block
 * cancels none of them: reception decides. They come without the patient's name (M06-T07).
 */
@Component({
  selector: 'app-affected-appointments',
  imports: [Alert, MatButtonModule, RouterLink, TranslocoPipe],
  template: `
    <app-alert kind="warning">
      @if (appointments().length === 1) {
        {{ 'agendaSettings.blocks.affected.one' | transloco }}
      } @else if (appointments().length > 1) {
        {{ 'agendaSettings.blocks.affected.many' | transloco: { count: appointments().length } }}
      }
    </app-alert>
    @if (days().length > 0) {
      <ul class="affected" [attr.aria-label]="'agendaSettings.blocks.affected.list' | transloco">
        @for (day of days(); track day.date) {
          <li>
            <a routerLink="/agenda" [queryParams]="{ dia: day.date }">{{
              'agendaSettings.blocks.affected.openDay' | transloco: { day: day.text }
            }}</a>
            <ul>
              @for (appointment of day.appointments; track appointment.id) {
                <li>
                  {{ 'agendaSettings.blocks.affected.appointment' | transloco: appointment }}
                </li>
              }
            </ul>
          </li>
        }
      </ul>
      <button mat-stroked-button type="button" (click)="dismissed.emit()">
        {{ 'agendaSettings.blocks.affected.dismiss' | transloco }}
      </button>
    }
  `,
  styles: `
    :host {
      display: block;
      margin-block-end: var(--ds-space-4);
    }

    .affected {
      margin-block: 0 var(--ds-space-4);
    }

    a {
      color: var(--mat-sys-primary);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AffectedAppointments {
  private readonly names = inject(AgendaNames);

  readonly appointments = input.required<readonly BlockedAppointment[]>();
  readonly timeZone = input.required<string>();
  readonly dismissed = output<void>();

  protected readonly days = computed(() => {
    const timeZone = this.timeZone();
    const days = new Map<string, BlockedAppointment[]>();
    for (const appointment of this.appointments()) {
      const date = dateIn(Date.parse(appointment.startsAt ?? ''), timeZone);
      days.set(date, [...(days.get(date) ?? []), appointment]);
    }
    return [...days]
      .sort(([a], [b]) => a.localeCompare(b))
      .map(([date, appointments]) => ({
        date,
        text: periodText([date]),
        appointments: appointments.map(({ id, startsAt, endsAt, ...where }) => ({
          id,
          start: timeAt(Date.parse(startsAt ?? ''), timeZone),
          end: timeAt(Date.parse(endsAt ?? ''), timeZone),
          practitioner: this.names.practitioner(where.practitionerRoleId),
          room: this.names.room(where.locationId),
        })),
      }));
  });
}
