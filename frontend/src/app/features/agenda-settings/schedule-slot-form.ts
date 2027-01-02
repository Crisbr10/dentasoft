import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  Injector,
  afterNextRender,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDatepickerModule } from '@angular/material/datepicker';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';
import { map, merge } from 'rxjs';

import { Api } from '../../api/api';
import { changePractitionerSchedule } from '../../api/fn/practitioner-schedules-controller/change-practitioner-schedule';
import { createPractitionerSchedule } from '../../api/fn/practitioner-schedules-controller/create-practitioner-schedule';
import { ScheduleSlot } from '../../api/models/schedule-slot';
import { Slot } from '../../api/models/slot';
import { ActiveClinic } from '../../core/clinic/active-clinic';
import { ControlError } from '../../shared/forms/control-error';
import { fromIsoDate, provideDates, toIsoDate } from '../../shared/forms/dates';
import { FormActions } from '../../shared/forms/form-actions';
import { focusFirstInvalid } from '../../shared/forms/form-focus';
import { invalidWith } from '../../shared/forms/invalid-with';
import { loadForm } from '../../shared/forms/load-form';
import { SaveFailure, toSaveFailure } from '../../shared/forms/save-failure';
import { Alert } from '../../shared/layout/alert';
import { FormGrid } from '../../shared/layout/form-grid';
import { FormSection } from '../../shared/layout/form-section';
import { FormSpan } from '../../shared/layout/form-span';
import { DAYS, DayOfWeek, HOURS_FRAGMENT, wallClock } from '../clinic/clinic-rules';
import { openingOn, scheduleTimes } from './schedule-rules';

/** What the form saved, so the list can show it. */
export interface SavedSlot {
  readonly slot: ScheduleSlot;
  readonly created: boolean;
}

/** The fields' values. The days are `Date` objects at local midnight (shared/forms/dates.ts). */
interface SlotValues {
  readonly dayOfWeek: DayOfWeek | null;
  readonly startTime: string;
  readonly endTime: string;
  readonly validFrom: Date | null;
  readonly validTo: Date | null;
}

/**
 * Adds a slot to a practitioner's weekly schedule or, with `slot`, changes one's times and
 * validity with the version the user saw; its day never changes (M06-T03, ADR 0040). The times are
 * the clinic's wall clock. The backend checks again that it lies inside the opening hours and
 * overlaps no other one, and explains it in its ProblemDetail.
 */
@Component({
  selector: 'app-schedule-slot-form',
  imports: [
    Alert,
    ControlError,
    FormActions,
    FormGrid,
    FormSection,
    FormSpan,
    MatButtonModule,
    MatDatepickerModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
    ReactiveFormsModule,
    RouterLink,
    TranslocoPipe,
  ],
  providers: [provideDates()],
  template: `
    @let editing = slot();
    @let title =
      (editing ? 'agendaSettings.schedule.form.editTitle' : 'agendaSettings.schedule.form.newTitle')
        | transloco;
    <app-form-section [level]="4" [title]="title">
      <form [attr.aria-label]="title" [formGroup]="form">
        <app-form-grid>
          <mat-form-field span="m">
            <mat-label>{{ 'agendaSettings.schedule.day' | transloco }}</mat-label>
            <mat-select formControlName="dayOfWeek" required>
              @for (day of days; track day) {
                <mat-option [value]="day">{{ 'clinic.hours.days.' + day | transloco }}</mat-option>
              }
            </mat-select>
            <mat-hint>
              @if (opening(); as opening) {
                @if (opening.length > 0) {
                  {{ 'agendaSettings.schedule.form.opening' | transloco: { hours: hoursText() } }}
                } @else {
                  {{ 'agendaSettings.schedule.form.closed' | transloco }}
                }
              }
            </mat-hint>
            <mat-error><app-control-error [control]="form.controls.dayOfWeek" /></mat-error>
          </mat-form-field>
          <mat-form-field span="s">
            <mat-label>{{ 'agendaSettings.schedule.form.start' | transloco }}</mat-label>
            <input
              matInput
              type="time"
              formControlName="startTime"
              required
              [errorStateMatcher]="timesMatcher"
              [aria-describedby]="timesInvalid() ? 'schedule-form-error' : ''"
            />
            <mat-error><app-control-error [control]="form.controls.startTime" /></mat-error>
          </mat-form-field>
          <mat-form-field span="s">
            <mat-label>{{ 'agendaSettings.schedule.form.end' | transloco }}</mat-label>
            <input
              matInput
              type="time"
              formControlName="endTime"
              required
              [errorStateMatcher]="timesMatcher"
              [aria-describedby]="timesInvalid() ? 'schedule-form-error' : ''"
              [attr.data-form-error]="form.hasError('endsBeforeStart') ? '' : null"
            />
            <mat-error><app-control-error [control]="form.controls.endTime" /></mat-error>
          </mat-form-field>
          <mat-form-field span="m">
            <mat-label>{{ 'agendaSettings.schedule.form.validFrom' | transloco }}</mat-label>
            <input
              matInput
              formControlName="validFrom"
              autocomplete="off"
              inputmode="numeric"
              required
              [matDatepicker]="fromPicker"
            />
            <mat-datepicker-toggle matIconSuffix [for]="fromPicker" />
            <mat-datepicker #fromPicker />
            <mat-hint>{{ 'forms.dateHint' | transloco }}</mat-hint>
            <mat-error><app-control-error [control]="form.controls.validFrom" /></mat-error>
          </mat-form-field>
          <mat-form-field span="m">
            <mat-label>{{ 'agendaSettings.schedule.form.validTo' | transloco }}</mat-label>
            <input
              matInput
              formControlName="validTo"
              autocomplete="off"
              inputmode="numeric"
              [matDatepicker]="toPicker"
              [min]="form.controls.validFrom.value"
            />
            <mat-datepicker-toggle matIconSuffix [for]="toPicker" />
            <mat-datepicker #toPicker />
            <mat-hint>{{ 'agendaSettings.schedule.form.validToHint' | transloco }}</mat-hint>
            <mat-error><app-control-error [control]="form.controls.validTo" /></mat-error>
          </mat-form-field>
        </app-form-grid>
        @if (opening()?.length === 0) {
          <app-alert kind="info">
            @if (clinic.roles().includes('ADMIN_CLINICA')) {
              <p class="schedule-form__closed">
                {{ 'agendaSettings.schedule.form.closedOpen' | transloco }}
              </p>
              <a
                mat-stroked-button
                routerLink="/configuracion/clinica"
                [fragment]="hoursFragment"
                >{{ 'agendaSettings.schedule.form.openingHours' | transloco }}</a
              >
            } @else {
              {{ 'agendaSettings.schedule.form.closedAsk' | transloco }}
            }
          </app-alert>
        }
        <p id="schedule-form-error" class="schedule-form__error" role="alert">
          @if (timesInvalid()) {
            {{ 'agendaSettings.schedule.form.endsBeforeStart' | transloco }}
          }
        </p>

        <app-form-actions
          [form]="form"
          [saving]="saving()"
          [failure]="failure()"
          [saveKey]="editing ? 'forms.save' : 'agendaSettings.schedule.form.create'"
          (save)="save()"
          (discard)="discard()"
        />
        @if (editing) {
          <div class="schedule-form__cancel">
            <button mat-button type="button" (click)="cancelled.emit()">
              {{ 'agendaSettings.schedule.form.cancelEdit' | transloco }}
            </button>
          </div>
        }
      </form>
    </app-form-section>
  `,
  styles: `
    :host {
      display: block;
    }

    app-alert {
      display: block;
      margin-block-start: var(--ds-space-4);
    }

    .schedule-form__closed {
      margin-block: 0 var(--ds-space-2);
    }

    .schedule-form__error {
      margin-block: var(--ds-space-2) var(--ds-space-4);
      color: var(--mat-sys-error);
      font: var(--mat-sys-body-small);
    }

    .schedule-form__cancel {
      display: flex;
      justify-content: flex-end;
      margin-block-start: var(--ds-space-2);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ScheduleSlotForm {
  private readonly api = inject(Api);
  /** Whether the user may open the clinic that day; the backend decides, this is only the link. */
  protected readonly clinic = inject(ActiveClinic);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);

  readonly practitionerId = input.required<string>();
  /** The slot to change; none for a new one. */
  readonly slot = input<ScheduleSlot | null>(null);
  /** The clinic's opening hours, shown for the day chosen. */
  readonly openingHours = input<readonly Slot[]>([]);
  /** Today in the clinic, `yyyy-mm-dd`: when a new slot starts to be valid unless changed. */
  readonly today = input.required<string>();
  readonly saved = output<SavedSlot>();
  /** The save failed: the slots may no longer be those on screen. */
  readonly refused = output<unknown>();
  /** The user left the change without saving. */
  readonly cancelled = output<void>();

  protected readonly days = DAYS;
  protected readonly hoursFragment = HOURS_FRAGMENT;
  protected readonly timesMatcher = invalidWith('endsBeforeStart');

  protected readonly form = new FormGroup(
    {
      dayOfWeek: new FormControl<DayOfWeek | null>(null, { validators: Validators.required }),
      startTime: new FormControl('', { nonNullable: true, validators: Validators.required }),
      endTime: new FormControl('', { nonNullable: true, validators: Validators.required }),
      validFrom: new FormControl<Date | null>(null, { validators: Validators.required }),
      validTo: new FormControl<Date | null>(null),
    },
    { validators: scheduleTimes },
  );
  protected readonly saving = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);

  /** What «Descartar» puts back. */
  private initial: SlotValues | null = null;

  private readonly day = toSignal(this.form.controls.dayOfWeek.valueChanges, {
    initialValue: null,
  });
  protected readonly opening = computed(() => {
    const day = this.day();
    return day === null ? null : openingOn(this.openingHours(), day);
  });
  protected readonly hoursText = computed(() =>
    (this.opening() ?? []).map(({ opening, closing }) => `${opening}–${closing}`).join(', '),
  );

  /** The slot ends before it starts, once both times were filled in and left. */
  protected readonly timesInvalid = toSignal(
    merge(
      this.form.controls.startTime.events,
      this.form.controls.endTime.events,
      this.form.events,
    ).pipe(map(() => this.form.hasError('endsBeforeStart') && this.form.controls.endTime.touched)),
    { initialValue: false },
  );

  constructor() {
    // Another practitioner, or another slot to change: the form shows its data.
    effect(() => {
      const slot = this.slot();
      this.practitionerId();
      untracked(() => {
        this.fill(slot ? valuesOf(slot) : this.empty());
        this.failure.set(null);
        if (slot) {
          this.focus('startTime');
        }
      });
    });
  }

  /** Whether it has changes that are not saved. */
  changed(): boolean {
    return this.form.dirty;
  }

  protected async save(): Promise<void> {
    const editing = this.slot();
    const values = this.form.getRawValue();
    const times = {
      startTime: wallClock(values.startTime),
      endTime: wallClock(values.endTime),
      validFrom: toIsoDate(values.validFrom!),
      ...(values.validTo ? { validTo: toIsoDate(values.validTo) } : {}),
    };
    this.saving.set(true);
    this.failure.set(null);
    try {
      const slot = editing
        ? await this.api.invoke(changePractitionerSchedule, {
            id: editing.id ?? '',
            body: { ...times, version: editing.version ?? 0 },
          })
        : await this.api.invoke(createPractitionerSchedule, {
            body: {
              ...times,
              practitionerRoleId: this.practitionerId(),
              dayOfWeek: values.dayOfWeek!,
            },
          });
      if (!editing) {
        // The other days of the week usually share its hours: only the day is asked again.
        this.fill({ ...values, dayOfWeek: null });
        this.focus('dayOfWeek');
      } else {
        this.form.markAsPristine();
      }
      this.saved.emit({ slot, created: !editing });
    } catch (error) {
      this.failure.set(toSaveFailure(this.form, error));
      focusFirstInvalid(this.form, this.host.nativeElement);
      this.refused.emit(error);
    } finally {
      this.saving.set(false);
    }
  }

  protected discard(): void {
    this.fill(this.initial ?? this.empty());
    this.failure.set(null);
  }

  private empty(): SlotValues {
    return {
      dayOfWeek: null,
      startTime: '',
      endTime: '',
      validFrom: fromIsoDate(this.today()),
      validTo: null,
    };
  }

  private fill(values: SlotValues): void {
    this.initial = values;
    loadForm(this.form, values);
    if (this.slot()) {
      this.form.controls.dayOfWeek.disable();
    } else {
      this.form.controls.dayOfWeek.enable();
    }
  }

  private focus(field: 'dayOfWeek' | 'startTime'): void {
    afterNextRender(
      () =>
        this.host.nativeElement.querySelector<HTMLElement>(`[formcontrolname="${field}"]`)?.focus(),
      { injector: this.injector },
    );
  }
}

function valuesOf(slot: ScheduleSlot): SlotValues {
  return {
    dayOfWeek: slot.dayOfWeek ?? null,
    startTime: wallClock(slot.startTime),
    endTime: wallClock(slot.endTime),
    validFrom: fromIsoDate(slot.validFrom ?? ''),
    // The backend sends null for a slot without an end.
    validTo: fromIsoDate(slot.validTo ?? ''),
  };
}
