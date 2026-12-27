import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialog, MatDialogModule } from '@angular/material/dialog';
import { RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';
import { firstValueFrom } from 'rxjs';

import { DetailGrid } from '../../shared/layout/detail-grid';
import { DetailItem } from '../../shared/layout/detail-item';
import { AppointmentStatus } from './agenda-grid';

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
}

/**
 * An appointment as the agenda already has it: it reads nothing else, so opening it is not another
 * access to the patient's data. The way to their record is here, and «Mover cita…», which does the same
 * as dragging it (WCAG 2.2, 2.5.7).
 */
@Component({
  selector: 'app-appointment-dialog',
  imports: [DetailGrid, DetailItem, MatButtonModule, MatDialogModule, RouterLink, TranslocoPipe],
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
        @if (data.specialCase) {
          <div app-detail-item [labelKey]="'agenda.specialCase'">
            {{ 'agenda.specialCaseHelp' | transloco }}
          </div>
        }
        @if (data.deactivated) {
          <div app-detail-item [labelKey]="'agenda.fields.patientStatus'">
            {{ 'patients.status.DEACTIVATED' | transloco }}
          </div>
        }
      </app-detail-grid>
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
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AppointmentDialog {
  protected readonly data = inject<AppointmentDialogData>(MAT_DIALOG_DATA);
}

/** Resolves to what the user wants to do with it next, if anything. */
export function openAppointment(
  dialog: MatDialog,
  data: AppointmentDialogData,
): Promise<'move' | undefined> {
  const ref = dialog.open<AppointmentDialog, AppointmentDialogData, 'move'>(AppointmentDialog, {
    data,
  });
  return firstValueFrom(ref.afterClosed());
}
