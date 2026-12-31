import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  computed,
  inject,
  input,
  signal,
  viewChild,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import {
  MatAutocompleteModule,
  MatAutocompleteSelectedEvent,
  MatAutocompleteTrigger,
} from '@angular/material/autocomplete';
import { MatIconModule } from '@angular/material/icon';
import { Router } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import {
  SEARCH_SHORTCUT_KEYS,
  isApplePlatform,
  isSearchShortcut,
} from '../../core/search/search-shortcut';
import { GUIDE, allPages } from './guide';
import { HelpDownload } from './help-download';
import { GuideIndex, buildIndex, searchGuide } from './help-search-index';

let nextId = 0;

/** The option that tries again, among the ones that are guides. */
const RETRY = Symbol('retry');

/**
 * The search of the Help: it answers while someone types, and Ctrl+K (⌘K on a Mac) jumps to it. It
 * looks in an index downloaded the first time it is used, so what is typed is never sent anywhere
 * nor written in the address.
 */
@Component({
  selector: 'app-help-search',
  imports: [MatAutocompleteModule, MatIconModule, ReactiveFormsModule, TranslocoPipe],
  templateUrl: './help-search.html',
  styleUrl: './help-search.scss',
  host: { '(document:keydown)': 'onShortcut($event)' },
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HelpSearch {
  private readonly guide = inject(GUIDE);
  private readonly router = inject(Router);
  private readonly download = inject(HelpDownload);
  private readonly field = viewChild.required<ElementRef<HTMLInputElement>>('field');
  private readonly trigger = viewChild.required(MatAutocompleteTrigger);

  /** The one of the home, which is the main thing there. */
  readonly large = input(false);

  protected readonly control = new FormControl<string | symbol>('', { nonNullable: true });
  private readonly value = toSignal(this.control.valueChanges, { initialValue: '' });
  protected readonly typed = computed(() => {
    const value = this.value();
    return typeof value === 'string' ? value.trim() : '';
  });
  private readonly index = signal<GuideIndex | null>(null);
  protected readonly state = signal<'idle' | 'loading' | 'ready' | 'failed'>('idle');
  protected readonly matches = computed(() => searchGuide(this.index() ?? [], this.typed()));

  protected readonly retryOption = RETRY;
  protected readonly hintId = `help-search-hint-${nextId++}`;
  protected readonly shortcutKey = isApplePlatform()
    ? 'layout.search.shortcutMeta'
    : 'layout.search.shortcutCtrl';
  protected readonly shortcutKeys = SEARCH_SHORTCUT_KEYS;

  /** Downloads the index once: when the field gets the focus, before the first letter. */
  protected async prepare(retry = false): Promise<void> {
    if (this.state() === 'loading' || this.state() === 'ready' || (this.failed() && !retry)) {
      return;
    }
    this.state.set('loading');
    try {
      const entries = await (retry
        ? this.download.again(this.guide.loadSearch)
        : this.guide.loadSearch());
      this.index.set(buildIndex(allPages(this.guide), entries));
      this.state.set('ready');
    } catch {
      this.state.set('failed');
    }
  }

  private failed(): boolean {
    return this.state() === 'failed';
  }

  /** What is typed stays in the field when «Reintentar» is chosen. */
  protected readonly display = (value: unknown): string =>
    typeof value === 'string' ? value : this.lastTyped;
  private lastTyped = '';

  protected onInput(): void {
    this.lastTyped = this.field().nativeElement.value;
  }

  protected async choose(event: MatAutocompleteSelectedEvent): Promise<void> {
    const value = event.option.value as unknown;
    if (value === RETRY) {
      this.control.setValue(this.lastTyped);
      await this.prepare(true);
      this.trigger().openPanel();
      return;
    }
    this.control.setValue('');
    this.lastTyped = '';
    this.field().nativeElement.blur();
    await this.router.navigate(['/ayuda', value]);
  }

  protected onShortcut(event: KeyboardEvent): void {
    if (isSearchShortcut(event)) {
      // Browsers use Ctrl+K for their own search bar.
      event.preventDefault();
      const input = this.field().nativeElement;
      input.focus();
      input.select();
    }
  }
}
