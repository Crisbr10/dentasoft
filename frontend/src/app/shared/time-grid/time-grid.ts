import { LiveAnnouncer } from '@angular/cdk/a11y';
import { CdkDrag, CdkDragEnd, CdkDragMove } from '@angular/cdk/drag-drop';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  Injector,
  Renderer2,
  afterNextRender,
  afterRenderEffect,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { TranslocoPipe, TranslocoService } from '@jsverse/transloco';

import { inLanes } from './lanes';
import { ClockTime, TimeAxis, clockOf, clockText } from './time-axis';
import { MINUTE, WallRange, ZonedDay, zonedDay } from './zoned-day';

/** A column: one day of a person, a room or anything else. */
export interface TimeGridColumn {
  readonly id: string;
  /** Its heading, already translated. */
  readonly name: string;
  /** The day it shows, `yyyy-mm-dd`. */
  readonly date: string;
  /** `#RRGGBB` of the dot next to the name. */
  readonly color?: string;
}

/** Something with a beginning and an end in one of the columns. */
export interface TimeGridItem {
  readonly id: string;
  readonly columnId: string;
  readonly start: Date;
  readonly end: Date;
  readonly title: string;
  /** Second line. It also says what a colour or a dimmed item means: never the look alone. */
  readonly detail?: string;
  /** Colour of the strip at its side: `#RRGGBB`, or a token as `var(--ds-color-info)`. */
  readonly color?: string;
  /** Drawn with less weight. */
  readonly dimmed?: boolean;
  /** Stays where it is, also when the grid lets items move. */
  readonly fixed?: boolean;
}

/** Where the user wants an item. It keeps its real duration, also across a clock change. */
export interface TimeGridMove {
  readonly id: string;
  readonly columnId: string;
  readonly start: Date;
  readonly end: Date;
}

interface Column extends TimeGridColumn {
  readonly day: ZonedDay;
  readonly missing: WallRange | null;
}

/** An item in its column, from one position of the axis to another. */
interface Placed {
  readonly item: TimeGridItem;
  readonly column: Column;
  readonly from: number;
  readonly to: number;
}

/** Where the item being moved would land. */
interface Target {
  readonly placed: Placed;
  readonly column: Column;
  readonly position: number;
  readonly by: 'pointer' | 'keyboard';
}

/** Height of a minute. */
const MINUTE_PX = 2;
/** The shortest an item is drawn: 24 px, the minimum target size (WCAG 2.2, 2.5.8). */
const MIN_DRAWN_MINUTES = 12;
const HOUR = 60;
/** How long a finger rests on an item to pick it up; before that, moving it scrolls. */
const TOUCH_DELAY_MS = 350;
/** How far a finger may move and still be resting; the CDK uses the same distance. */
const TOUCH_SLOP_PX = 5;
/** Dragging this close to an edge scrolls, faster the closer it gets. */
const SCROLL_EDGE_PX = 48;
const SCROLL_PX_PER_SECOND = 900;

/**
 * A day or week grid: hours down, columns across, and items that can be moved to another time and
 * another column with the mouse, a finger or the keyboard (ADR 0041). It knows nothing about what
 * the items are and calls no API: it says which item the user wants to move and where (`moved`),
 * and it always draws the items it is given. So the screen that uses it moves them at once, or
 * leaves them, and explains any error.
 *
 * - **Time**: columns are days of `timeZone`, never of the browser, with their clock changes
 *   (`TimeAxis`). The hours shown grow to fit every item, so none is ever hidden.
 * - **Keyboard**: one tab stop. Arrows go from item to item, Enter opens one and Space picks it up;
 *   then arrows move it (Shift, a whole hour), Enter or Space drops it and Escape leaves it where
 *   it was. Each step is announced.
 * - **Touch**: moving the finger scrolls; resting it on an item picks it up.
 * - The screen must also offer moving with a plain form (WCAG 2.2, 2.5.7).
 */
@Component({
  selector: 'app-time-grid',
  imports: [CdkDrag, TranslocoPipe],
  template: `
    <div
      #scroller
      class="time-grid"
      role="region"
      [attr.aria-label]="label()"
      [tabindex]="placed().length === 0 ? 0 : -1"
      [class.time-grid--dragging]="target()?.by === 'pointer'"
      [style.--time-grid-columns]="columns().length"
    >
      <div #head class="time-grid__head">
        <span #corner class="time-grid__corner"></span>
        @for (column of days(); track column.id) {
          <div class="time-grid__name" [id]="headingId(column)">
            @if (column.color) {
              <span class="time-grid__dot" [style.background-color]="column.color"></span>
            }
            <span class="time-grid__text">{{ column.name }}</span>
          </div>
        }
      </div>
      <div
        #body
        class="time-grid__body"
        role="application"
        [attr.aria-label]="label()"
        [attr.aria-describedby]="helpId"
        [style.block-size.px]="(range().to - range().from) * minutePx"
        [style.--time-grid-hour.px]="60 * minutePx"
      >
        <div class="time-grid__hours" aria-hidden="true">
          @for (hour of hours(); track hour.position) {
            <span class="time-grid__hour" [style.inset-block-start.px]="top(hour.position)">{{
              clock(hour.time)
            }}</span>
          }
        </div>
        @for (group of groups(); track group.column.id) {
          <ul class="time-grid__column" [attr.aria-labelledby]="headingId(group.column)">
            @if (group.column.missing; as missing) {
              <li
                class="time-grid__missing"
                aria-hidden="true"
                [style.inset-block-start.px]="top(missing.from)"
                [style.block-size.px]="(missing.to - missing.from) * minutePx"
              ></li>
            }
            @for (entry of group.items; track entry.value.placed.item.id) {
              @let placed = entry.value.placed;
              @let item = placed.item;
              <li
                class="time-grid__slot"
                [style.inset-block-start.px]="top(entry.value.from)"
                [style.block-size.px]="(entry.value.to - entry.value.from) * minutePx"
                [style.inset-inline-start.%]="(100 / entry.lanes) * entry.lane"
                [style.inline-size.%]="100 / entry.lanes"
              >
                <button
                  type="button"
                  class="time-grid__item"
                  cdkDrag
                  [cdkDragDisabled]="!canMove(item)"
                  [cdkDragStartDelay]="dragDelay"
                  [attr.data-item]="item.id"
                  [tabindex]="item.id === tabStop() ? 0 : -1"
                  [class.time-grid__item--movable]="canMove(item)"
                  [class.time-grid__item--dimmed]="item.dimmed"
                  [class.time-grid__item--held]="item.id === heldId()"
                  [style.border-inline-start-color]="item.color"
                  (focus)="active.set(item.id)"
                  (blur)="leave(item)"
                  (click)="open(item)"
                  (keydown)="onKeydown($event, placed)"
                  (keyup)="onKeyup($event, item)"
                  (pointerdown)="press($event, item)"
                  (contextmenu)="onContextMenu($event)"
                  (cdkDragStarted)="dragStarted(placed)"
                  (cdkDragMoved)="dragMoved($event)"
                  (cdkDragEnded)="dragEnded($event)"
                >
                  <span class="time-grid__content">
                    <span class="time-grid__time">{{
                      timeText(placed.column.day, item.start)
                    }}</span>
                    &ngsp;<span>{{ item.title }}</span
                    >&ngsp;
                    @if (item.detail) {
                      <span class="time-grid__detail">{{ item.detail }}</span>&ngsp;
                    }
                    <span class="time-grid__spoken">{{
                      'timeGrid.until'
                        | transloco
                          : {
                              end: timeText(placed.column.day, item.end),
                              column: placed.column.name,
                            }
                    }}</span>
                  </span>
                </button>
              </li>
            }
            @if (target(); as target) {
              @if (target.column.id === group.column.id) {
                <li
                  class="time-grid__target"
                  aria-hidden="true"
                  [style.inset-block-start.px]="top(target.position)"
                  [style.block-size.px]="targetMinutes(target) * minutePx"
                >
                  <span class="time-grid__label"
                    >{{ targetTime(target) }} {{ target.placed.item.title }}</span
                  >
                </li>
              }
            }
          </ul>
        }
      </div>
    </div>
    <p class="time-grid__spoken" [id]="helpId">
      {{ (readonly() ? 'timeGrid.helpReadonly' : 'timeGrid.help') | transloco }}
    </p>
  `,
  styleUrl: './time-grid.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    '(document:pointerdown)': 'returnFocusTo.set(null)',
    '(document:focusin)': 'onDocumentFocus($event)',
    '(document:keydown.escape)': 'cancelDrag()',
  },
})
export class TimeGrid {
  private static count = 0;

  /** What the grid shows («Agenda del 12 de enero»), already translated. */
  readonly label = input.required<string>();
  /** The zone of the clinic (`Europe/Madrid`). */
  readonly timeZone = input.required<string>();
  readonly columns = input.required<readonly TimeGridColumn[]>();
  /** Items of a column that is not in `columns` are not drawn. */
  readonly items = input.required<readonly TimeGridItem[]>();
  /** The hours to show, as minutes from midnight on the clock; more if an item needs them. */
  readonly opensAt = input(8 * HOUR);
  readonly closesAt = input(20 * HOUR);
  /** Minutes between the times an item can be moved to. */
  readonly step = input(5);
  /** Nothing can be moved. */
  readonly readonly = input(false);

  /** The user wants to see an item: its id. */
  readonly opened = output<string>();
  /** The user wants an item somewhere else. */
  readonly moved = output<TimeGridMove>();

  protected readonly minutePx = MINUTE_PX;
  protected readonly dragDelay = { mouse: 0, touch: TOUCH_DELAY_MS };
  private readonly uid = `time-grid-${TimeGrid.count++}`;
  protected readonly helpId = `${this.uid}-help`;

  private readonly scroller = viewChild.required<ElementRef<HTMLElement>>('scroller');
  private readonly head = viewChild.required<ElementRef<HTMLElement>>('head');
  private readonly corner = viewChild.required<ElementRef<HTMLElement>>('corner');
  private readonly body = viewChild.required<ElementRef<HTMLElement>>('body');
  private readonly announcer = inject(LiveAnnouncer);
  private readonly transloco = inject(TranslocoService);
  private readonly injector = inject(Injector);

  protected readonly active = signal<string | null>(null);
  protected readonly target = signal<Target | null>(null);
  /** The item a finger has rested on long enough to drag it. */
  private readonly touched = signal<string | null>(null);
  protected readonly heldId = computed(() => this.target()?.placed.item.id ?? this.touched());
  /** The item to focus again if moving it to another column draws it anew. */
  protected readonly returnFocusTo = signal<string | null>(null);

  private readonly zonedDays = computed(() => {
    const zone = this.timeZone();
    const dates = new Set(this.columns().map(({ date }) => date));
    return new Map([...dates].map((date) => [date, zonedDay(date, zone)]));
  });
  private readonly axis = computed(() => new TimeAxis([...this.zonedDays().values()]));
  protected readonly days = computed<Column[]>(() =>
    this.columns().map((column) => {
      const day = this.zonedDays().get(column.date)!;
      return { ...column, day, missing: this.axis().missingIn(day) };
    }),
  );
  protected readonly placed = computed<Placed[]>(() => {
    const columns = new Map(this.days().map((column) => [column.id, column]));
    return this.items().flatMap((item) => {
      const column = columns.get(item.columnId);
      return column ? [this.place(item, column)] : [];
    });
  });
  protected readonly range = computed(() => {
    const axis = this.axis();
    const placed = this.placed();
    const from = Math.min(axis.positionOfWall(this.opensAt()), ...placed.map((item) => item.from));
    const to = Math.max(axis.positionOfWall(this.closesAt()), ...placed.map((item) => item.to));
    return {
      from: Math.floor(from / HOUR) * HOUR,
      to: Math.min(axis.length, Math.ceil(to / HOUR) * HOUR),
    };
  });
  protected readonly hours = computed(() => {
    const { from, to } = this.range();
    const hours: { position: number; time: ClockTime }[] = [];
    for (let position = from; position < to; position += HOUR) {
      hours.push({ position, time: this.axis().clockAt(position) });
    }
    return hours;
  });
  /** The items of each column in order of time, side by side where they overlap as drawn. */
  protected readonly groups = computed(() =>
    this.days().map((column) => ({
      column,
      items: inLanes(
        this.placed()
          .filter((placed) => placed.column === column)
          .map((placed) => this.drawn(placed)),
      ),
    })),
  );
  /** The only item the Tab key stops at. */
  protected readonly tabStop = computed(() => {
    const active = this.active();
    return this.placed().some(({ item }) => item.id === active)
      ? active
      : this.groups().find(({ items }) => items.length > 0)?.items[0].value.placed.item.id;
  });

  private pointer = { x: 0, y: 0 };
  /** How far below the top of the item it was picked up. */
  private grabbedAt = 0;
  private justDragged = false;
  private frame: number | null = null;
  private lastFrame = 0;
  private touch: { x: number; y: number; since: number } | null = null;
  private holdTimer: ReturnType<typeof setTimeout> | undefined;

  constructor() {
    const renderer = inject(Renderer2);
    const destroyRef = inject(DestroyRef);

    // Not a template listener: only an active one may stop the browser from scrolling.
    afterNextRender(() => {
      const body = this.body().nativeElement;
      const stops = [
        renderer.listen(body, 'touchmove', (event: TouchEvent) => this.onTouchMove(event), {
          passive: false,
        }),
        renderer.listen(body, 'touchend', () => this.release()),
        renderer.listen(body, 'touchcancel', () => this.release()),
      ];
      destroyRef.onDestroy(() => stops.forEach((stop) => stop()));
    });
    destroyRef.onDestroy(() => {
      this.stopScrolling();
      this.release();
    });

    // New data in the middle of a move: the item may be elsewhere by now, or gone.
    effect(() => {
      const placed = this.placed();
      const movable = !this.readonly();
      untracked(() => {
        const moving = this.target()?.placed;
        if (moving && !(movable && placed.some((other) => isSame(other, moving)))) {
          this.cancelMove();
        }
      });
    });

    afterRenderEffect(() => {
      this.placed();
      const id = this.returnFocusTo();
      const focused = document.activeElement;
      if (id !== null && (focused === null || focused === document.body)) {
        this.elementOf(id)?.focus();
      }
    });
  }

  /**
   * Takes the focus back to an item that is drawn anew, for the screen that puts it elsewhere. It
   * never takes it away from something else.
   */
  focusItem(id: string): void {
    this.active.set(id);
    this.returnFocusTo.set(id);
  }

  protected headingId(column: TimeGridColumn): string {
    return `${this.uid}-${column.id}`;
  }

  protected top(position: number): number {
    return (position - this.range().from) * MINUTE_PX;
  }

  protected canMove(item: TimeGridItem): boolean {
    return !this.readonly() && !item.fixed;
  }

  protected timeText(day: ZonedDay, instant: Date): string {
    return this.clock(clockOf(day, instant.getTime()));
  }

  protected targetTime({ column, position }: Target): string {
    return this.timeText(column.day, new Date(this.axis().instantAt(column.day, position)));
  }

  protected targetMinutes({ placed, column, position }: Target): number {
    const end = this.axis().instantAt(column.day, position) + durationOf(placed.item);
    return Math.max(MIN_DRAWN_MINUTES, this.axis().positionOf(column.day, end, 'end') - position);
  }

  protected open(item: TimeGridItem): void {
    // The browser fires a click when a dragged item is let go: it must not open it.
    if (this.justDragged) {
      return;
    }
    this.cancelMove();
    this.opened.emit(item.id);
  }

  // Keyboard

  protected onKeydown(event: KeyboardEvent, placed: Placed): void {
    const target = this.target();
    if (event.ctrlKey || event.altKey || event.metaKey || target?.by === 'pointer') {
      return;
    }
    if (target) {
      this.onMovingKey(event, target);
      return;
    }
    if (event.key === ' ' && this.canMove(placed.item)) {
      event.preventDefault();
      this.target.set({ placed, column: placed.column, position: placed.from, by: 'keyboard' });
      this.announce('pickedUp', { title: placed.item.title });
      return;
    }
    const next = this.neighbour(event.key, placed);
    // Without one, the browser scrolls as usual.
    if (next) {
      event.preventDefault();
      this.elementOf(next.item.id)?.focus();
    }
  }

  /** The Space key clicks when it goes up: picking an item up or dropping it is not a click. */
  protected onKeyup(event: KeyboardEvent, item: TimeGridItem): void {
    if (event.key === ' ' && this.canMove(item)) {
      event.preventDefault();
    }
  }

  private onMovingKey(event: KeyboardEvent, target: Target): void {
    const { column, position } = target;
    switch (event.key) {
      case 'Escape':
        this.cancelMove();
        break;
      case 'Enter':
      case ' ':
        // Held down, the key that picked the item up does not drop it.
        if (!event.repeat) {
          this.returnFocusTo.set(target.placed.item.id);
          this.drop(target);
        }
        break;
      case 'ArrowUp':
        this.moveTo(target, column, this.next(position, -1, event.shiftKey), -1);
        break;
      case 'ArrowDown':
        this.moveTo(target, column, this.next(position, 1, event.shiftKey), 1);
        break;
      case 'ArrowLeft':
      case 'ArrowRight': {
        const columns = this.days();
        const index = columns.findIndex(({ id }) => id === column.id);
        const beside = columns[index + (event.key === 'ArrowRight' ? 1 : -1)];
        this.moveTo(target, beside ?? column, position, 1);
        break;
      }
      default:
        return;
    }
    event.preventDefault();
  }

  /** The next time to move to, always a multiple of the step, or the same minute an hour away. */
  private next(position: number, direction: 1 | -1, wholeHour: boolean): number {
    const step = this.step();
    if (wholeHour) {
      return position + direction * HOUR;
    }
    return direction > 0
      ? (Math.floor(position / step) + 1) * step
      : (Math.ceil(position / step) - 1) * step;
  }

  private moveTo(target: Target, column: Column, position: number, direction: 1 | -1): void {
    const next: Target = {
      ...target,
      column,
      position: this.settle(target.placed.item, column, position, direction),
    };
    this.target.set(next);
    this.announce('at', { time: this.targetTime(next), column: column.name });
    afterNextRender(
      () => {
        const element = this.body().nativeElement.querySelector('.time-grid__target');
        element?.scrollIntoView({ block: 'nearest', inline: 'nearest' });
      },
      { injector: this.injector },
    );
  }

  /** The item a key goes to: along the column, or the closest in time of the next column with any. */
  private neighbour(key: string, { item, column, from }: Placed): Placed | undefined {
    const groups = this.groups();
    const index = groups.findIndex((group) => group.column.id === column.id);
    const own = groups[index].items.map(({ value }) => value.placed);
    const place = own.findIndex((other) => other.item.id === item.id);
    switch (key) {
      case 'ArrowDown':
        return own[place + 1];
      case 'ArrowUp':
        return own[place - 1];
      case 'Home':
        return own[0];
      case 'End':
        return own.at(-1);
      case 'ArrowLeft':
      case 'ArrowRight': {
        const beside =
          key === 'ArrowRight' ? groups.slice(index + 1) : groups.slice(0, index).reverse();
        return beside
          .find(({ items }) => items.length > 0)
          ?.items.map(({ value }) => value.placed)
          .reduce((a, b) => (Math.abs(b.from - from) < Math.abs(a.from - from) ? b : a));
      }
      default:
        return undefined;
    }
  }

  /** Leaving the item in the middle of a move, with Tab or with a click elsewhere, cancels it. */
  protected leave(item: TimeGridItem): void {
    const target = this.target();
    if (target?.by === 'keyboard' && target.placed.item.id === item.id) {
      this.cancelMove();
    }
  }

  protected onDocumentFocus(event: Event): void {
    if (!this.scroller().nativeElement.contains(event.target as Node)) {
      this.returnFocusTo.set(null);
    }
  }

  // Mouse and touch

  protected press(event: PointerEvent, item: TimeGridItem): void {
    const { top } = (event.currentTarget as HTMLElement).getBoundingClientRect();
    this.grabbedAt = event.clientY - top;
    this.release();
    if (event.pointerType === 'touch' && this.canMove(item)) {
      this.touch = { x: event.clientX, y: event.clientY, since: Date.now() };
      this.holdTimer = setTimeout(() => this.touched.set(item.id), TOUCH_DELAY_MS);
    }
  }

  /**
   * A finger that rested on an item drags it, so the browser must not scroll from its first move
   * on: the CDK stops it only once the item has moved some pixels, which is too late for Safari. A
   * finger that moves sooner is scrolling, and stays so.
   */
  private onTouchMove(event: TouchEvent): void {
    if (!this.touch) {
      return;
    }
    const { x, y, since } = this.touch;
    const finger = event.touches[0];
    if (Date.now() - since >= TOUCH_DELAY_MS) {
      if (event.cancelable) {
        event.preventDefault();
      }
    } else if (Math.abs(finger.clientX - x) + Math.abs(finger.clientY - y) >= TOUCH_SLOP_PX) {
      this.release();
    }
  }

  private release(): void {
    clearTimeout(this.holdTimer);
    this.touch = null;
    this.touched.set(null);
  }

  /** Resting a finger also opens the browser's menu on some tablets. */
  protected onContextMenu(event: Event): void {
    if (this.touch) {
      event.preventDefault();
    }
  }

  protected dragStarted(placed: Placed): void {
    this.cancelMove();
    this.target.set({ placed, column: placed.column, position: placed.from, by: 'pointer' });
  }

  protected dragMoved({ pointerPosition }: CdkDragMove): void {
    this.pointer = {
      x: pointerPosition.x - window.scrollX,
      y: pointerPosition.y - window.scrollY,
    };
    this.followPointer();
    if (this.target() && this.frame === null && this.scrollSpeed()) {
      this.lastFrame = performance.now();
      this.frame = requestAnimationFrame((now) => this.scrollFrame(now));
    }
  }

  protected dragEnded({ source }: CdkDragEnd): void {
    this.stopScrolling();
    this.release();
    this.justDragged = true;
    setTimeout(() => (this.justDragged = false));
    source.reset();
    const target = this.target();
    if (target?.by === 'pointer') {
      this.drop(target);
    }
  }

  /** Escape while dragging: the item stays where it was, wherever it is let go. */
  protected cancelDrag(): void {
    if (this.target()?.by === 'pointer') {
      this.stopScrolling();
      this.cancelMove();
    }
  }

  /** The time and the column under the pointer, read from what is on screen after any scroll. */
  private followPointer(): void {
    const target = this.target();
    if (target?.by !== 'pointer') {
      return;
    }
    const body = this.body().nativeElement;
    const columns = this.days();
    const right = [...body.querySelectorAll('.time-grid__column')].map(
      (element) => element.getBoundingClientRect().right,
    );
    const under = right.findIndex((edge) => this.pointer.x < edge);
    const column = columns[under < 0 ? columns.length - 1 : under];
    const top = this.pointer.y - this.grabbedAt - body.getBoundingClientRect().top;
    const step = this.step();
    const near = Math.round((this.range().from + top / MINUTE_PX) / step) * step;
    const position = this.settle(target.placed.item, column, near, 1);
    if (column.id !== target.column.id || position !== target.position) {
      this.target.set({ ...target, column, position });
    }
  }

  /** Pixels per second in each direction, or null away from the edges or with no more to scroll. */
  private scrollSpeed(): { x: number; y: number } | null {
    const element = this.scroller().nativeElement;
    const box = element.getBoundingClientRect();
    const x = edgeSpeed(
      this.pointer.x,
      Math.max(0, box.left + this.corner().nativeElement.offsetWidth),
      Math.min(window.innerWidth, box.right),
      element.scrollLeft,
      element.scrollWidth - element.clientWidth,
    );
    const y = edgeSpeed(
      this.pointer.y,
      Math.max(0, box.top + this.head().nativeElement.offsetHeight),
      Math.min(window.innerHeight, box.bottom),
      element.scrollTop,
      element.scrollHeight - element.clientHeight,
    );
    return x || y ? { x, y } : null;
  }

  private scrollFrame(now: number): void {
    this.frame = null;
    const speed = this.scrollSpeed();
    if (!speed || this.target()?.by !== 'pointer') {
      return;
    }
    // A frame that comes late does not jump more than a tenth of a second.
    const seconds = Math.min(100, Math.max(0, now - this.lastFrame)) / 1_000;
    this.lastFrame = now;
    const element = this.scroller().nativeElement;
    element.scrollLeft += atLeastOne(speed.x * seconds);
    element.scrollTop += atLeastOne(speed.y * seconds);
    this.followPointer();
    this.frame = requestAnimationFrame((next) => this.scrollFrame(next));
  }

  private stopScrolling(): void {
    if (this.frame !== null) {
      cancelAnimationFrame(this.frame);
      this.frame = null;
    }
  }

  // Any way of moving

  private drop(target: Target): void {
    this.target.set(null);
    const { item, column, from } = target.placed;
    if (target.column.id === column.id && target.position === from) {
      this.announce('unchanged', { title: item.title });
      return;
    }
    const start = this.axis().instantAt(target.column.day, target.position);
    this.announce('dropped', {
      title: item.title,
      time: this.targetTime(target),
      column: target.column.name,
    });
    this.moved.emit({
      id: item.id,
      columnId: target.column.id,
      start: new Date(start),
      end: new Date(start + durationOf(item)),
    });
  }

  private cancelMove(): void {
    const target = this.target();
    if (target) {
      this.target.set(null);
      this.announce('cancelled', { title: target.placed.item.title });
    }
  }

  /**
   * The closest place to `position` where the item fits: inside the hours shown, and never in an
   * hour the day does not have.
   */
  private settle(
    item: TimeGridItem,
    { day, missing }: Column,
    position: number,
    direction: 1 | -1,
  ): number {
    const axis = this.axis();
    const step = this.step();
    const { from, to } = this.range();
    const first = missing && missing.from <= from && from < missing.to ? missing.to : from;
    const lastStart = axis.positionOf(day, axis.instantAt(day, to) - durationOf(item));
    const last = Math.floor(lastStart / step) * step;
    const inside = Math.max(first, Math.min(last, position));
    if (!missing || inside < missing.from || inside >= missing.to) {
      return inside;
    }
    const before = missing.from - step;
    return (direction > 0 && missing.to <= last) || before < first ? missing.to : before;
  }

  private place(item: TimeGridItem, column: Column): Placed {
    const from = this.axis().positionOf(column.day, item.start.getTime());
    const to = this.axis().positionOf(column.day, item.end.getTime(), 'end');
    return { item, column, from, to: Math.max(from, to) };
  }

  /** What an item takes up on screen: never less than the minimum target size. */
  private drawn(placed: Placed): { placed: Placed; from: number; to: number } {
    const length = Math.max(MIN_DRAWN_MINUTES, placed.to - placed.from);
    const from = Math.min(placed.from, this.range().to - length);
    return { placed, from, to: from + length };
  }

  /** Called while drawing, never kept: the texts may arrive after the first time. */
  protected clock({ minutes, pass }: ClockTime): string {
    const time = clockText(minutes);
    if (pass === null) {
      return time;
    }
    return this.transloco.translate(pass === 1 ? 'timeGrid.firstPass' : 'timeGrid.secondPass', {
      time,
    });
  }

  private announce(key: string, params: Record<string, string>): void {
    void this.announcer.announce(
      this.transloco.translate(`timeGrid.announce.${key}`, params),
      'assertive',
    );
  }

  private elementOf(id: string): HTMLElement | undefined {
    return [...this.body().nativeElement.querySelectorAll<HTMLElement>('.time-grid__item')].find(
      (element) => element.dataset['item'] === id,
    );
  }
}

function durationOf(item: TimeGridItem): number {
  return Math.max(MINUTE, item.end.getTime() - item.start.getTime());
}

function isSame(a: Placed, b: Placed): boolean {
  return (
    a.item.id === b.item.id &&
    a.item.fixed === b.item.fixed &&
    a.column.id === b.column.id &&
    a.column.date === b.column.date &&
    a.from === b.from &&
    a.to === b.to
  );
}

/** How fast to scroll for a pointer near an edge, in pixels per second; zero with no more to see. */
function edgeSpeed(at: number, low: number, high: number, scrolled: number, limit: number): number {
  const nearLow = Math.min(1, (low + SCROLL_EDGE_PX - at) / SCROLL_EDGE_PX);
  if (nearLow > 0 && scrolled > 0) {
    return -nearLow * SCROLL_PX_PER_SECOND;
  }
  const nearHigh = Math.min(1, (at - high + SCROLL_EDGE_PX) / SCROLL_EDGE_PX);
  return nearHigh > 0 && scrolled < limit - 1 ? nearHigh * SCROLL_PX_PER_SECOND : 0;
}

/** Whole pixels, and at least one: some browsers drop the fractions of a scroll position. */
function atLeastOne(pixels: number): number {
  return Math.sign(pixels) * Math.max(Math.sign(Math.abs(pixels)), Math.round(Math.abs(pixels)));
}
