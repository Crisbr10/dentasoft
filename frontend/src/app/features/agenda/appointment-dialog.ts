import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialog, MatDialogModule } from '@angular/material/dialog';
import { RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';
import { firstValueFrom } from 'rxjs';

import { DetailGrid } from '../../shared/layout/detail-grid';
import { DetailItem } from '../../shared/layout/detail-item';
import { AppointmentStatus } from './agenda-grid';
import { SpecialCaseMark } from './special-case-mark';

/** A time on the clinic's clock; `pass` tells the two apart when October repeats the hour. */
export interface DialogTime {
  readonly text: string;
  readonly pass: 1 | 2 | null;
}

/** An appointment of the agenda, with its names resolved and its texts ready. */
export interface AppointmentDialogData {
  readonly patient: string;
  /** The patient's record, for who may open it. */
  readonly recordId: string | null;
  /** An administrator sees the name of a deactivated patient, and that they are. */
  readonly deactivated: boolean;
  readonly date: string;
  readonly start: DialogTime;
  readonly end: DialogTime;
  readonly practitioner: string;
  readonly room: string;
  readonly status: AppointmentStatus;
  readonly visitType: string;
  readonly specialCase: boolean;
  /** Its status still lets it change its time, practitioner or room. */
  readonly movable: boolean;
  readonly id: string;
  readonly timeZone: string;
  /** What its status may change to now. */
  readonly next: readonly AppointmentStatus[];
}

/** What the user wants to do with an appointment: move it, or give it that status. */
export type AppointmentChoice = 'move' | AppointmentStatus;

/**
 * An appointment as the agenda already has it: opening it is not another access to the patient's data.
 * Only a special case reads something else, its mark. The way to their record is here, the statuses it
 * may change to, and «Mover cita…», which does the same as dragging it (WCAG 2.2, 2.5.7).
 */
@Component({
  selector: 'app-appointment-dialog',
  imports: [
    DetailGrid,
    DetailItem,
    MatButtonModule,
    MatDialogModule,
    RouterLink,
    SpecialCaseMark,
    TranslocoPipe,
  ],
  template: `
    <h2 mat-dialog-title>{{ data.patient }}</h2>
    <mat-dialog-content>
      <app-detail-grid>
        <div app-detail-item [labelKey]="'agenda.fields.date'">{{ data.date }}</div>
        <div app-detail-item [labelKey]="'agenda.fields.time'">
          @for (time of [data.start, data.end]; track $index) {
            @if ($index === 1) {
              –
            }
            @switch (time.pass) {
              @case (1) {
                {{ 'timeGrid.firstPass' | transloco: { time: time.text } }}
              }
              @case (2) {
                {{ 'timeGrid.secondPass' | transloco: { time: time.text } }}
              }
              @default {
                {{ time.text }}
              }
            }
          }
        </div>
        <div app-detail-item [labelKey]="'agenda.fields.practitioner'">
          {{ data.practitioner }}
        </div>
        <div app-detail-item [labelKey]="'agenda.fields.room'">{{ data.room }}</div>
        <div app-detail-item [labelKey]="'agenda.fields.status'">
          {{ 'agenda.statuses.' + data.status | transloco }}
        </div>
        <div app-detail-item [labelKey]="'agenda.fields.visitType'">
          {{ 'agenda.visitTypes.' + data.visitType | transloco }}
        </div>
        @if (data.deactivated) {
          <div app-detail-item [labelKey]="'agenda.fields.patientStatus'">
            {{ 'patients.status.DEACTIVATED' | transloco }}
          </div>
        }
      </app-detail-grid>
      @if (data.specialCase) {
        <app-special-case-mark [appointmentId]="data.id" [timeZone]="data.timeZone" />
      }
      @if (data.next.length > 0) {
        <section role="group" [attr.aria-labelledby]="'appointment-status-title'">
          <h3 id="appointment-status-title" class="appointment__title">
            {{ 'agenda.status.title' | transloco }}
          </h3>
          <div class="appointment__statuses">
            @for (status of data.next; track status) {
              <button mat-stroked-button type="button" [mat-dialog-close]="status">
                {{ 'agenda.status.actions.' + status | transloco }}
              </button>
            }
          </div>
        </section>
      }
    </mat-dialog-content>
    <mat-dialog-actions [align]="'end'">
      <button mat-stroked-button type="button" mat-dialog-close cdkFocusInitial>
        {{ 'agenda.close' | transloco }}
      </button>
      @if (data.movable) {
        <button mat-stroked-button type="button" [mat-dialog-close]="'move'">
          {{ 'agenda.move.action' | transloco }}
        </button>
      }
      @if (data.recordId; as id) {
        <a mat-flat-button mat-dialog-close [routerLink]="['/pacientes', id]">
          {{ 'agenda.openRecord' | transloco }}
        </a>
      }
    </mat-dialog-actions>
  `,
  styles: `
    .appointment__title {
      margin-block: var(--ds-space-4) var(--ds-space-2);
      font: var(--ds-font-section-title);
    }

    .appointment__statuses {
      display: flex;
      flex-wrap: wrap;
      gap: var(--ds-space-2);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AppointmentDialog {
  protected readonly data = inject<AppointmentDialogData>(MAT_DIALOG_DATA);
}

/** Resolves to what the user wants to do with it next, if anything. */
export function openAppointment(
  dialog: MatDialog,
  data: AppointmentDialogData,
): Promise<AppointmentChoice | undefined> {
  const ref = dialog.open<AppointmentDialog, AppointmentDialogData, AppointmentChoice>(
    AppointmentDialog,
    // As wide as a dialog gets: the grid of its data does not ask for room by itself.
    { data, width: '35rem' },
  );
  return firstValueFrom(ref.afterClosed());
}
