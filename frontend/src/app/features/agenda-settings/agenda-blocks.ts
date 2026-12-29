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
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDatepickerModule } from '@angular/material/datepicker';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { listAgendaBlocks } from '../../api/fn/agenda-blocks-controller/list-agenda-blocks';
import { removeAgendaBlock } from '../../api/fn/agenda-blocks-controller/remove-agenda-block';
import { clinic } from '../../api/fn/clinic-configuration-controller/clinic';
import { list2 } from '../../api/fn/locations-controller/list-2';
import { list1 } from '../../api/fn/practitioner-roles-controller/list-1';
import { AgendaBlock } from '../../api/models/agenda-block';
import { ActiveClinic } from '../../core/clinic/active-clinic';
import { confirm } from '../../shared/dialogs/confirm-dialog';
import { ControlError } from '../../shared/forms/control-error';
import { fromIsoDate, provideDates, toIsoDate } from '../../shared/forms/dates';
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
import { DEFAULT_TIME_ZONE } from '../clinic/clinic-rules';
import { AffectedAppointments } from './affected-appointments';
import { AgendaBlockForm, SavedBlock } from './agenda-block-form';
import { AgendaNames } from './agenda-names';
import { BlockOutcome } from './block-outcome';
import { managesAllBlocks, managesBlock } from './block-rules';
import { blockPeriod, listPeriod } from './block-times';
import { ownPractitionerId } from './own-practitioner';

interface Setup {
  readonly timeZone: string;
  /** The user's own practitioner record, if they have one. */
  readonly ownId: string | null;
}

/** What the status region announces after a change. */
type Notice = 'created' | 'createdOutside' | 'updated' | 'removed';

/**
 * The blocks of a practitioner, a room or the whole clinic, holidays included (M06-T07, ADR 0040).
 * ADMIN_CLINICA and RECEPCION manage them all, and a dentist or hygienist their own; everyone who
 * opens the section sees them. The list covers a year from the day chosen. Saving a block shows
 * the appointments it overlaps, which stay as they were. The backend checks who may do what.
 */
@Component({
  selector: 'app-agenda-blocks',
  imports: [
    AffectedAppointments,
    AgendaBlockForm,
    Alert,
    ControlError,
    EmptyState,
    FailureMessage,
    FormGrid,
    FormSection,
    FormSpan,
    MatButtonModule,
    MatDatepickerModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    ReactiveFormsModule,
    TranslocoPipe,
  ],
  providers: [AgendaNames, provideDates()],
  templateUrl: './agenda-blocks.html',
  styleUrl: './agenda-settings.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AgendaBlocks implements OnInit {
  private readonly api = inject(Api);
  private readonly clinic = inject(ActiveClinic);
  private readonly dialog = inject(MatDialog);
  private readonly names = inject(AgendaNames);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);
  private readonly blockForm = viewChild(AgendaBlockForm);
  protected readonly outcome = inject(BlockOutcome);

  protected readonly setup = signal<Setup | null>(null);
  protected readonly from = new FormControl<Date | null>(null, [
    Validators.required.bind(Validators),
  ]);
  /** The first day of the list, `yyyy-mm-dd`: the last valid one of the field. */
  private readonly firstDay = signal('');
  /** The blocks of the period; null until they are read. */
  protected readonly blocks = signal<readonly AgendaBlock[] | null>(null);
  protected readonly loading = signal(true);
  protected readonly loadFailed = signal(false);
  protected readonly busy = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  protected readonly notice = signal<Notice | null>(null);
  /** The block shown in the form; none while the form adds a new one. */
  protected readonly editing = signal<AgendaBlock | null>(null);
  /** Counts the reads: only the latest one may change the list. */
  private reads = 0;

  protected readonly managesAll = computed(() => managesAllBlocks(this.clinic.roles()));
  /** Whether there is any block the user may add; their own needs an active record. */
  protected readonly mayAdd = computed(() => {
    const ownId = this.setup()?.ownId ?? null;
    return (
      this.managesAll() ||
      this.names.practitioners().some(({ id, status }) => id === ownId && status === 'ACTIVE')
    );
  });

  protected readonly period = computed(() => {
    const setup = this.setup();
    if (!setup || this.firstDay() === '') {
      return null;
    }
    const period = listPeriod(this.firstDay(), setup.timeZone);
    return { ...period, text: dayText(period.lastDay) };
  });

  protected readonly rows = computed(() => {
    const setup = this.setup();
    return !setup
      ? []
      : (this.blocks() ?? []).map((block) => ({
          block,
          when: this.when(block, setup.timeZone),
          who: this.who(block),
          mayChange: managesBlock(this.clinic.roles(), setup.ownId, block),
        }));
  });
  protected readonly anyAction = computed(() => this.rows().some(({ mayChange }) => mayChange));

  ngOnInit(): void {
    void this.start();
  }

  protected async start(): Promise<void> {
    this.loadFailed.set(false);
    this.loading.set(true);
    try {
      const [configuration, practitioners, rooms, ownId] = await Promise.all([
        this.api.invoke(clinic),
        // The inactive ones too: they may have blocks.
        allPages((pageable) => this.api.invoke(list1, { pageable })),
        allPages((pageable) => this.api.invoke(list2, { pageable })),
        ownPractitionerId(this.api, this.clinic.roles()),
      ]);
      const timeZone = configuration.timezone ?? DEFAULT_TIME_ZONE;
      this.names.practitioners.set(practitioners);
      this.names.rooms.set(rooms);
      this.firstDay.set(dateIn(Date.now(), timeZone));
      this.from.setValue(fromIsoDate(this.firstDay()));
      this.setup.set({ timeZone, ownId });
    } catch {
      this.loadFailed.set(true);
      this.loading.set(false);
      return;
    }
    await this.load();
  }

  protected retry(): void {
    void (this.setup() ? this.load() : this.start());
  }

  protected async load(): Promise<void> {
    const period = this.period();
    if (!period) {
      return;
    }
    const read = ++this.reads;
    this.loadFailed.set(false);
    this.loading.set(true);
    try {
      const blocks = await this.api.invoke(listAgendaBlocks, {
        from: period.from,
        to: period.to,
      });
      if (read === this.reads) {
        this.blocks.set(blocks);
      }
    } catch {
      if (read === this.reads) {
        // The blocks of another period would pass for those of this one.
        this.blocks.set(null);
        this.loadFailed.set(true);
      }
    } finally {
      if (read === this.reads) {
        this.loading.set(false);
      }
    }
  }

  protected async pickFrom(): Promise<void> {
    const { value, valid } = this.from;
    if (valid && value && toIsoDate(value) !== this.firstDay()) {
      this.firstDay.set(toIsoDate(value));
      this.clearNotice();
      await this.load();
    }
  }

  protected async edit(block: AgendaBlock): Promise<void> {
    const leave =
      !this.blockForm()?.changed() ||
      (await confirm(this.dialog, {
        titleKey: 'forms.unsaved.title',
        messageKey: 'agendaSettings.blocks.discardConfirm.message',
        confirmKey: 'agendaSettings.blocks.discardConfirm.confirm',
      }));
    if (leave) {
      this.clearNotice();
      this.editing.set(block);
    }
  }

  protected cancelEdit(): void {
    const id = this.editing()?.id;
    this.editing.set(null);
    this.focusRow(id);
  }

  protected async saved({ result, created }: SavedBlock): Promise<void> {
    const affected = result.affectedAppointments ?? [];
    const id = result.block?.id;
    this.clearNotice();
    this.outcome.keep(affected);
    this.editing.set(null);
    await this.load();
    const listed = this.blocks()?.some((block) => block.id === id) ?? true;
    this.notice.set(!created ? 'updated' : listed ? 'created' : 'createdOutside');
    if (!created) {
      this.focusRow(id);
    }
  }

  protected async removeOne(block: AgendaBlock): Promise<void> {
    const confirmed = await confirm(this.dialog, {
      titleKey: 'agendaSettings.blocks.removeConfirm.title',
      messageKey: 'agendaSettings.blocks.removeConfirm.message',
      messageParams: { block: this.describe(block) },
      confirmKey: 'agendaSettings.blocks.removeConfirm.confirm',
    });
    if (!confirmed) {
      return;
    }
    this.busy.set(true);
    this.clearNotice();
    try {
      await this.api.invoke(removeAgendaBlock, {
        id: block.id ?? '',
        body: { version: block.version ?? 0 },
      });
      this.outcome.clear();
      if (this.editing()?.id === block.id) {
        this.editing.set(null);
      }
      await this.load();
      this.notice.set('removed');
      // Its row is gone: the focus stays in the list instead of being lost.
      this.focus('[data-block-list]');
    } catch (error) {
      this.failure.set(toActionFailure(error));
      await this.refresh(error);
    } finally {
      this.busy.set(false);
    }
  }

  /** Someone else changed or removed the block: the list shows it as it is now. */
  protected async refresh(error: unknown): Promise<void> {
    const gone = error instanceof HttpErrorResponse && error.status === 404;
    if (gone || problemType(error) === VERSION_CONFLICT) {
      await this.load();
    }
  }

  /** «Toda la clínica, 06/01/2027». */
  protected describe(block: AgendaBlock): string {
    const timeZone = this.setup()?.timeZone ?? DEFAULT_TIME_ZONE;
    return this.names.text('agendaSettings.blocks.block', {
      who: this.who(block),
      when: this.when(block, timeZone),
    });
  }

  private who({ scope, practitionerRoleId, locationId }: AgendaBlock): string {
    switch (scope) {
      case 'PRACTITIONER':
        return this.names.practitioner(practitionerRoleId);
      case 'ROOM':
        return this.names.room(locationId);
      default:
        return this.names.text('agendaSettings.blocks.scopes.CLINIC');
    }
  }

  private when({ startsAt, endsAt }: AgendaBlock, timeZone: string): string {
    const period = blockPeriod(startsAt ?? '', endsAt ?? '', timeZone);
    const key =
      (period.allDay ? 'days' : 'hours') + (period.startsOn === period.endsOn ? 'One' : 'Many');
    return this.names.text(`agendaSettings.blocks.when.${key}`, {
      from: dayText(period.startsOn),
      to: dayText(period.endsOn),
      start: period.startTime,
      end: period.endTime,
    });
  }

  private clearNotice(): void {
    this.notice.set(null);
    this.failure.set(null);
  }

  private focusRow(id: string | undefined): void {
    this.focus(`[data-block="${id ?? ''}"] > th`);
  }

  private focus(selector: string): void {
    afterNextRender(() => this.host.nativeElement.querySelector<HTMLElement>(selector)?.focus(), {
      injector: this.injector,
    });
  }
}

/** `yyyy-mm-dd` as `dd/mm/yyyy`. */
function dayText(date: string): string {
  return date.split('-').reverse().join('/');
}
