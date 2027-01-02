import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  OnInit,
  computed,
  effect,
  inject,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatDatepickerModule } from '@angular/material/datepicker';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatTooltipModule } from '@angular/material/tooltip';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { TranslocoPipe, TranslocoService } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { listAppointments } from '../../api/fn/appointments-controller/list-appointments';
import { clinic } from '../../api/fn/clinic-configuration-controller/clinic';
import { list2 } from '../../api/fn/locations-controller/list-2';
import { list1 } from '../../api/fn/practitioner-roles-controller/list-1';
import { AppointmentDetails } from '../../api/models/appointment-details';
import { AppointmentSummary } from '../../api/models/appointment-summary';
import { LocationDetails } from '../../api/models/location-details';
import { PractitionerDetails } from '../../api/models/practitioner-details';
import { ActiveClinic } from '../../core/clinic/active-clinic';
import { AGENDA_VIEWS, AgendaView } from '../../core/preferences/agenda-options';
import { UserPreferences } from '../../core/preferences/user-preferences';
import { confirm } from '../../shared/dialogs/confirm-dialog';
import { ControlError } from '../../shared/forms/control-error';
import { fromIsoDate, provideDates, toIsoDate } from '../../shared/forms/dates';
import { toActionFailure } from '../../shared/forms/save-failure';
import { Alert } from '../../shared/layout/alert';
import { ListToolbar } from '../../shared/layout/list-toolbar';
import { Page } from '../../shared/layout/page';
import { PageHeader } from '../../shared/layout/page-header';
import { allPages } from '../../shared/lists/all-pages';
import { LoadState, failedState } from '../../shared/state/load-state';
import { TabState } from '../../shared/state/tab-state';
import { clockOf, clockText } from '../../shared/time-grid/time-axis';
import { TimeGrid, TimeGridMove } from '../../shared/time-grid/time-grid';
import { dateIn, zonedDay } from '../../shared/time-grid/zoned-day';
import { NoPractitioners } from '../practitioners/no-practitioners';
import { daysOf, periodOf, periodText, stepFrom } from './agenda-days';
import {
  AgendaContent,
  AppointmentStatus,
  atPlace,
  columnsOf,
  isMovable,
  itemsOf,
  patientName,
  placeAfter,
  practitionerName,
  roomName,
} from './agenda-grid';
import { AgendaState, GivenAppointment } from './agenda-state';
import { DialogTime, openAppointment } from './appointment-dialog';
import { openMove } from './appointment-move';
import { AppointmentMover, MoveResult, placeOf, samePlace } from './appointment-mover';
import { nextStatuses } from './appointment-status';
import { AppointmentStatusChanger, StatusResult } from './appointment-status-changer';
import { AppointmentPlace } from './appointment-warnings';
import { timeAt } from './clinic-times';

/** Where most clinics are; only if the clinic has no time zone, which the backend requires. */
const DEFAULT_TIME_ZONE = 'Europe/Madrid';

/** What the agenda needs before asking for any appointment. */
interface Setup {
  readonly timeZone: string;
  readonly practitioners: readonly PractitionerDetails[];
  readonly rooms: readonly LocationDetails[];
}

/** The appointments on screen: a period and, in some views, one practitioner or room. */
interface Query {
  readonly from: string;
  readonly to: string;
  readonly practitionerRoleId: string | null;
  readonly locationId: string | null;
}

function sameQuery(a: Query | null, b: Query | null): boolean {
  return JSON.stringify(a) === JSON.stringify(b);
}

interface Answer {
  readonly query: Query;
  readonly state: LoadState;
  readonly appointments: readonly AppointmentSummary[];
}

/** An appointment drawn where the user wants it, until it is saved there. */
interface Unsaved {
  readonly id: string;
  readonly place: AppointmentPlace;
}

/** What the last action did, in the words of es.json. */
interface Notice {
  readonly kind: 'success' | 'info';
  readonly key: string;
  readonly params?: Record<string, string>;
  /** The day it is about: it is only said while that day is on screen. */
  readonly date: string;
}

/** Why an appointment was not moved, or its status not changed: the backend's words, or a key of es.json. */
type Trouble = { readonly about: 'move' | 'status' } & (
  | { readonly key: 'unchecked' | 'changed' | 'unsure'; readonly title?: undefined }
  | { readonly key: null; readonly title?: string; readonly detail: string | null }
);

/**
 * «Agenda» (M06-T05): one day by practitioner, one day by room, or one practitioner's week, on the
 * generic grid (ADR 0041). «Dar cita» leads to the form that gives one.
 *
 * - It opens on today, in the clinic's time zone, with the view, the practitioner and the room of
 *   the user's preferences. Those two are filters in sight, with «Todos» to see everyone.
 * - A link may open it on a day (`?dia=yyyy-mm-dd`), with everyone's appointments (M06-T07).
 * - After giving an appointment it opens on its day, and says it was given.
 * - It asks only for the appointments it shows, since each list read is recorded in the audit log:
 *   a change of view that shows the same ones asks for nothing.
 * - An appointment moves with the mouse, a finger, the keyboard or the form of «Mover cita…», always
 *   through `AppointmentMover`. It is drawn in its new place at once; if that place is refused it
 *   stays there, marked as not saved, until the user chooses another or puts it back.
 * - An open appointment offers the statuses it may change to, through `AppointmentStatusChanger`;
 *   cancelling asks first.
 * - Cancelled appointments are hidden until asked for, and their number is always in sight.
 */
@Component({
  selector: 'app-agenda',
  imports: [
    Alert,
    ControlError,
    ListToolbar,
    MatButtonModule,
    MatCheckboxModule,
    MatDatepickerModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatSelectModule,
    MatTooltipModule,
    Page,
    PageHeader,
    ReactiveFormsModule,
    RouterLink,
    TabState,
    TimeGrid,
    TranslocoPipe,
    NoPractitioners,
  ],
  providers: [provideDates()],
  templateUrl: './agenda.html',
  styleUrl: './agenda.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Agenda implements OnInit {
  private readonly api = inject(Api);
  private readonly clinic = inject(ActiveClinic);
  private readonly preferences = inject(UserPreferences);
  private readonly saved = inject(AgendaState);
  private readonly dialog = inject(MatDialog);
  private readonly mover = inject(AppointmentMover);
  private readonly statuses = inject(AppointmentStatusChanger);
  private readonly transloco = inject(TranslocoService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);

  protected readonly views = AGENDA_VIEWS;

  protected readonly setup = signal<Setup | null>(null);
  private readonly setupState = signal<LoadState>('loading');

  protected readonly view = signal<AgendaView>('DAY');
  private readonly date = signal('');
  protected readonly practitionerId = signal<string | null>(null);
  protected readonly roomId = signal<string | null>(null);
  protected readonly showCancelled = signal(false);

  protected readonly dateControl = new FormControl<Date | null>(null, [
    Validators.required.bind(Validators),
  ]);

  protected readonly practitioners = computed(() =>
    offered(this.setup()?.practitioners ?? [], this.practitionerId()),
  );
  protected readonly rooms = computed(() => offered(this.setup()?.rooms ?? [], this.roomId()));

  /** A week is always somebody's: the first practitioner's until one is chosen. */
  protected readonly shownPractitionerId = computed(() => {
    switch (this.view()) {
      case 'WEEK':
        return this.practitionerId() ?? this.practitioners()[0]?.id ?? null;
      case 'DAY':
        return this.practitionerId();
      default:
        return null;
    }
  });

  protected readonly days = computed(() =>
    this.setup() ? daysOf(this.view(), this.date()) : null,
  );
  protected readonly period = computed(() => {
    const days = this.days();
    return days ? periodText(days) : '';
  });

  /** Nobody has an agenda yet. The rooms' view still has its column without a room. */
  protected readonly nobody = computed(
    () => this.setup() !== null && this.view() !== 'DAY_ROOM' && this.practitioners().length === 0,
  );

  /** Whether there is somebody to give an appointment with. */
  protected readonly mayGive = computed(
    () => this.setup()?.practitioners.some(({ status }) => status === 'ACTIVE') === true,
  );

  private readonly lastNotice = signal<Notice | null>(null);
  protected readonly notice = computed(() => {
    const notice = this.lastNotice();
    return this.setup() && notice && this.days()?.includes(notice.date) ? notice : null;
  });

  protected readonly unsaved = signal<Unsaved | null>(null);
  /** An appointment is being moved or its status changed: until the answer comes, no other one can be. */
  protected readonly moving = signal(false);
  protected readonly trouble = signal<Trouble | null>(null);
  /** The appointment to take the focus back to once it is drawn. */
  private readonly toFocus = signal<string | null>(null);
  private readonly grid = viewChild(TimeGrid);
  private destroyed = false;

  private readonly query = computed<Query | null>(
    () => {
      const setup = this.setup();
      const days = this.days();
      if (!setup || !days || (this.view() === 'WEEK' && this.shownPractitionerId() === null)) {
        return null;
      }
      return {
        ...periodOf(days, setup.timeZone),
        practitionerRoleId: this.shownPractitionerId(),
        locationId: this.view() === 'DAY_ROOM' ? this.roomId() : null,
      };
    },
    { equal: sameQuery },
  );

  private readonly answer = signal<Answer | null>(null);
  /** How many times the appointments were asked for: only the last answer counts. */
  private reads = 0;
  private reading = false;

  /** An answer to another question is never shown: the day changes with its appointments. */
  private readonly current = computed(() => {
    const answer = this.answer();
    return answer !== null && answer.query === this.query() ? answer : null;
  });
  protected readonly state = computed<LoadState>(() => {
    if (this.setupState() !== 'ready' || this.query() === null) {
      return this.setupState();
    }
    return this.current()?.state ?? 'loading';
  });

  private readonly appointments = computed(() => this.current()?.appointments ?? []);
  protected readonly cancelled = computed(
    () => this.appointments().filter(({ status }) => status === 'CANCELLED').length,
  );
  private readonly shown = computed(() => {
    const unsaved = this.unsaved();
    return this.appointments()
      .filter(({ status }) => this.showCancelled() || status !== 'CANCELLED')
      .map((appointment) =>
        appointment.id === unsaved?.id ? atPlace(appointment, unsaved!.place) : appointment,
      );
  });
  /** How many appointments are on screen; null while they are not known. */
  protected readonly count = computed(() =>
    this.current()?.state === 'ready' ? this.shown().length : null,
  );

  /** The translations, which may arrive after the first drawing: the computed texts follow them. */
  private readonly texts = toSignal(this.transloco.selectTranslation());

  protected readonly content = computed<AgendaContent | null>(() => {
    const setup = this.setup();
    const days = this.days();
    if (!setup || !days) {
      return null;
    }
    this.texts();
    return {
      ...setup,
      days,
      view: this.view(),
      practitionerId: this.shownPractitionerId(),
      roomId: this.roomId(),
      colorBy: this.preferences.current()?.effective?.agendaColorBy ?? 'PRACTITIONER',
      appointments: this.shown(),
      unsavedId: this.unsaved()?.id ?? null,
      translate: (key, params) => this.transloco.translate(key, params),
    };
  });
  protected readonly columns = computed(() => {
    const content = this.content();
    return content ? columnsOf(content) : [];
  });
  protected readonly items = computed(() => {
    const content = this.content();
    return content ? itemsOf(content) : [];
  });
  /** Whose week it is, for the name of the grid. */
  protected readonly weekOf = computed(() => {
    const content = this.content();
    return content?.view === 'WEEK' && content.practitionerId !== null
      ? practitionerName(content, content.practitionerId)
      : null;
  });

  constructor() {
    inject(DestroyRef).onDestroy(() => (this.destroyed = true));
    effect(() => {
      const query = this.query();
      untracked(() => {
        // What was not saved belongs to the appointments that were on screen.
        this.forgetUnsaved();
        if (query) {
          void this.read(query);
        }
      });
    });
    effect(() => {
      const id = this.toFocus();
      const grid = this.grid();
      if (id !== null && grid && this.state() === 'ready') {
        grid.focusItem(id);
        this.toFocus.set(null);
      }
    });
    effect(() => {
      if (this.setup()) {
        this.saved.save({
          view: this.view(),
          date: this.date(),
          practitionerId: this.practitionerId(),
          roomId: this.roomId(),
          showCancelled: this.showCancelled(),
        });
      }
    });
    effect(() => {
      this.dateControl.setValue(fromIsoDate(this.date()));
    });
  }

  ngOnInit(): void {
    void this.start();
  }

  /** The names, the time zone and the preferences; the appointments follow. */
  private async start(): Promise<void> {
    this.setupState.set('loading');
    try {
      const [configuration, practitioners, rooms] = await Promise.all([
        this.api.invoke(clinic),
        // The inactive ones too: they may have appointments on the days shown.
        allPages((pageable) => this.api.invoke(list1, { pageable })),
        allPages((pageable) => this.api.invoke(list2, { pageable })),
        // Without them, the agenda opens with everyone's day.
        this.preferences.ensureLoaded(),
      ]);
      const timeZone = configuration.timezone ?? DEFAULT_TIME_ZONE;
      this.choose({ timeZone, practitioners, rooms });
      this.setupState.set('ready');
    } catch (error) {
      this.setupState.set(failedState(error));
    }
  }

  /** What was on screen the last time, or what the preferences say. */
  private choose(setup: Setup): void {
    const last = this.saved.restore();
    const preferred = this.preferences.current()?.effective;
    const practitionerId = last ? last.practitionerId : preferred?.defaultPractitionerId;
    const roomId = last ? last.roomId : preferred?.defaultLocationId;
    this.view.set(last?.view ?? preferred?.agendaView ?? 'DAY');
    this.date.set(last?.date ?? dateIn(Date.now(), setup.timeZone));
    this.practitionerId.set(known(setup.practitioners, practitionerId));
    this.roomId.set(known(setup.rooms, roomId));
    this.showCancelled.set(last?.showCancelled ?? false);
    this.openLinkedDay();
    this.openGiven();
    this.setup.set(setup);
  }

  /** The day of a link, with everyone's appointments: a filter could hide the ones it is about. */
  private openLinkedDay(): void {
    const day = this.route.snapshot.queryParamMap.get('dia');
    if (day === null) {
      return;
    }
    if (fromIsoDate(day) !== null) {
      this.view.set('DAY');
      this.date.set(day);
      this.practitionerId.set(null);
      this.roomId.set(null);
    }
    // Only where it opens: the address does not follow the days the user looks at next.
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams: { dia: null },
      queryParamsHandling: 'merge',
      replaceUrl: true,
    });
  }

  private openGiven(): void {
    const given = this.saved.takeGiven();
    if (!given) {
      return;
    }
    this.lastNotice.set({
      kind: given.outcome === 'already' ? 'info' : 'success',
      key: `agenda.give.outcomes.${given.outcome}`,
      date: given.date,
    });
    this.goTo(given);
  }

  /** The day of an appointment, in the same view, with no filter that hides it. */
  private goTo({
    date,
    practitionerId,
    roomId,
  }: Pick<GivenAppointment, 'date' | 'practitionerId' | 'roomId'>): void {
    this.date.set(date);
    if (this.view() === 'WEEK') {
      this.practitionerId.set(practitionerId);
    } else if (this.practitionerId() !== practitionerId) {
      this.practitionerId.set(null);
    }
    if (this.roomId() !== roomId) {
      this.roomId.set(null);
    }
  }

  /** @param quiet the appointments on screen stay there until the new ones arrive */
  private async read(query: Query, quiet = false): Promise<void> {
    const read = ++this.reads;
    this.reading = true;
    const answered = (state: LoadState, appointments: readonly AppointmentSummary[] = []) => {
      if (read === this.reads) {
        this.reading = state === 'loading';
        this.answer.set({ query, state, appointments });
      }
    };
    if (!quiet) {
      answered('loading');
    }
    try {
      const appointments = await allPages((pageable) =>
        this.api.invoke(listAppointments, { ...query, pageable }),
      );
      answered('ready', appointments);
    } catch (error) {
      answered(failedState(error));
    }
  }

  protected retry(): void {
    const query = this.query();
    this.forgetUnsaved();
    if (query) {
      void this.read(query);
    } else {
      void this.start();
    }
  }

  protected step(direction: -1 | 1): void {
    this.date.set(stepFrom(this.view(), this.date(), direction));
  }

  protected goToday(): void {
    const today = dateIn(Date.now(), this.setup()?.timeZone ?? DEFAULT_TIME_ZONE);
    this.date.set(today);
    // Also when it is the day on screen and the field holds something else.
    this.dateControl.setValue(fromIsoDate(today));
  }

  protected pickDate(): void {
    const { value, valid } = this.dateControl;
    if (valid && value) {
      this.date.set(toIsoDate(value));
    }
  }

  protected async open(id: string): Promise<void> {
    const content = this.content();
    const appointment = content?.appointments.find((candidate) => candidate.id === id);
    if (!content || !appointment) {
      return;
    }
    // Where it really is, not where it is drawn while a move is not saved.
    const saved = this.appointmentOf(id) ?? appointment;
    const start = new Date(appointment.startsAt ?? '');
    const deactivated = appointment.patient?.deactivated === true;
    const mayOpen = !deactivated || this.clinic.roles().includes('ADMIN_CLINICA');
    const next = await openAppointment(this.dialog, {
      patient: patientName(appointment, content.translate),
      recordId: mayOpen ? (appointment.patientId ?? null) : null,
      deactivated,
      date: periodText([dateIn(start.getTime(), content.timeZone)]),
      start: dialogTime(start, content.timeZone),
      end: dialogTime(new Date(appointment.endsAt ?? ''), content.timeZone),
      practitioner: practitionerName(content, appointment.practitionerRoleId),
      room: roomName(content, appointment.locationId),
      status: appointment.status ?? 'SCHEDULED',
      visitType: appointment.visitType ?? 'OTHER',
      specialCase: appointment.specialCase === true,
      movable: isMovable(appointment) && !this.moving(),
      id,
      timeZone: content.timeZone,
      next: this.moving() ? [] : nextStatuses(saved, Date.now(), content.timeZone),
    });
    if (next === 'move') {
      await this.moveWithForm(id);
    } else if (next) {
      await this.changeStatus(saved, next);
    }
  }

  private appointmentOf(id: string): AppointmentSummary | undefined {
    return this.appointments().find((candidate) => candidate.id === id);
  }

  /** @param appointment as it was when its statuses were offered: if it has changed since, it is refused */
  private async changeStatus(
    appointment: AppointmentSummary,
    status: AppointmentStatus,
  ): Promise<void> {
    const setup = this.setup();
    if (!setup || this.moving()) {
      return;
    }
    const { date, time } = clockTexts(appointment, setup.timeZone);
    const patient = patientName(appointment, (key, params) =>
      this.transloco.translate(key, params),
    );
    this.moving.set(true);
    try {
      if (
        status === 'CANCELLED' &&
        !(await confirm(this.dialog, {
          titleKey: 'agenda.status.cancel.title',
          messageKey: 'agenda.status.cancel.message',
          messageParams: { patient, date, time },
          confirmKey: 'agenda.status.cancel.confirm',
          backKey: 'agenda.status.cancel.back',
        }))
      ) {
        return;
      }
      const rooms = setup.rooms.filter((room) => room.status === 'ACTIVE');
      const result = await this.statuses.change(appointment, status, rooms, () => !this.destroyed);
      if (!this.destroyed) {
        this.settleStatus(appointment.id ?? '', status, patient, result);
      }
    } finally {
      this.moving.set(false);
    }
  }

  private settleStatus(
    id: string,
    status: AppointmentStatus,
    patient: string,
    result: StatusResult,
  ): void {
    this.lastNotice.set(null);
    this.trouble.set(null);
    // A place that was refused is forgotten: what is on screen is what the backend has.
    this.unsaved.set(null);
    const saved = result.kind === 'changed' ? result.appointment : result.withRoom;
    if (saved) {
      this.keep(saved);
      const { day, time } = clockTexts(saved, this.setup()!.timeZone);
      const content = this.content()!;
      this.lastNotice.set(
        result.kind === 'stale'
          ? null // Nobody knows its status until it is read again.
          : result.kind === 'changed'
            ? {
                kind: 'success',
                key: 'agenda.status.done',
                params: {
                  patient,
                  time,
                  status: this.transloco.translate(`agenda.statuses.${status}`),
                },
                date: day,
              }
            : {
                kind: 'info',
                key: 'agenda.status.onlyRoom',
                params: { room: roomName(content, saved.locationId) },
                date: day,
              },
      );
    } else if (result.kind === 'declined') {
      this.lastNotice.set({ kind: 'info', key: 'agenda.status.stays', date: this.date() });
    }
    if (result.kind === 'refused') {
      this.trouble.set(explained('status', result.error));
    } else if (result.kind === 'stale') {
      this.trouble.set(
        result.reason === 'fixed'
          ? explained('status', result.error)
          : { about: 'status', key: result.reason },
      );
      this.readAgain();
    }
    // A cancelled one may have left the screen: the focus goes to the first that remains.
    const shown = this.shown();
    this.toFocus.set(shown.some((one) => one.id === id) ? id : (shown[0]?.id ?? null));
  }

  /** The user left an appointment somewhere else in the grid. */
  protected async drop(move: TimeGridMove): Promise<void> {
    const setup = this.setup();
    const saved = this.appointmentOf(move.id);
    const drawn = this.shown().find(({ id }) => id === move.id);
    if (!setup || !saved || !drawn || this.moving()) {
      return;
    }
    const place = placeAfter(this.view(), drawn, move);
    if (samePlace(place, placeOf(saved))) {
      this.putBack();
      return;
    }
    this.lastNotice.set(null);
    this.trouble.set(null);
    this.unsaved.set({ id: move.id, place });
    this.moving.set(true);
    const query = this.query();
    try {
      const result = await this.mover.move(saved, place, setup.timeZone, () => !this.destroyed);
      this.settle(move.id, result);
      if (this.query() !== query) {
        this.unsaved.set(null);
      }
    } finally {
      this.moving.set(false);
    }
  }

  /** «Mover cita…», from the appointment or to choose another place for one that was refused. */
  protected async moveWithForm(id: string): Promise<void> {
    const setup = this.setup();
    const appointment = this.appointmentOf(id);
    if (!setup || !appointment || this.moving()) {
      return;
    }
    const unsaved = this.unsaved();
    const place = unsaved?.id === id ? unsaved.place : placeOf(appointment);
    const result = await openMove(this.dialog, {
      appointment,
      place,
      patient: patientName(appointment, (key, params) => this.transloco.translate(key, params)),
      timeZone: setup.timeZone,
      practitioners: offered(setup.practitioners, place.practitionerRoleId),
      rooms: offered(setup.rooms, place.locationId),
    });
    if (result) {
      this.settle(id, result);
      if (result.kind === 'moved') {
        this.goTo({
          date: dateIn(Date.parse(result.appointment.startsAt ?? ''), setup.timeZone),
          practitionerId: result.appointment.practitionerRoleId ?? null,
          roomId: result.appointment.locationId ?? null,
        });
      }
    }
  }

  /** The user gives up a place that was refused. */
  protected putBack(): void {
    const unsaved = this.unsaved();
    if (unsaved) {
      this.settle(unsaved.id, { kind: 'declined' });
    }
  }

  private settle(id: string, result: MoveResult): void {
    if (this.destroyed) {
      return;
    }
    this.lastNotice.set(null);
    this.trouble.set(null);
    switch (result.kind) {
      case 'moved':
        this.unsaved.set(null);
        this.keep(result.appointment);
        this.sayMoved(result.appointment);
        break;
      case 'declined':
        this.unsaved.set(null);
        this.lastNotice.set({ kind: 'info', key: 'agenda.move.stays', date: this.date() });
        break;
      case 'unchecked':
        this.trouble.set({ about: 'move', key: 'unchecked' });
        // Nothing to take the focus to: it is still where it was dropped.
        return;
      case 'refused':
        this.trouble.set(explained('move', result.error));
        return;
      case 'stale':
        this.unsaved.set(null);
        this.trouble.set(
          result.reason === 'fixed'
            ? explained('move', result.error)
            : { about: 'move', key: result.reason },
        );
        this.readAgain();
        break;
    }
    this.toFocus.set(id);
  }

  private sayMoved(moved: AppointmentDetails): void {
    const { day, date, time } = clockTexts(moved, this.setup()!.timeZone);
    this.lastNotice.set({
      kind: 'success',
      key: 'agenda.move.done',
      params: { date, time },
      date: day,
    });
  }

  /** The appointment as the backend saved it: its answer is enough, without another audited read. */
  private keep(saved: AppointmentDetails): void {
    this.answer.update(
      (answer) =>
        answer && {
          ...answer,
          appointments: answer.appointments.map((appointment) =>
            appointment.id === saved.id
              ? {
                  ...appointment,
                  ...atPlace(appointment, placeOf(saved)),
                  status: saved.status,
                  version: saved.version,
                  specialCase: !!saved.specialCase,
                }
              : appointment,
          ),
        },
    );
    if (this.reading) {
      // That answer may be from before the change.
      this.readAgain();
    }
  }

  private readAgain(): void {
    const query = this.query();
    if (query) {
      void this.read(query, true);
    }
  }

  private forgetUnsaved(): void {
    this.trouble.set(null);
    if (!this.moving()) {
      this.unsaved.set(null);
    }
  }
}

function explained(about: Trouble['about'], error: unknown): Trouble {
  const failure = toActionFailure(error);
  return failure.kind === 'problem'
    ? { about, key: null, title: failure.title ?? undefined, detail: failure.detail }
    : { about, key: null, detail: null };
}

/** When an appointment starts on the clinic's clock: `day` is `yyyy-mm-dd`, `date` is written out. */
function clockTexts(
  { startsAt }: Pick<AppointmentSummary, 'startsAt'>,
  timeZone: string,
): { day: string; date: string; time: string } {
  const start = Date.parse(startsAt ?? '');
  const day = dateIn(start, timeZone);
  return { day, date: periodText([day]), time: timeAt(start, timeZone) };
}

function dialogTime(instant: Date, timeZone: string): DialogTime {
  const time = instant.getTime();
  const { minutes, pass } = clockOf(zonedDay(dateIn(time, timeZone), timeZone), time);
  return { text: clockText(minutes), pass };
}

/** The active ones, and the one chosen even if it no longer is. */
function offered<T extends { id?: string; status?: 'ACTIVE' | 'INACTIVE' }>(
  all: readonly T[],
  chosen: string | null,
): T[] {
  return all.filter(({ id, status }) => status === 'ACTIVE' || id === chosen);
}

function known(all: readonly { id?: string }[], id: string | null | undefined): string | null {
  return id && all.some((candidate) => candidate.id === id) ? id : null;
}
