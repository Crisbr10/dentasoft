import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  Injector,
  OnInit,
  afterNextRender,
  computed,
  inject,
  input,
  output,
  signal,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatDatepickerModule } from '@angular/material/datepicker';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { TranslocoPipe } from '@jsverse/transloco';
import { map, startWith } from 'rxjs';

import { Api } from '../../api/api';
import { searchAvailableSlots } from '../../api/fn/available-slots-controller/search-available-slots';
import { AvailableSlot } from '../../api/models/available-slot';
import { PractitionerDetails } from '../../api/models/practitioner-details';
import { ControlError } from '../../shared/forms/control-error';
import { fromIsoDate, provideDates, toIsoDate } from '../../shared/forms/dates';
import { focusFirstInvalid } from '../../shared/forms/form-focus';
import { Alert } from '../../shared/layout/alert';
import { FormGrid } from '../../shared/layout/form-grid';
import { FormSpan } from '../../shared/layout/form-span';
import { clockOf, clockText } from '../../shared/time-grid/time-axis';
import { dateIn, zonedDay } from '../../shared/time-grid/zoned-day';
import { addDays, periodText } from './agenda-days';

/** The longest period the backend searches, both days included (SlotSearch.MAX_DAYS). */
export const SEARCH_DAYS = 31;
const PAGE_SIZE = 20;

const BANDS = ['ANY', 'MORNING', 'AFTERNOON'] as const;
type Band = (typeof BANDS)[number];

/** What a search asks for: another one makes the slots on screen no longer an answer. */
interface Criteria {
  readonly from: string;
  readonly band: Band;
  readonly durationMinutes: number;
  readonly practitionerRoleId: string | null;
  readonly locationId: string | null;
}

interface Found {
  readonly criteria: Criteria;
  readonly slots: readonly AvailableSlot[];
  readonly total: number;
  readonly pages: number;
}

/** A slot as its button shows it. */
interface SlotOption {
  readonly slot: AvailableSlot;
  readonly key: string;
  readonly time: string;
  readonly pass: 1 | 2 | null;
  /** Whose it is, when the search is for any practitioner. */
  readonly practitioner: string | null;
}

/** What tells a slot apart: two of October's repeated hour have the same time on the clock. */
function keyOf(start: number, practitionerRoleId: string | null | undefined): string {
  return `${start} ${practitionerRoleId ?? ''}`;
}

/**
 * Searches the free slots of the clinic for the form that gives an appointment (M06-T03): from a
 * day on, for the duration, the room and the practitioner of the form, or for any practitioner.
 * Choosing one fills the form; it reserves nothing.
 *
 * It sits inside that form, so it is a group and not another form, and Enter in its fields searches
 * instead of giving the appointment.
 */
@Component({
  selector: 'app-slot-finder',
  imports: [
    Alert,
    ControlError,
    FormGrid,
    FormSpan,
    MatButtonModule,
    MatCheckboxModule,
    MatDatepickerModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatSelectModule,
    ReactiveFormsModule,
    TranslocoPipe,
  ],
  providers: [provideDates()],
  template: `
    <div [formGroup]="form">
      <app-form-grid>
        <mat-form-field span="s">
          <mat-label>{{ 'agenda.slots.from' | transloco }}</mat-label>
          <input
            matInput
            formControlName="from"
            autocomplete="off"
            inputmode="numeric"
            required
            [matDatepicker]="picker"
            (keydown.enter)="enter($event)"
          />
          <mat-datepicker-toggle matIconSuffix [for]="picker" />
          <mat-datepicker #picker />
          <mat-hint>{{ 'forms.dateHint' | transloco }}</mat-hint>
          <mat-error><app-control-error [control]="form.controls.from" /></mat-error>
        </mat-form-field>
        <mat-form-field span="s">
          <mat-label>{{ 'agenda.slots.band' | transloco }}</mat-label>
          <mat-select formControlName="band">
            @for (band of bands; track band) {
              <mat-option [value]="band">{{ 'agenda.slots.bands.' + band | transloco }}</mat-option>
            }
          </mat-select>
        </mat-form-field>
        <mat-checkbox span="m" formControlName="anyone">
          {{ 'agenda.slots.anyone' | transloco }}
        </mat-checkbox>
      </app-form-grid>
      <button
        mat-stroked-button
        class="slots__search"
        type="button"
        disabledInteractive
        [disabled]="searching()"
        (click)="search()"
      >
        <mat-icon svgIcon="search" />
        {{ 'agenda.slots.search' | transloco }}
      </button>
    </div>

    <p class="slots__summary" role="status">
      @if (searching()) {
        {{ 'agenda.slots.searching' | transloco }}
      } @else if (durationMinutes() === null) {
        {{ 'agenda.slots.needsDuration' | transloco }}
      } @else if (shown(); as found) {
        @switch (found.total) {
          @case (0) {
            {{ 'agenda.slots.none' | transloco: { until: until() } }}
          }
          @case (1) {
            {{ 'agenda.slots.one' | transloco: { until: until() } }}
          }
          @default {
            {{ 'agenda.slots.many' | transloco: { count: found.total, until: until() } }}
          }
        }
      }
    </p>
    <app-alert kind="error">
      @if (failed()) {
        {{ 'agenda.slots.error' | transloco }}
      }
    </app-alert>

    @for (day of days(); track day.date) {
      <h4 class="slots__day" [id]="'slots-' + day.date">{{ day.text }}</h4>
      <ul class="slots__list" [attr.aria-labelledby]="'slots-' + day.date">
        @for (option of day.options; track option.key) {
          <li>
            <button
              mat-stroked-button
              type="button"
              [class.slots__option--chosen]="option.key === chosenKey()"
              [attr.aria-pressed]="option.key === chosenKey()"
              [attr.data-slot]="option.key"
              (click)="pick(option.slot)"
            >
              @if (option.key === chosenKey()) {
                <mat-icon svgIcon="check-circle" />
              }
              @switch (option.pass) {
                @case (1) {
                  {{ 'timeGrid.firstPass' | transloco: { time: option.time } }}
                }
                @case (2) {
                  {{ 'timeGrid.secondPass' | transloco: { time: option.time } }}
                }
                @default {
                  {{ option.time }}
                }
              }
              @if (option.practitioner; as name) {
                · {{ name }}
              }
            </button>
          </li>
        }
      </ul>
    }
    @if (hasMore()) {
      <button mat-button type="button" [disabled]="searching()" (click)="more()">
        {{ 'agenda.slots.more' | transloco }}
      </button>
    }
  `,
  styles: `
    :host {
      display: block;
    }

    .slots__search {
      margin-block-start: var(--ds-space-4);
    }

    .slots__summary {
      margin-block: var(--ds-space-4) var(--ds-space-2);
      color: var(--ds-color-text-secondary);
      font: var(--ds-font-body);
    }

    .slots__day {
      margin: var(--ds-space-4) 0 var(--ds-space-2);
      font: var(--ds-font-label);
    }

    .slots__list {
      display: flex;
      flex-wrap: wrap;
      gap: var(--ds-space-2);
      margin: 0;
      padding: 0;
      list-style: none;
    }

    .slots__option--chosen {
      background: var(--ds-color-primary-subtle);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SlotFinder implements OnInit {
  private readonly api = inject(Api);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);

  readonly timeZone = input.required<string>();
  /** The day the search starts from, until another is chosen. */
  readonly startsOn = input.required<string>();
  readonly practitioners = input.required<readonly PractitionerDetails[]>();
  /** What the form asks for; no duration while it is not a valid one. */
  readonly durationMinutes = input.required<number | null>();
  readonly practitionerRoleId = input.required<string | null>();
  readonly locationId = input.required<string | null>();
  /** When the appointment of the form starts, to mark its slot. */
  readonly start = input.required<number | null>();
  readonly picked = output<AvailableSlot>();
  /** Searching without a valid duration: the form goes to its field, which is not here. */
  readonly durationMissing = output<void>();

  protected readonly bands = BANDS;
  protected readonly form = new FormGroup({
    from: new FormControl<Date | null>(null, { validators: Validators.required }),
    band: new FormControl<Band>('ANY', { nonNullable: true }),
    anyone: new FormControl(false, { nonNullable: true }),
  });
  private readonly values = toSignal(
    this.form.valueChanges.pipe(
      startWith(null),
      map(() => this.form.getRawValue()),
    ),
    { requireSync: true },
  );

  protected readonly searching = signal(false);
  protected readonly failed = signal(false);
  private readonly found = signal<Found | null>(null);
  /** Counts the searches: only the latest one may show its slots. */
  private searches = 0;

  private readonly criteria = computed<Criteria | null>(() => {
    const { from, band, anyone } = this.values();
    const durationMinutes = this.durationMinutes();
    return from === null || durationMinutes === null
      ? null
      : {
          from: toIsoDate(from),
          band,
          durationMinutes,
          practitionerRoleId: anyone ? null : this.practitionerRoleId(),
          locationId: this.locationId(),
        };
  });
  /** The slots found, while they answer what the form asks for now. */
  protected readonly shown = computed(() => {
    const found = this.found();
    return found && same(found.criteria, this.criteria()) ? found : null;
  });
  protected readonly until = computed(() => {
    const from = this.shown()?.criteria.from;
    return from === undefined ? '' : periodText([addDays(from, SEARCH_DAYS - 1)]);
  });
  protected readonly hasMore = computed(() => {
    const found = this.shown();
    return (
      found !== null && found.slots.length < found.total && found.pages * PAGE_SIZE < found.total
    );
  });
  protected readonly chosenKey = computed(() => {
    const start = this.start();
    return start === null ? null : keyOf(start, this.practitionerRoleId());
  });

  protected readonly days = computed(() => {
    const found = this.shown();
    const timeZone = this.timeZone();
    const names = new Map(this.practitioners().map(({ id, displayName }) => [id, displayName]));
    const days = new Map<string, SlotOption[]>();
    const option = (slot: AvailableSlot, start: number, date: string): SlotOption => {
      const { minutes, pass } = clockOf(zonedDay(date, timeZone), start);
      return {
        slot,
        key: keyOf(start, slot.practitionerRoleId),
        time: clockText(minutes),
        pass,
        practitioner:
          found?.criteria.practitionerRoleId === null
            ? (names.get(slot.practitionerRoleId) ?? null)
            : null,
      };
    };
    for (const slot of found?.slots ?? []) {
      const start = Date.parse(slot.startsAt ?? '');
      const date = dateIn(start, timeZone);
      days.set(date, [...(days.get(date) ?? []), option(slot, start, date)]);
    }
    return [...days].map(([date, options]) => ({ date, text: periodText([date]), options }));
  });

  ngOnInit(): void {
    this.form.controls.from.setValue(fromIsoDate(this.startsOn()));
  }

  protected enter(event: Event): void {
    event.preventDefault();
    void this.search();
  }

  protected async search(): Promise<void> {
    if (this.searching()) {
      return;
    }
    if (this.durationMinutes() === null) {
      this.durationMissing.emit();
      return;
    }
    this.form.markAllAsTouched();
    if (this.form.invalid) {
      focusFirstInvalid(this.form, this.host.nativeElement);
      return;
    }
    if (this.practitionerRoleId() === null) {
      // Said on screen, and choosing one of the slots does not turn it into another search.
      this.form.controls.anyone.setValue(true);
    }
    const criteria = this.criteria();
    if (criteria) {
      this.found.set(null);
      await this.read(criteria, null);
    }
  }

  protected async more(): Promise<void> {
    const found = this.shown();
    if (!found) {
      return;
    }
    const known = new Set(this.days().flatMap(({ options }) => options.map(({ key }) => key)));
    await this.read(found.criteria, found);
    const next = this.days()
      .flatMap(({ options }) => options)
      .find(({ key }) => !known.has(key));
    if (next) {
      // The button may be gone, and the focus with it: it goes on with the first new slot.
      afterNextRender(
        () =>
          this.host.nativeElement.querySelector<HTMLElement>(`[data-slot="${next.key}"]`)?.focus(),
        { injector: this.injector },
      );
    }
  }

  protected pick(slot: AvailableSlot): void {
    this.picked.emit(slot);
  }

  private async read(criteria: Criteria, before: Found | null): Promise<void> {
    const search = ++this.searches;
    this.searching.set(true);
    this.failed.set(false);
    const { from, band, ...rest } = criteria;
    const pages = before?.pages ?? 0;
    try {
      const { content, page } = await this.api.invoke(searchAvailableSlots, {
        ...rest,
        from,
        to: addDays(from, SEARCH_DAYS - 1),
        band: band === 'ANY' ? null : band,
        page: pages,
        size: PAGE_SIZE,
      });
      if (search === this.searches) {
        // Someone may take a slot between two pages, and then one of them comes twice.
        const slots = new Map(
          [...(before?.slots ?? []), ...(content ?? [])].map((slot) => [
            keyOf(Date.parse(slot.startsAt ?? ''), slot.practitionerRoleId),
            slot,
          ]),
        );
        this.found.set({
          criteria,
          slots: [...slots.values()],
          total: page?.totalElements ?? 0,
          pages: pages + 1,
        });
      }
    } catch {
      if (search === this.searches) {
        this.failed.set(true);
      }
    } finally {
      if (search === this.searches) {
        this.searching.set(false);
      }
    }
  }
}

function same(a: Criteria, b: Criteria | null): boolean {
  return JSON.stringify(a) === JSON.stringify(b);
}
