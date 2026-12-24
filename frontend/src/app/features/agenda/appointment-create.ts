import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  OnInit,
  computed,
  inject,
  signal,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import {
  AbstractControl,
  FormControl,
  FormGroup,
  ReactiveFormsModule,
  ValidationErrors,
  Validators,
} from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDatepickerModule } from '@angular/material/datepicker';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { Router, RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';
import { map, startWith } from 'rxjs';

import { Api } from '../../api/api';
import { listAgendaBlocks } from '../../api/fn/agenda-blocks-controller/list-agenda-blocks';
import { createAppointment } from '../../api/fn/appointments-controller/create-appointment';
import { clinic } from '../../api/fn/clinic-configuration-controller/clinic';
import { settings } from '../../api/fn/clinic-configuration-controller/settings';
import { list2 } from '../../api/fn/locations-controller/list-2';
import { week } from '../../api/fn/opening-hours-controller/week';
import { list1 } from '../../api/fn/practitioner-roles-controller/list-1';
import { listPractitionerSchedules } from '../../api/fn/practitioner-schedules-controller/list-practitioner-schedules';
import { AppointmentRequest } from '../../api/models/appointment-request';
import { AvailableSlot } from '../../api/models/available-slot';
import { LocationDetails } from '../../api/models/location-details';
import { PractitionerDetails } from '../../api/models/practitioner-details';
import { UserPreferences } from '../../core/preferences/user-preferences';
import { ControlError } from '../../shared/forms/control-error';
import { fromIsoDate, toIsoDate } from '../../shared/forms/dates';
import { FailureMessage } from '../../shared/forms/failure-message';
import { focusFirstInvalid } from '../../shared/forms/form-focus';
import { loadForm } from '../../shared/forms/load-form';
import { SaveFailure, problemType, toSaveFailure } from '../../shared/forms/save-failure';
import { ActionBar } from '../../shared/layout/action-bar';
import { Alert } from '../../shared/layout/alert';
import { FormGrid } from '../../shared/layout/form-grid';
import { FormSection } from '../../shared/layout/form-section';
import { FormSpan } from '../../shared/layout/form-span';
import { Page } from '../../shared/layout/page';
import { PageHeader } from '../../shared/layout/page-header';
import { allPages } from '../../shared/lists/all-pages';
import { LoadState, failedState } from '../../shared/state/load-state';
import { TabState } from '../../shared/state/tab-state';
import { MINUTE, dateIn } from '../../shared/time-grid/zoned-day';
import { DEFAULT_TIME_ZONE, wallClock } from '../clinic/clinic-rules';
import { AgendaState } from './agenda-state';
import { AppointmentWarning, warningsOf } from './appointment-warnings';
import { instantAt, timeAt } from './clinic-times';
import { askSpecialCase, confirmWarnings } from './give-dialogs';
import { PatientChoice, PatientField, chosenPatient } from './patient-field';
import { RequestKeys } from './request-keys';
import { SlotFinder } from './slot-finder';

type VisitType = AppointmentRequest['visitType'];

const VISIT_TYPES: readonly VisitType[] = [
  'FIRST_VISIT',
  'CHECK_UP',
  'TREATMENT',
  'EMERGENCY',
  'OTHER',
];

/** The limits of `AppointmentRequest` and `SlotSearch`. */
const MINUTES_MIN = 5;
const MINUTES_MAX = 720;
const REASON_MAX = 500;
const NOTES_MAX = 2000;
/** Only if the clinic's settings do not say it, which the backend requires. */
const DEFAULT_MINUTES = 30;

const PRACTITIONER_BUSY = 'urn:dentasoft:problem:appointment-practitioner-busy';

interface Setup {
  readonly timeZone: string;
  /** The day the form opens on. */
  readonly startsOn: string;
  readonly practitioners: readonly PractitionerDetails[];
  readonly rooms: readonly LocationDetails[];
}

function wholeMinutes({ value }: AbstractControl<number | null>): ValidationErrors | null {
  return value === null || Number.isInteger(value) ? null : { wholeMinutes: true };
}

/**
 * «Nueva cita» (M06-T05): gives an appointment at a time written by hand or at one of the free slots
 * the search finds. It opens on the day, the practitioner and the room the agenda shows, which never
 * go in the address.
 *
 * - The backend does not look at schedules or blocks (ADR 0040): before sending, the form reads them
 *   and asks if the appointment falls outside the hours or on a block. If it cannot read them, it
 *   sends nothing.
 * - Every request carries an `Idempotency-Key` (ADR 0042), so trying again after an answer that was
 *   lost gives no second appointment. See `RequestKeys`.
 * - If the practitioner is busy, it offers to give it as a special case, with a reason. A busy room
 *   has no way round: it only says so.
 */
@Component({
  selector: 'app-appointment-create',
  imports: [
    ActionBar,
    Alert,
    ControlError,
    FailureMessage,
    FormGrid,
    FormSection,
    FormSpan,
    MatButtonModule,
    MatDatepickerModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
    Page,
    PageHeader,
    PatientField,
    ReactiveFormsModule,
    RouterLink,
    SlotFinder,
    TabState,
    TranslocoPipe,
  ],
  templateUrl: './appointment-create.html',
  styles: `
    .appointment-form__error {
      margin-block: var(--ds-space-2) var(--ds-space-4);
      color: var(--mat-sys-error);
      font: var(--mat-sys-body-small);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AppointmentCreate implements OnInit {
  private readonly api = inject(Api);
  private readonly preferences = inject(UserPreferences);
  private readonly agenda = inject(AgendaState);
  private readonly dialog = inject(MatDialog);
  private readonly router = inject(Router);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  protected readonly visitTypes = VISIT_TYPES;
  protected readonly minutesMin = MINUTES_MIN;
  protected readonly minutesMax = MINUTES_MAX;

  protected readonly setup = signal<Setup | null>(null);
  protected readonly state = signal<LoadState>('loading');
  protected readonly saving = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  /** The answer was lost, or the schedules could not be read: each one says what to do. */
  protected readonly trouble = signal<'unsure' | 'unchecked' | null>(null);

  protected readonly form = new FormGroup({
    patient: new FormControl<PatientChoice>(null, {
      validators: [Validators.required, chosenPatient],
    }),
    visitType: new FormControl<VisitType | null>(null, { validators: Validators.required }),
    practitionerRoleId: new FormControl<string | null>(null, { validators: Validators.required }),
    /** Empty for an appointment without a room, which is chosen later. */
    locationId: new FormControl('', { nonNullable: true }),
    day: new FormControl<Date | null>(null, { validators: Validators.required }),
    time: new FormControl('', { nonNullable: true, validators: Validators.required }),
    durationMinutes: new FormControl<number | null>(null, {
      validators: [
        Validators.required,
        Validators.min(MINUTES_MIN),
        Validators.max(MINUTES_MAX),
        wholeMinutes,
      ],
    }),
    reason: new FormControl('', {
      nonNullable: true,
      validators: Validators.maxLength(REASON_MAX),
    }),
    notes: new FormControl('', { nonNullable: true, validators: Validators.maxLength(NOTES_MAX) }),
  });
  protected readonly values = toSignal(
    this.form.valueChanges.pipe(
      startWith(null),
      map(() => this.form.getRawValue()),
    ),
    { requireSync: true },
  );

  /** The slot chosen last: it tells apart the two passes of an hour the clock repeats. */
  private readonly slot = signal<AvailableSlot | null>(null);

  protected readonly duration = computed(() => {
    const minutes = this.values().durationMinutes;
    return minutes !== null &&
      Number.isInteger(minutes) &&
      minutes >= MINUTES_MIN &&
      minutes <= MINUTES_MAX
      ? minutes
      : null;
  });
  /** `yyyy-mm-dd` and `HH:mm`, once both are there. */
  private readonly clock = computed(() => {
    const { day, time } = this.values();
    const wall = wallClock(time);
    return day === null || wall === '' ? null : { date: toIsoDate(day), time: wall };
  });
  protected readonly startInstant = computed(() => {
    const clock = this.clock();
    const timeZone = this.setup()?.timeZone;
    if (!clock || timeZone === undefined) {
      return null;
    }
    const slot = Date.parse(this.slot()?.startsAt ?? '');
    return !Number.isNaN(slot) &&
      dateIn(slot, timeZone) === clock.date &&
      timeAt(slot, timeZone) === clock.time
      ? slot
      : instantAt(clock.date, clock.time, timeZone, 'start');
  });
  /** The clock jumps over that time on that day. */
  protected readonly skipped = computed(
    () => this.clock() !== null && this.setup() !== null && this.startInstant() === null,
  );
  protected readonly endsAt = computed(() => {
    const start = this.startInstant();
    const duration = this.duration();
    return start === null || duration === null
      ? null
      : timeAt(start + duration * MINUTE, this.setup()!.timeZone);
  });

  private readonly keys = new RequestKeys();
  /** The appointment and the warnings the user accepted, so trying again does not ask again. */
  private accepted: string | null = null;
  /** The reason given for an appointment: trying again sends the same request, not another one. */
  private special: { readonly appointment: string; readonly reason: string } | null = null;

  ngOnInit(): void {
    void this.start();
  }

  protected async start(): Promise<void> {
    this.state.set('loading');
    try {
      const [configuration, preferred, practitioners, rooms] = await Promise.all([
        this.api.invoke(clinic),
        this.api.invoke(settings),
        allPages((pageable) => this.api.invoke(list1, { status: 'ACTIVE', pageable })),
        allPages((pageable) => this.api.invoke(list2, { status: 'ACTIVE', pageable })),
        this.preferences.ensureLoaded(),
      ]);
      const timeZone = configuration.timezone ?? DEFAULT_TIME_ZONE;
      const today = dateIn(Date.now(), timeZone);
      const last = this.agenda.restore();
      const usual = this.preferences.current()?.effective;
      const practitionerId = last ? last.practitionerId : usual?.defaultPractitionerId;
      const roomId = last ? last.roomId : usual?.defaultLocationId;
      const startsOn = last && last.date > today ? last.date : today;
      this.setup.set({ timeZone, startsOn, practitioners, rooms });
      loadForm(this.form, {
        patient: null,
        visitType: null,
        practitionerRoleId: practitioners.find(({ id }) => id === practitionerId)?.id ?? null,
        locationId: rooms.find(({ id }) => id === roomId)?.id ?? '',
        day: fromIsoDate(startsOn),
        time: '',
        durationMinutes: preferred.defaultAppointmentMinutes ?? DEFAULT_MINUTES,
        reason: '',
        notes: '',
      });
      this.state.set('ready');
    } catch (error) {
      this.state.set(failedState(error));
    }
  }

  protected pick(slot: AvailableSlot): void {
    const { timeZone } = this.setup()!;
    const start = Date.parse(slot.startsAt ?? '');
    this.slot.set(slot);
    this.form.patchValue({
      practitionerRoleId: slot.practitionerRoleId,
      day: fromIsoDate(dateIn(start, timeZone)),
      time: timeAt(start, timeZone),
    });
    this.form.markAsDirty();
  }

  protected async submit(): Promise<void> {
    if (this.saving()) {
      return;
    }
    this.failure.set(null);
    this.trouble.set(null);
    this.form.markAllAsTouched();
    const appointment = this.form.valid ? this.request() : null;
    if (appointment === null) {
      this.failure.set({ kind: 'validation' });
      focusFirstInvalid(this.form, this.host.nativeElement);
      return;
    }
    this.saving.set(true);
    try {
      if (await this.goesAhead(appointment)) {
        await this.give(appointment);
      }
    } finally {
      this.saving.set(false);
    }
  }

  protected leave(): void {
    void this.router.navigate(['/agenda']);
  }

  /** What the form asks for, or null if its time does not exist. */
  private request(): AppointmentRequest | null {
    const values = this.form.getRawValue();
    const start = this.startInstant();
    const patient = values.patient;
    if (start === null || patient === null || typeof patient === 'string') {
      return null;
    }
    const reason = values.reason.trim();
    const notes = values.notes.trim();
    return {
      patientId: patient.id!,
      practitionerRoleId: values.practitionerRoleId!,
      ...(values.locationId ? { locationId: values.locationId } : {}),
      startsAt: new Date(start).toISOString(),
      endsAt: new Date(start + values.durationMinutes! * MINUTE).toISOString(),
      visitType: values.visitType!,
      ...(reason ? { reason } : {}),
      ...(notes ? { notes } : {}),
    };
  }

  /** Whether the appointment is at an ordinary time, or the user wants it there anyway. */
  private async goesAhead(appointment: AppointmentRequest): Promise<boolean> {
    let warnings: readonly AppointmentWarning[];
    try {
      const { startsAt, endsAt, practitionerRoleId } = appointment;
      const [openingHours, schedules, blocks] = await Promise.all([
        this.api.invoke(week, {}),
        this.api.invoke(listPractitionerSchedules, { practitionerRoleId }),
        this.api.invoke(listAgendaBlocks, { from: startsAt, to: endsAt }),
      ]);
      warnings = warningsOf(
        {
          start: Date.parse(startsAt),
          end: Date.parse(endsAt),
          practitionerRoleId,
          locationId: appointment.locationId ?? null,
        },
        { timeZone: this.setup()!.timeZone, openingHours, schedules, blocks },
      );
    } catch {
      this.trouble.set('unchecked');
      return false;
    }
    const asked = JSON.stringify([appointment, warnings]);
    if (warnings.length === 0 || this.accepted === asked) {
      return true;
    }
    if (!(await confirmWarnings(this.dialog, warnings))) {
      return false;
    }
    this.accepted = asked;
    return true;
  }

  private async give(appointment: AppointmentRequest): Promise<void> {
    const content = JSON.stringify(appointment);
    const known = this.special?.appointment === content ? this.special.reason : null;
    let error = await this.send(appointment, known);
    if (error !== null && known === null && problemType(error) === PRACTITIONER_BUSY) {
      const reason = await askSpecialCase(this.dialog);
      if (reason !== null) {
        this.special = { appointment: content, reason };
        error = await this.send(appointment, reason);
      }
    }
    if (error === null) {
      return;
    }
    const failure = toSaveFailure(this.form, error);
    if (failure.kind === 'unexpected') {
      this.trouble.set('unsure');
    } else {
      this.failure.set(failure);
      focusFirstInvalid(this.form, this.host.nativeElement);
    }
  }

  /** Sends the request and, once given, goes to its day in the agenda; the error if it failed. */
  private async send(
    appointment: AppointmentRequest,
    specialReason: string | null,
  ): Promise<unknown> {
    const body: AppointmentRequest =
      specialReason === null
        ? appointment
        : { ...appointment, specialCase: { reason: specialReason } };
    try {
      const response = await this.api.invoke$Response(createAppointment, {
        'Idempotency-Key': this.keys.keyOf(body),
        body,
      });
      // As it is now: someone may have moved it since the request that gave it.
      const given = response.body;
      this.agenda.announce({
        outcome: response.headers.get('Idempotent-Replayed') === 'true' ? 'already' : 'given',
        date: dateIn(Date.parse(given.startsAt ?? body.startsAt), this.setup()!.timeZone),
        practitionerId: given.practitionerRoleId ?? null,
        roomId: given.locationId ?? null,
      });
    } catch (error) {
      return error;
    }
    await this.router.navigate(['/agenda']);
    return null;
  }
}
