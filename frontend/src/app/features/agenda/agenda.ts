import {
  ChangeDetectionStrategy,
  Component,
  OnInit,
  computed,
  effect,
  inject,
  signal,
  untracked,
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
import { AppointmentSummary } from '../../api/models/appointment-summary';
import { LocationDetails } from '../../api/models/location-details';
import { PractitionerDetails } from '../../api/models/practitioner-details';
import { ActiveClinic } from '../../core/clinic/active-clinic';
import { AGENDA_VIEWS, AgendaView } from '../../core/preferences/agenda-options';
import { UserPreferences } from '../../core/preferences/user-preferences';
import { ControlError } from '../../shared/forms/control-error';
import { fromIsoDate, toIsoDate } from '../../shared/forms/dates';
import { Alert } from '../../shared/layout/alert';
import { EmptyState } from '../../shared/layout/empty-state';
import { ListToolbar } from '../../shared/layout/list-toolbar';
import { Page } from '../../shared/layout/page';
import { PageHeader } from '../../shared/layout/page-header';
import { allPages } from '../../shared/lists/all-pages';
import { LoadState, failedState } from '../../shared/state/load-state';
import { TabState } from '../../shared/state/tab-state';
import { clockOf, clockText } from '../../shared/time-grid/time-axis';
import { TimeGrid } from '../../shared/time-grid/time-grid';
import { dateIn, zonedDay } from '../../shared/time-grid/zoned-day';
import { daysOf, periodOf, periodText, stepFrom } from './agenda-days';
import {
  AgendaContent,
  columnsOf,
  itemsOf,
  patientName,
  practitionerName,
  roomName,
} from './agenda-grid';
import { AgendaState, GivenAppointment } from './agenda-state';
import { DialogTime, openAppointment } from './appointment-dialog';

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

/**
 * «Agenda» (M06-T05): one day by practitioner, one day by room, or one practitioner's week, on the
 * generic grid (ADR 0041). «Dar cita» leads to the form that gives one; moving them comes next.
 *
 * - It opens on today, in the clinic's time zone, with the view, the practitioner and the room of
 *   the user's preferences. Those two are filters in sight, with «Todos» to see everyone.
 * - A link may open it on a day (`?dia=yyyy-mm-dd`), with everyone's appointments (M06-T07).
 * - After giving an appointment it opens on its day, and says it was given.
 * - It asks only for the appointments it shows, since each list read is recorded in the audit log:
 *   a change of view that shows the same ones asks for nothing.
 * - Cancelled appointments are hidden until asked for, and their number is always in sight.
 */
@Component({
  selector: 'app-agenda',
  imports: [
    Alert,
    ControlError,
    EmptyState,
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
  ],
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

  private readonly given = signal<GivenAppointment | null>(null);
  /** What happened with the appointment just given, while its day is the one on screen. */
  protected readonly outcome = computed(() => {
    const given = this.given();
    return this.setup() && given && this.days()?.includes(given.date) ? given.outcome : null;
  });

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
  private readonly shown = computed(() =>
    this.showCancelled()
      ? this.appointments()
      : this.appointments().filter(({ status }) => status !== 'CANCELLED'),
  );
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
    effect(() => {
      const query = this.query();
      if (query) {
        untracked(() => void this.read(query));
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

  /** The day of the appointment just given, in the same view, with no filter that hides it. */
  private openGiven(): void {
    const given = this.saved.takeGiven();
    if (!given) {
      return;
    }
    this.given.set(given);
    this.date.set(given.date);
    if (this.view() === 'WEEK') {
      this.practitionerId.set(given.practitionerId);
    } else if (this.practitionerId() !== given.practitionerId) {
      this.practitionerId.set(null);
    }
    if (this.roomId() !== given.roomId) {
      this.roomId.set(null);
    }
  }

  private async read(query: Query): Promise<void> {
    const read = ++this.reads;
    const answered = (state: LoadState, appointments: readonly AppointmentSummary[] = []) => {
      if (read === this.reads) {
        this.answer.set({ query, state, appointments });
      }
    };
    answered('loading');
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

  protected open(id: string): void {
    const content = this.content();
    const appointment = content?.appointments.find((candidate) => candidate.id === id);
    if (!content || !appointment) {
      return;
    }
    const start = new Date(appointment.startsAt ?? '');
    const deactivated = appointment.patient?.deactivated === true;
    const mayOpen = !deactivated || this.clinic.roles().includes('ADMIN_CLINICA');
    openAppointment(this.dialog, {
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
    });
  }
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
