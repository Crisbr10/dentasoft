import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  Injector,
  OnInit,
  afterNextRender,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatSelectChange, MatSelectModule } from '@angular/material/select';
import { TranslocoPipe, TranslocoService } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { clinic } from '../../api/fn/clinic-configuration-controller/clinic';
import { week } from '../../api/fn/opening-hours-controller/week';
import { list1 } from '../../api/fn/practitioner-roles-controller/list-1';
import { ownAgendaColor } from '../../api/fn/practitioner-roles-controller/own-agenda-color';
import { listPractitionerSchedules } from '../../api/fn/practitioner-schedules-controller/list-practitioner-schedules';
import { removePractitionerSchedule } from '../../api/fn/practitioner-schedules-controller/remove-practitioner-schedule';
import { PractitionerDetails } from '../../api/models/practitioner-details';
import { ScheduleSlot } from '../../api/models/schedule-slot';
import { Slot } from '../../api/models/slot';
import { ActiveClinic, hasAnyRole } from '../../core/clinic/active-clinic';
import { confirm } from '../../shared/dialogs/confirm-dialog';
import { fromIsoDate } from '../../shared/forms/dates';
import { FailureMessage } from '../../shared/forms/failure-message';
import {
  SaveFailure,
  VERSION_CONFLICT,
  problemType,
  toActionFailure,
} from '../../shared/forms/save-failure';
import { Alert } from '../../shared/layout/alert';
import { EmptyState } from '../../shared/layout/empty-state';
import { FormGrid } from '../../shared/layout/form-grid';
import { FormSection } from '../../shared/layout/form-section';
import { FormSpan } from '../../shared/layout/form-span';
import { allPages } from '../../shared/lists/all-pages';
import { dateIn } from '../../shared/time-grid/zoned-day';
import { DEFAULT_TIME_ZONE, wallClock } from '../clinic/clinic-rules';
import { SavedSlot, ScheduleSlotForm } from './schedule-slot-form';
import { CLINICAL_ROLES, expired, managesSchedule } from './schedule-rules';

/** What does not change with the practitioner chosen. */
interface Setup {
  readonly practitioners: readonly PractitionerDetails[];
  /** The user's own practitioner record, if they have an active one. */
  readonly ownId: string | null;
  readonly openingHours: readonly Slot[];
  /** Today in the clinic, `yyyy-mm-dd`. */
  readonly today: string;
}

/** What the status region announces after a change. */
type Notice = 'created' | 'updated' | 'removed';

/**
 * The weekly schedule of one practitioner (M06-T07, ADR 0040): slots of a day of the week in the
 * clinic's wall clock, valid between two days. ADMIN_CLINICA changes everyone's and a dentist or
 * hygienist their own; anyone else who opens the section only sees them. Hiding the form is a
 * convenience: the backend checks it.
 */
@Component({
  selector: 'app-weekly-schedule',
  imports: [
    Alert,
    DatePipe,
    EmptyState,
    FailureMessage,
    FormGrid,
    FormSection,
    FormSpan,
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatSelectModule,
    ScheduleSlotForm,
    TranslocoPipe,
  ],
  templateUrl: './weekly-schedule.html',
  styleUrl: './weekly-schedule.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class WeeklySchedule implements OnInit {
  private readonly api = inject(Api);
  private readonly clinic = inject(ActiveClinic);
  private readonly dialog = inject(MatDialog);
  private readonly transloco = inject(TranslocoService);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);
  private readonly slotForm = viewChild(ScheduleSlotForm);

  protected readonly setup = signal<Setup | null>(null);
  protected readonly setupFailed = signal(false);
  protected readonly practitionerId = signal<string | null>(null);
  /** The slots of the practitioner chosen; null until they are read. */
  protected readonly slots = signal<readonly ScheduleSlot[] | null>(null);
  protected readonly loading = signal(true);
  protected readonly loadFailed = signal(false);
  protected readonly busy = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  protected readonly notice = signal<Notice | null>(null);
  /** The slot shown in the form; none while the form adds a new one. */
  protected readonly editing = signal<ScheduleSlot | null>(null);
  /** Counts the reads: only the latest one may change the list. */
  private reads = 0;

  protected readonly canEdit = computed(() =>
    managesSchedule(this.clinic.roles(), this.setup()?.ownId ?? null, this.practitionerId()),
  );
  private readonly practitionerName = computed(
    () =>
      this.setup()?.practitioners.find(({ id }) => id === this.practitionerId())?.displayName ?? '',
  );

  protected readonly rows = computed(() => {
    const today = this.setup()?.today ?? '';
    return (this.slots() ?? []).map((slot) => ({
      slot,
      hours: { start: wallClock(slot.startTime), end: wallClock(slot.endTime) },
      validFrom: fromIsoDate(slot.validFrom ?? ''),
      validTo: fromIsoDate(slot.validTo ?? ''),
      expired: expired(slot, today),
    }));
  });

  ngOnInit(): void {
    void this.start();
  }

  protected async start(): Promise<void> {
    this.setupFailed.set(false);
    this.loading.set(true);
    try {
      const [configuration, openingHours, practitioners, ownId] = await Promise.all([
        this.api.invoke(clinic),
        this.api.invoke(week, {}),
        // Only the active ones: the others get no new slots, and no free ones are searched for them.
        allPages((pageable) => this.api.invoke(list1, { status: 'ACTIVE', pageable })),
        this.readOwnId(),
      ]);
      this.setup.set({
        practitioners,
        ownId,
        openingHours,
        today: dateIn(Date.now(), configuration.timezone ?? DEFAULT_TIME_ZONE),
      });
      const own = practitioners.find(({ id }) => id === ownId);
      this.practitionerId.set((own ?? practitioners[0])?.id ?? null);
    } catch {
      this.setupFailed.set(true);
      this.loading.set(false);
      return;
    }
    await this.load();
  }

  protected async load(): Promise<void> {
    const practitionerRoleId = this.practitionerId();
    const read = ++this.reads;
    this.loadFailed.set(false);
    if (practitionerRoleId === null) {
      this.loading.set(false);
      return;
    }
    this.loading.set(true);
    try {
      const slots = await this.api.invoke(listPractitionerSchedules, { practitionerRoleId });
      if (read === this.reads) {
        this.slots.set(slots);
      }
    } catch {
      if (read === this.reads) {
        this.loadFailed.set(true);
      }
    } finally {
      if (read === this.reads) {
        this.loading.set(false);
      }
    }
  }

  protected async choose(change: MatSelectChange<string>): Promise<void> {
    if (!(await this.mayLeaveForm())) {
      // The select already shows the new one: back to whose schedule is on screen.
      change.source.value = this.practitionerId()!;
      return;
    }
    this.clearOutcome();
    this.editing.set(null);
    this.slots.set(null);
    this.practitionerId.set(change.value);
    await this.load();
  }

  protected async edit(slot: ScheduleSlot): Promise<void> {
    if (await this.mayLeaveForm()) {
      this.clearOutcome();
      this.editing.set(slot);
    }
  }

  protected cancelEdit(): void {
    const id = this.editing()?.id;
    this.editing.set(null);
    this.focusRow(id);
  }

  protected async saved({ slot, created }: SavedSlot): Promise<void> {
    this.failure.set(null);
    this.editing.set(null);
    await this.load();
    this.notice.set(created ? 'created' : 'updated');
    if (!created) {
      this.focusRow(slot.id);
    }
  }

  protected async removeOne(slot: ScheduleSlot): Promise<void> {
    this.notice.set(null);
    const confirmed = await confirm(this.dialog, {
      titleKey: 'agendaSettings.schedule.removeConfirm.title',
      messageKey: 'agendaSettings.schedule.removeConfirm.message',
      messageParams: { slot: this.describe(slot), name: this.practitionerName() },
      confirmKey: 'agendaSettings.schedule.removeConfirm.confirm',
    });
    if (!confirmed) {
      return;
    }
    this.busy.set(true);
    this.clearOutcome();
    try {
      await this.api.invoke(removePractitionerSchedule, {
        id: slot.id ?? '',
        body: { version: slot.version ?? 0 },
      });
      if (this.editing()?.id === slot.id) {
        this.editing.set(null);
      }
      await this.load();
      this.notice.set('removed');
      // Its row is gone: the focus stays in the list instead of being lost.
      this.focus('[data-schedule-list]');
    } catch (error) {
      this.failure.set(toActionFailure(error));
      await this.refresh(error);
    } finally {
      this.busy.set(false);
    }
  }

  /** Someone else changed or removed the slot: the list shows it as it is now. */
  protected async refresh(error: unknown): Promise<void> {
    const gone = error instanceof HttpErrorResponse && error.status === 404;
    if (gone || problemType(error) === VERSION_CONFLICT) {
      await this.load();
    }
  }

  /** «Lunes, de 09:00 a 14:00». */
  protected describe(slot: ScheduleSlot): string {
    return this.transloco.translate('agendaSettings.schedule.slot', {
      day: this.transloco.translate(`clinic.hours.days.${slot.dayOfWeek}`),
      start: wallClock(slot.startTime),
      end: wallClock(slot.endTime),
    });
  }

  private async mayLeaveForm(): Promise<boolean> {
    return (
      !this.slotForm()?.changed() ||
      confirm(this.dialog, {
        titleKey: 'forms.unsaved.title',
        messageKey: 'agendaSettings.schedule.discardConfirm.message',
        confirmKey: 'agendaSettings.schedule.discardConfirm.confirm',
      })
    );
  }

  /** The user's own record: the backend finds it by their user, and answers 404 if they have none. */
  private async readOwnId(): Promise<string | null> {
    if (!hasAnyRole(this.clinic.roles(), CLINICAL_ROLES)) {
      return null;
    }
    try {
      return (await this.api.invoke(ownAgendaColor)).practitionerId ?? null;
    } catch (error) {
      if (error instanceof HttpErrorResponse && error.status === 404) {
        return null;
      }
      throw error;
    }
  }

  private clearOutcome(): void {
    this.notice.set(null);
    this.failure.set(null);
  }

  private focusRow(id: string | undefined): void {
    this.focus(`[data-slot="${id ?? ''}"] > th`);
  }

  private focus(selector: string): void {
    afterNextRender(() => this.host.nativeElement.querySelector<HTMLElement>(selector)?.focus(), {
      injector: this.injector,
    });
  }
}
