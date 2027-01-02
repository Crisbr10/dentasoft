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
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import {
  AbstractControl,
  FormControl,
  FormGroup,
  ReactiveFormsModule,
  ValidationErrors,
  Validators,
} from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatDatepickerModule } from '@angular/material/datepicker';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslocoPipe } from '@jsverse/transloco';
import { map, startWith } from 'rxjs';

import { Api } from '../../api/api';
import { changeAgendaBlock } from '../../api/fn/agenda-blocks-controller/change-agenda-block';
import { createAgendaBlock } from '../../api/fn/agenda-blocks-controller/create-agenda-block';
import { AgendaBlock } from '../../api/models/agenda-block';
import { AgendaBlockResult } from '../../api/models/agenda-block-result';
import { ControlError } from '../../shared/forms/control-error';
import { fromIsoDate, provideDates, toIsoDate } from '../../shared/forms/dates';
import { FormActions } from '../../shared/forms/form-actions';
import { focusFirstInvalid } from '../../shared/forms/form-focus';
import { invalidWith } from '../../shared/forms/invalid-with';
import { loadForm } from '../../shared/forms/load-form';
import { SaveFailure, toSaveFailure } from '../../shared/forms/save-failure';
import { FormGrid } from '../../shared/layout/form-grid';
import { FormSection } from '../../shared/layout/form-section';
import { FormSpan } from '../../shared/layout/form-span';
import { wallClock } from '../clinic/clinic-rules';
import { instantAt } from '../agenda/clinic-times';
import { AgendaNames } from './agenda-names';
import { BLOCK_REASONS, BLOCK_SCOPES, BlockReason, BlockScope } from './block-rules';
import { BlockPeriod, blockPeriod, intervalOf } from './block-times';

/** What the form saved, with the appointments it overlaps. */
export interface SavedBlock {
  readonly result: AgendaBlockResult;
  readonly created: boolean;
}

/** The fields' values. The days are `Date` objects at local midnight (shared/forms/dates.ts). */
interface BlockValues {
  readonly scope: BlockScope | null;
  readonly practitionerRoleId: string | null;
  readonly locationId: string | null;
  readonly reason: BlockReason | null;
  readonly allDay: boolean;
  readonly startsOn: Date | null;
  readonly endsOn: Date | null;
  readonly startTime: string;
  readonly endTime: string;
}

/**
 * Adds a block or, with `block`, changes one's reason and period with the version the user saw;
 * whom it blocks never changes (M06-T03, ADR 0040). A whole day goes from midnight to midnight of
 * the clinic, so it lasts 23 or 25 hours when the clock changes. With `ownId`, the only blocks
 * offered are those of that practitioner.
 */
@Component({
  selector: 'app-agenda-block-form',
  imports: [
    ControlError,
    FormActions,
    FormGrid,
    FormSection,
    FormSpan,
    MatButtonModule,
    MatCheckboxModule,
    MatDatepickerModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
    ReactiveFormsModule,
    TranslocoPipe,
  ],
  providers: [provideDates()],
  template: `
    @let editing = block();
    @let title =
      (editing ? 'agendaSettings.blocks.form.editTitle' : 'agendaSettings.blocks.form.newTitle')
        | transloco;
    <app-form-section [level]="4" [title]="title">
      <form [attr.aria-label]="title" [formGroup]="form">
        <app-form-grid>
          <mat-form-field span="m">
            <mat-label>{{ 'agendaSettings.blocks.form.scope' | transloco }}</mat-label>
            <mat-select formControlName="scope" required>
              @for (scope of scopes(); track scope) {
                <mat-option [value]="scope">{{
                  'agendaSettings.blocks.scopes.' + scope | transloco
                }}</mat-option>
              }
            </mat-select>
            <mat-error><app-control-error [control]="form.controls.scope" /></mat-error>
          </mat-form-field>
          @switch (shown().scope) {
            @case ('PRACTITIONER') {
              <mat-form-field span="m">
                <mat-label>{{ 'agendaSettings.blocks.form.practitioner' | transloco }}</mat-label>
                <mat-select formControlName="practitionerRoleId" required>
                  @for (option of practitioners(); track option.id) {
                    <mat-option [value]="option.id">{{ option.displayName }}</mat-option>
                  }
                </mat-select>
                <mat-error
                  ><app-control-error [control]="form.controls.practitionerRoleId"
                /></mat-error>
              </mat-form-field>
            }
            @case ('ROOM') {
              <mat-form-field span="m">
                <mat-label>{{ 'agendaSettings.blocks.form.room' | transloco }}</mat-label>
                <mat-select formControlName="locationId" required>
                  @for (option of rooms(); track option.id) {
                    <mat-option [value]="option.id">{{ option.name }}</mat-option>
                  }
                </mat-select>
                <mat-error><app-control-error [control]="form.controls.locationId" /></mat-error>
              </mat-form-field>
            }
          }
          <mat-form-field span="m">
            <mat-label>{{ 'agendaSettings.blocks.reason' | transloco }}</mat-label>
            <mat-select formControlName="reason" required>
              @for (reason of reasons; track reason) {
                <mat-option [value]="reason">{{
                  'agendaSettings.blocks.reasons.' + reason | transloco
                }}</mat-option>
              }
            </mat-select>
            <mat-error><app-control-error [control]="form.controls.reason" /></mat-error>
          </mat-form-field>
          <mat-checkbox span="full" formControlName="allDay">
            {{ 'agendaSettings.blocks.form.allDay' | transloco }}
          </mat-checkbox>
          <mat-form-field span="m">
            <mat-label>{{ 'agendaSettings.blocks.form.startsOn' | transloco }}</mat-label>
            <input
              matInput
              formControlName="startsOn"
              autocomplete="off"
              inputmode="numeric"
              required
              [matDatepicker]="startPicker"
            />
            <mat-datepicker-toggle matIconSuffix [for]="startPicker" />
            <mat-datepicker #startPicker />
            <mat-hint>{{ 'forms.dateHint' | transloco }}</mat-hint>
            <mat-error><app-control-error [control]="form.controls.startsOn" /></mat-error>
          </mat-form-field>
          @if (!shown().allDay) {
            <mat-form-field span="s">
              <mat-label>{{ 'agendaSettings.blocks.form.startTime' | transloco }}</mat-label>
              <input matInput type="time" formControlName="startTime" required />
              <mat-error><app-control-error [control]="form.controls.startTime" /></mat-error>
            </mat-form-field>
          }
          <mat-form-field span="m">
            <mat-label>{{ 'agendaSettings.blocks.form.endsOn' | transloco }}</mat-label>
            <input
              matInput
              formControlName="endsOn"
              autocomplete="off"
              inputmode="numeric"
              required
              [matDatepicker]="endPicker"
              [min]="form.controls.startsOn.value"
              [errorStateMatcher]="periodMatcher"
              [aria-describedby]="shown().problem ? 'block-form-error' : ''"
              [attr.data-form-error]="shown().problem ? '' : null"
            />
            <mat-datepicker-toggle matIconSuffix [for]="endPicker" />
            <mat-datepicker #endPicker />
            <mat-hint>
              @if (shown().allDay) {
                {{ 'agendaSettings.blocks.form.endsOnHint' | transloco }}
              } @else {
                {{ 'forms.dateHint' | transloco }}
              }
            </mat-hint>
            <mat-error><app-control-error [control]="form.controls.endsOn" /></mat-error>
          </mat-form-field>
          @if (!shown().allDay) {
            <mat-form-field span="s">
              <mat-label>{{ 'agendaSettings.blocks.form.endTime' | transloco }}</mat-label>
              <input matInput type="time" formControlName="endTime" required />
              <mat-error><app-control-error [control]="form.controls.endTime" /></mat-error>
            </mat-form-field>
          }
        </app-form-grid>
        <p id="block-form-error" class="block-form__error" role="alert">
          @if (shown().problem; as problem) {
            {{ 'agendaSettings.blocks.form.' + problem | transloco }}
          }
        </p>

        <app-form-actions
          [form]="form"
          [saving]="saving()"
          [failure]="failure()"
          [saveKey]="editing ? 'forms.save' : 'agendaSettings.blocks.form.create'"
          (save)="save()"
          (discard)="discard()"
        />
        @if (editing) {
          <div class="block-form__cancel">
            <button mat-button type="button" (click)="cancelled.emit()">
              {{ 'agendaSettings.blocks.form.cancelEdit' | transloco }}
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

    .block-form__error {
      margin-block: var(--ds-space-2) var(--ds-space-4);
      color: var(--mat-sys-error);
      font: var(--mat-sys-body-small);
    }

    .block-form__cancel {
      display: flex;
      justify-content: flex-end;
      margin-block-start: var(--ds-space-2);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AgendaBlockForm {
  private readonly api = inject(Api);
  private readonly names = inject(AgendaNames);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);

  /** The block to change; none for a new one. */
  readonly block = input<AgendaBlock | null>(null);
  readonly timeZone = input.required<string>();
  /** The only practitioner whose blocks the user manages; null when they manage every block. */
  readonly ownId = input<string | null>(null);
  readonly saved = output<SavedBlock>();
  /** The save failed: the blocks may no longer be those on screen. */
  readonly refused = output<unknown>();
  /** The user left the change without saving. */
  readonly cancelled = output<void>();

  protected readonly reasons = BLOCK_REASONS;
  protected readonly periodMatcher = invalidWith('period');
  protected readonly scopes = computed<readonly BlockScope[]>(() =>
    this.ownId() === null ? BLOCK_SCOPES : ['PRACTITIONER'],
  );
  /** New blocks are only of active ones; a block being changed may be of one that no longer is. */
  protected readonly practitioners = computed(() =>
    this.names
      .practitioners()
      .filter(({ id, status }) =>
        this.block()
          ? id === this.block()?.practitionerRoleId
          : status === 'ACTIVE' && (this.ownId() === null || id === this.ownId()),
      ),
  );
  protected readonly rooms = computed(() =>
    this.names
      .rooms()
      .filter(({ id, status }) =>
        this.block() ? id === this.block()?.locationId : status === 'ACTIVE',
      ),
  );

  protected readonly form = new FormGroup(
    {
      scope: new FormControl<BlockScope | null>(null, { validators: Validators.required }),
      practitionerRoleId: new FormControl<string | null>(null, { validators: Validators.required }),
      locationId: new FormControl<string | null>(null, { validators: Validators.required }),
      reason: new FormControl<BlockReason | null>(null, { validators: Validators.required }),
      allDay: new FormControl(true, { nonNullable: true }),
      startsOn: new FormControl<Date | null>(null, { validators: Validators.required }),
      endsOn: new FormControl<Date | null>(null, { validators: Validators.required }),
      startTime: new FormControl('', { nonNullable: true, validators: Validators.required }),
      endTime: new FormControl('', { nonNullable: true, validators: Validators.required }),
    },
    { validators: (form) => this.checkPeriod(form) },
  );
  protected readonly saving = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);

  /** What «Descartar» puts back. */
  private initial: BlockValues | null = null;

  /** What the template shows depending on the values. */
  protected readonly shown = toSignal(
    this.form.events.pipe(
      startWith(null),
      map(() => ({
        scope: this.form.controls.scope.value,
        allDay: this.form.controls.allDay.value,
        problem: (this.form.errors?.['period'] as string | undefined) ?? null,
      })),
    ),
    { requireSync: true },
  );

  constructor() {
    const { scope, allDay, startsOn, endsOn } = this.form.controls;
    scope.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => this.askWhatApplies());
    allDay.valueChanges.pipe(takeUntilDestroyed()).subscribe(() => this.askWhatApplies());
    // Most blocks are of one day: the last one follows the first until it is after it.
    startsOn.valueChanges.pipe(takeUntilDestroyed()).subscribe((day) => {
      if (day && (!endsOn.value || endsOn.value < day)) {
        endsOn.setValue(day);
      }
    });
    effect(() => {
      const block = this.block();
      const timeZone = this.timeZone();
      this.ownId();
      untracked(() => {
        this.fill(block ? valuesOf(block, timeZone) : this.empty());
        this.failure.set(null);
        if (block) {
          this.focus('reason');
        }
      });
    });
  }

  /** Whether it has changes that are not saved. */
  changed(): boolean {
    return this.form.dirty;
  }

  protected async save(): Promise<void> {
    const editing = this.block();
    const values = this.form.getRawValue();
    const interval = this.interval(editing);
    if (interval === null) {
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    try {
      const reason = values.reason!;
      const result = editing
        ? await this.api.invoke(changeAgendaBlock, {
            id: editing.id ?? '',
            body: { ...interval, reason, version: editing.version ?? 0 },
          })
        : await this.api.invoke(createAgendaBlock, {
            body: {
              ...interval,
              reason,
              scope: values.scope!,
              ...(values.scope === 'PRACTITIONER'
                ? { practitionerRoleId: values.practitionerRoleId! }
                : {}),
              ...(values.scope === 'ROOM' ? { locationId: values.locationId! } : {}),
            },
          });
      if (editing) {
        this.form.markAsPristine();
      } else {
        // The holidays of a year are given one after another: only the days are asked again.
        this.fill({ ...values, startsOn: null, endsOn: null });
        this.focus('startsOn');
      }
      this.saved.emit({ result, created: !editing });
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

  /**
   * The instants to send. An edge that was not touched keeps its own: an hour the clock shows
   * twice reads the same in both passes.
   */
  private interval(editing: AgendaBlock | null) {
    const timeZone = this.timeZone();
    const period = periodIn(this.form)!;
    const interval = intervalOf(period, timeZone);
    if (!interval || !editing?.startsAt || !editing.endsAt) {
      return interval;
    }
    const before = blockPeriod(editing.startsAt, editing.endsAt, timeZone);
    if (period.allDay || before.allDay) {
      return interval;
    }
    const same = (day: 'startsOn' | 'endsOn', time: 'startTime' | 'endTime') =>
      before[day] === period[day] && before[time] === period[time];
    return {
      startsAt: same('startsOn', 'startTime') ? editing.startsAt : interval.startsAt,
      endsAt: same('endsOn', 'endTime') ? editing.endsAt : interval.endsAt,
    };
  }

  /** The key of what is wrong with the period, once it is complete. */
  private checkPeriod(form: AbstractControl): ValidationErrors | null {
    const period = periodIn(form);
    if (!period) {
      return null;
    }
    const { startsOn, endsOn, startTime, endTime } = period;
    if (period.allDay) {
      return endsOn < startsOn ? { period: 'endsBeforeStart' } : null;
    }
    const timeZone = this.timeZone();
    if (
      instantAt(startsOn, startTime, timeZone, 'start') === null ||
      instantAt(endsOn, endTime, timeZone, 'end') === null
    ) {
      return { period: 'skippedHour' };
    }
    return `${endsOn} ${endTime}` <= `${startsOn} ${startTime}`
      ? { period: 'endsBeforeStart' }
      : null;
  }

  /** Only the fields on screen are asked for, and whom it blocks only for a new block. */
  private askWhatApplies(): void {
    const { scope, practitionerRoleId, locationId, allDay, startTime, endTime } =
      this.form.controls;
    const isNew = this.block() === null;
    enable(scope, isNew);
    enable(practitionerRoleId, isNew && scope.value === 'PRACTITIONER');
    enable(locationId, isNew && scope.value === 'ROOM');
    enable(startTime, !allDay.value);
    enable(endTime, !allDay.value);
  }

  private empty(): BlockValues {
    const ownId = this.ownId();
    return {
      scope: ownId === null ? null : 'PRACTITIONER',
      practitionerRoleId: ownId,
      locationId: null,
      reason: null,
      allDay: true,
      startsOn: null,
      endsOn: null,
      startTime: '',
      endTime: '',
    };
  }

  private fill(values: BlockValues): void {
    this.initial = values;
    loadForm(this.form, values);
    this.askWhatApplies();
  }

  private focus(field: 'startsOn' | 'reason'): void {
    afterNextRender(
      () =>
        this.host.nativeElement.querySelector<HTMLElement>(`[formcontrolname="${field}"]`)?.focus(),
      { injector: this.injector },
    );
  }
}

function enable(control: AbstractControl, enabled: boolean): void {
  if (enabled === control.enabled) {
    return;
  }
  if (enabled) {
    control.enable({ emitEvent: false });
  } else {
    control.disable({ emitEvent: false });
  }
}

/** The period the form holds, or null while something is missing. */
function periodIn(form: AbstractControl): BlockPeriod | null {
  const value = (name: string) => form.get(name)?.value as unknown;
  const allDay = value('allDay') === true;
  const startsOn = value('startsOn') as Date | null;
  const endsOn = value('endsOn') as Date | null;
  const startTime = wallClock(value('startTime') as string);
  const endTime = wallClock(value('endTime') as string);
  return !startsOn || !endsOn || (!allDay && (startTime === '' || endTime === ''))
    ? null
    : { allDay, startsOn: toIsoDate(startsOn), endsOn: toIsoDate(endsOn), startTime, endTime };
}

function valuesOf(block: AgendaBlock, timeZone: string): BlockValues {
  const period = blockPeriod(block.startsAt ?? '', block.endsAt ?? '', timeZone);
  return {
    scope: block.scope ?? null,
    practitionerRoleId: block.practitionerRoleId ?? null,
    locationId: block.locationId ?? null,
    reason: block.reason ?? null,
    ...period,
    startsOn: fromIsoDate(period.startsOn),
    endsOn: fromIsoDate(period.endsOn),
  };
}
