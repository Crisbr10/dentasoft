import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  computed,
  inject,
  signal,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDatepickerModule } from '@angular/material/datepicker';
import {
  MAT_DIALOG_DATA,
  MatDialog,
  MatDialogModule,
  MatDialogRef,
  MatDialogState,
} from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslocoPipe } from '@jsverse/transloco';
import { firstValueFrom, map, startWith } from 'rxjs';

import { AppointmentSummary } from '../../api/models/appointment-summary';
import { LocationDetails } from '../../api/models/location-details';
import { PractitionerDetails } from '../../api/models/practitioner-details';
import { ControlError } from '../../shared/forms/control-error';
import { fromIsoDate, provideDates, toIsoDate } from '../../shared/forms/dates';
import { FailureMessage } from '../../shared/forms/failure-message';
import { focusFirstInvalid } from '../../shared/forms/form-focus';
import { loadForm } from '../../shared/forms/load-form';
import { SaveFailure, toSaveFailure } from '../../shared/forms/save-failure';
import { Alert } from '../../shared/layout/alert';
import { FormGrid } from '../../shared/layout/form-grid';
import { FormSpan } from '../../shared/layout/form-span';
import { clockOf } from '../../shared/time-grid/time-axis';
import { dateIn, zonedDay } from '../../shared/time-grid/zoned-day';
import { wallClock } from '../clinic/clinic-rules';
import { AppointmentMover, MoveResult, placeOf, samePlace } from './appointment-mover';
import { AppointmentPlace } from './appointment-warnings';
import { instantAt, timeAt } from './clinic-times';

export interface AppointmentMoveData {
  readonly appointment: AppointmentSummary;
  /** What the form opens with: where it is, or where the user already tried to leave it. */
  readonly place: AppointmentPlace;
  readonly patient: string;
  readonly timeZone: string;
  readonly practitioners: readonly PractitionerDetails[];
  readonly rooms: readonly LocationDetails[];
}

/**
 * «Mover cita…» (M06-T05): does with a plain form the same as dragging (WCAG 2.2, 2.5.7), also to a
 * day or a practitioner that is not on screen. The appointment keeps its real duration.
 *
 * It closes once the appointment is moved, or when it has to be read again; if only the place is
 * refused, it stays open to choose another.
 */
@Component({
  selector: 'app-appointment-move',
  imports: [
    Alert,
    ControlError,
    FailureMessage,
    FormGrid,
    FormSpan,
    MatButtonModule,
    MatDatepickerModule,
    MatDialogModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
    ReactiveFormsModule,
    TranslocoPipe,
  ],
  providers: [provideDates()],
  template: `
    <h2 mat-dialog-title>{{ 'agenda.move.title' | transloco: { patient: data.patient } }}</h2>
    <form novalidate [formGroup]="form" (ngSubmit)="submit()">
      <mat-dialog-content>
        <app-form-grid class="appointment-move__fields">
          <mat-form-field span="m">
            <mat-label>{{ 'agenda.give.day' | transloco }}</mat-label>
            <input
              matInput
              cdkFocusInitial
              formControlName="day"
              autocomplete="off"
              inputmode="numeric"
              required
              [matDatepicker]="picker"
            />
            <mat-datepicker-toggle matIconSuffix [for]="picker" />
            <mat-datepicker #picker />
            <mat-hint>{{ 'forms.dateHint' | transloco }}</mat-hint>
            <mat-error><app-control-error [control]="form.controls.day" /></mat-error>
          </mat-form-field>
          <mat-form-field span="m" [subscriptSizing]="'dynamic'">
            <mat-label>{{ 'agenda.give.time' | transloco }}</mat-label>
            <input matInput type="time" formControlName="time" required />
            @if (endsAt(); as time) {
              <mat-hint>{{ endsAtText() | transloco: { time } }}</mat-hint>
            }
            <mat-error><app-control-error [control]="form.controls.time" /></mat-error>
          </mat-form-field>
          <mat-form-field span="m">
            <mat-label>{{ 'agenda.give.practitioner' | transloco }}</mat-label>
            <mat-select formControlName="practitionerRoleId" required>
              @for (option of data.practitioners; track option.id) {
                <mat-option [value]="option.id">{{ option.displayName }}</mat-option>
              }
            </mat-select>
            <mat-error
              ><app-control-error [control]="form.controls.practitionerRoleId"
            /></mat-error>
          </mat-form-field>
          <mat-form-field span="m">
            <mat-label>{{ 'agenda.give.room' | transloco }}</mat-label>
            <mat-select formControlName="locationId">
              <mat-option [value]="''">{{ 'agenda.noRoom' | transloco }}</mat-option>
              @for (option of data.rooms; track option.id) {
                <mat-option [value]="option.id">{{ option.name }}</mat-option>
              }
            </mat-select>
          </mat-form-field>
        </app-form-grid>
        <p class="appointment-move__error" role="alert">
          @if (skipped()) {
            {{ 'agenda.give.skippedHour' | transloco }}
          }
        </p>
        <app-failure-message [failure]="failure()" />
        <app-alert kind="error">
          @if (unchecked()) {
            {{ 'agenda.move.unchecked' | transloco }}
          }
        </app-alert>
      </mat-dialog-content>
      <mat-dialog-actions [align]="'end'">
        <button mat-stroked-button type="button" mat-dialog-close [disabled]="saving()">
          {{ 'dialogs.cancel' | transloco }}
        </button>
        <button mat-flat-button type="submit" [disabled]="saving()">
          {{ (saving() ? 'agenda.move.saving' : 'agenda.move.submit') | transloco }}
        </button>
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    // Room for the label of the first fields, which sits on their top border.
    .appointment-move__fields {
      padding-block-start: var(--ds-space-2);
    }

    .appointment-move__error {
      margin-block: var(--ds-space-2) 0;
      color: var(--mat-sys-error);
      font: var(--mat-sys-body-small);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AppointmentMove {
  protected readonly data = inject<AppointmentMoveData>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<AppointmentMove, MoveResult>>(MatDialogRef);
  private readonly mover = inject(AppointmentMover);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  protected readonly saving = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  protected readonly unchecked = signal(false);

  protected readonly form = new FormGroup({
    day: new FormControl<Date | null>(null, { validators: Validators.required }),
    time: new FormControl('', { nonNullable: true, validators: Validators.required }),
    practitionerRoleId: new FormControl<string | null>(null, { validators: Validators.required }),
    /** Empty for none. */
    locationId: new FormControl('', { nonNullable: true }),
  });
  private readonly values = toSignal(
    this.form.valueChanges.pipe(
      startWith(null),
      map(() => this.form.getRawValue()),
    ),
    { requireSync: true },
  );

  /** `yyyy-mm-dd` and `HH:mm`, once both are there. */
  private readonly clock = computed(() => {
    const { day, time } = this.values();
    const wall = wallClock(time);
    return day === null || wall === '' ? null : { date: toIsoDate(day), time: wall };
  });
  /** A time that was not touched keeps its instant: October shows the same hour twice. */
  private readonly start = computed(() => {
    const clock = this.clock();
    const { place, timeZone } = this.data;
    if (clock === null) {
      return null;
    }
    return dateIn(place.start, timeZone) === clock.date &&
      timeAt(place.start, timeZone) === clock.time
      ? place.start
      : instantAt(clock.date, clock.time, timeZone, 'start');
  });
  /** The clock jumps over that time on that day. */
  protected readonly skipped = computed(() => this.clock() !== null && this.start() === null);
  protected readonly endsAt = computed(() => {
    const start = this.start();
    return start === null ? null : timeAt(start + this.duration, this.data.timeZone);
  });
  /** Drawn right after its tag: a space before the text of a hint moves it out of line. */
  protected readonly endsAtText = computed(() =>
    this.firstPass() ? 'agenda.move.endsAtFirstPass' : 'agenda.give.endsAt',
  );
  /** The clock shows that time twice, and this is the first one. */
  protected readonly firstPass = computed(() => {
    const start = this.start();
    const { timeZone } = this.data;
    return start !== null && clockOf(zonedDay(dateIn(start, timeZone), timeZone), start).pass === 1;
  });

  private readonly duration = this.data.place.end - this.data.place.start;

  constructor() {
    const { place, timeZone } = this.data;
    loadForm(this.form, {
      day: fromIsoDate(dateIn(place.start, timeZone)),
      time: timeAt(place.start, timeZone),
      practitionerRoleId: place.practitionerRoleId,
      locationId: place.locationId ?? '',
    });
  }

  protected async submit(): Promise<void> {
    if (this.saving()) {
      return;
    }
    this.failure.set(null);
    this.unchecked.set(false);
    this.form.markAllAsTouched();
    const start = this.start();
    if (this.form.invalid || start === null) {
      this.failure.set({ kind: 'validation' });
      focusFirstInvalid(this.form, this.host.nativeElement);
      return;
    }
    const { practitionerRoleId, locationId } = this.form.getRawValue();
    const place: AppointmentPlace = {
      start,
      end: start + this.duration,
      practitionerRoleId: practitionerRoleId!,
      locationId: locationId || null,
    };
    if (samePlace(place, placeOf(this.data.appointment))) {
      this.ref.close({ kind: 'declined' });
      return;
    }
    await this.move(place);
  }

  private async move(place: AppointmentPlace): Promise<void> {
    const { appointment, timeZone } = this.data;
    this.saving.set(true);
    // Closing it halfway would leave the agenda without the answer.
    this.ref.disableClose = true;
    try {
      const open = () => this.ref.getState() === MatDialogState.OPEN;
      const result = await this.mover.move(appointment, place, timeZone, open);
      switch (result.kind) {
        case 'moved':
        case 'stale':
          this.ref.close(result);
          break;
        case 'refused':
          this.failure.set(toSaveFailure(this.form, result.error));
          break;
        case 'unchecked':
          this.unchecked.set(true);
          break;
        case 'declined':
          break;
      }
    } finally {
      this.ref.disableClose = false;
      this.saving.set(false);
    }
  }
}

/** Resolves to how the move ended, or to undefined if the user left the form. */
export function openMove(
  dialog: MatDialog,
  data: AppointmentMoveData,
): Promise<MoveResult | undefined> {
  const ref = dialog.open<AppointmentMove, AppointmentMoveData, MoveResult>(AppointmentMove, {
    data,
  });
  return firstValueFrom(ref.afterClosed());
}
