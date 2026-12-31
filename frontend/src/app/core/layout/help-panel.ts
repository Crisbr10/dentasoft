import { DOCUMENT, NgComponentOutlet } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  InjectionToken,
  Type,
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
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';
import { TranslocoPipe } from '@jsverse/transloco';

import { MAIN_GUIDES } from '../../../../generated/guide/main';
import { HelpPanelNotice, PanelDownloadState, failedDownload } from './help-panel-notice';

/** The id of the panel, which the button of the top bar controls. */
export const HELP_PANEL_ID = 'shell-help';

/** What the panel needs from the Help, as tokens so that a test can invent it. */
export const HELP_PANEL_GUIDES = new InjectionToken<Readonly<Record<string, string>>>(
  'HELP_PANEL_GUIDES',
  { factory: () => MAIN_GUIDES },
);
export const HELP_PANEL_CONTENT = new InjectionToken<() => Promise<Type<unknown>>>(
  'HELP_PANEL_CONTENT',
  {
    factory: () => () =>
      import('../../features/help/help-panel-content').then((m) => m.HelpPanelContent),
  },
);

/**
 * The Help beside the screen (docs/guia/diseno.md). It is one `<dialog>`, in two ways: with room it
 * is one more column and the screen is still used as usual; without it (`modal`) it goes over the
 * screen, and the browser keeps the focus inside and everything else out of reach, also for a
 * screen reader. Going from one to the other, as when a tablet is turned, touches nothing else: the
 * screen is not created again.
 *
 * What it shows is downloaded the first time it opens.
 */
@Component({
  selector: 'app-help-panel',
  imports: [
    HelpPanelNotice,
    MatButtonModule,
    MatIconModule,
    MatTooltipModule,
    NgComponentOutlet,
    TranslocoPipe,
  ],
  templateUrl: './help-panel.html',
  styleUrl: './help-panel.scss',
  host: {
    '(keydown.escape)': 'escape($event)',
    '(pointerdown)': 'press($event)',
    '(click)': 'release($event)',
  },
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HelpPanel {
  readonly open = input.required<boolean>();
  readonly modal = input.required<boolean>();
  /** The route of the screen, such as `/pacientes/:id`. */
  readonly screen = input.required<string>();
  /** The user wants to close it. */
  readonly closing = output<void>();
  /** It has closed, and whoever opened it gets the focus back. */
  readonly closed = output<void>();

  private readonly guides = inject(HELP_PANEL_GUIDES);
  private readonly download = inject(HELP_PANEL_CONTENT);
  private readonly document = inject(DOCUMENT);
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');
  private readonly title = viewChild<ElementRef<HTMLElement>>('title');
  private readonly body = viewChild<ElementRef<HTMLElement>>('body');

  protected readonly id = HELP_PANEL_ID;
  protected readonly slug = computed(() => this.guides[this.screen()] ?? null);
  protected readonly state = signal<PanelDownloadState>('loading');
  protected readonly content = signal<Type<unknown> | null>(null);
  protected readonly inputs = computed(() => ({ slug: this.slug(), screen: this.screen() }));

  private shown: 'beside' | 'over' | null = null;
  /** The field someone was in when the panel came over the screen: they get back to it. */
  private interrupted: HTMLElement | null = null;
  private pressedOutside = false;

  constructor() {
    effect(() => {
      if (this.open()) {
        untracked(() => void this.load());
      }
    });
    afterRenderEffect(() => {
      const mode = this.open() ? (this.modal() ? 'over' : 'beside') : null;
      untracked(() => this.show(mode));
    });
  }

  protected async load(retry = false): Promise<void> {
    if (this.content()) {
      return;
    }
    this.state.set('loading');
    try {
      this.content.set(await this.download());
      this.state.set('ready');
    } catch {
      this.state.set(await failedDownload(retry));
    }
  }

  private show(mode: 'beside' | 'over' | null): void {
    if (mode === this.shown) {
      return;
    }
    const before = this.shown;
    this.shown = mode;
    const dialog = this.dialog().nativeElement;
    const active = this.document.activeElement as HTMLElement | null;
    const inside = dialog.contains(active);
    const scrolled = this.body()?.nativeElement.scrollTop ?? 0;
    // A dialog changes from one way to the other only by closing it; nobody gets to see it closed.
    if (dialog.open) {
      dialog.close();
    }
    if (mode === null) {
      if (!this.resume()) {
        this.closed.emit();
      }
      return;
    }
    if (mode === 'over') {
      dialog.showModal();
    } else {
      dialog.show();
    }
    const body = this.body()?.nativeElement;
    if (body) {
      body.scrollTop = scrolled;
    }
    // With room again, they get back to what they were doing, wherever the focus is by now.
    if (before === 'over' && this.resume()) {
      return;
    }
    if (before !== null && inside) {
      active?.focus();
      return;
    }
    if (before !== null && mode === 'over' && active !== this.document.body) {
      this.interrupted = active;
    }
    this.title()?.nativeElement.focus();
  }

  /** Back to the field the panel came over, if it is still there. */
  private resume(): boolean {
    const field = this.interrupted;
    this.interrupted = null;
    field?.focus();
    return field !== null && this.document.activeElement === field;
  }

  /** Escape, or the gesture to go back, with the panel over the screen. */
  protected cancel(event: Event): void {
    event.preventDefault();
    this.closing.emit();
  }

  /** Escape with the panel beside the screen: only from inside it. Over it, `cancel` tells. */
  protected escape(event: Event): void {
    if (!this.modal() && !event.defaultPrevented) {
      event.preventDefault();
      this.closing.emit();
    }
  }

  protected press(event: PointerEvent): void {
    this.pressedOutside = this.isOutside(event);
  }

  /**
   * Both ends of the click outside: selecting text and letting go there does not close it. It waits
   * for the click: closed any earlier, a tap would go on to the screen behind.
   */
  protected release(event: MouseEvent): void {
    if (this.pressedOutside && this.isOutside(event)) {
      this.closing.emit();
    }
    this.pressedOutside = false;
  }

  private isOutside(event: MouseEvent): boolean {
    const { left, right, top, bottom } = this.dialog().nativeElement.getBoundingClientRect();
    const { clientX: x, clientY: y } = event;
    return this.modal() && (x < left || x > right || y < top || y > bottom);
  }
}
