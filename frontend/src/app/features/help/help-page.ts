import { DOCUMENT, DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  Injector,
  afterNextRender,
  computed,
  effect,
  inject,
  signal,
  untracked,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { HelpFrame } from '../../shared/layout/help-frame';
import { HelpLayout } from '../../shared/layout/help-layout';
import { PageHeader } from '../../shared/layout/page-header';
import { LoadState } from '../../shared/state/load-state';
import { TabState } from '../../shared/state/tab-state';
import { GUIDE, allPages } from './guide';
import { GuideBlocks } from './guide-blocks';
import { GuidePage } from './guide-model';
import { GuideText } from './guide-text';
import { HelpDownload } from './help-download';
import { HelpMenu } from './help-menu';
import { HelpMenuDialog } from './help-menu-dialog';
import { HelpSearch } from './help-search';
import { helpTitle } from './help-title';

/** How long to wait for the captures before printing: better without one than never. */
const PRINT_WAIT_MS = 5000;

/** A guide of the Help, with the menu of all of them and what is on the page. */
@Component({
  selector: 'app-help-page',
  imports: [
    DatePipe,
    GuideBlocks,
    GuideText,
    HelpFrame,
    HelpLayout,
    HelpMenu,
    HelpSearch,
    MatButtonModule,
    MatIconModule,
    PageHeader,
    RouterLink,
    TabState,
    TranslocoPipe,
  ],
  templateUrl: './help-page.html',
  styleUrl: './help-page.scss',
  host: { '(window:beforeprint)': 'beforePrint()', '(window:afterprint)': 'afterPrint()' },
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HelpPage {
  private readonly guide = inject(GUIDE);
  private readonly download = inject(HelpDownload);
  private readonly dialog = inject(MatDialog);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly document = inject(DOCUMENT);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private readonly route = inject(ActivatedRoute);
  private readonly params = toSignal(this.route.paramMap, { requireSync: true });
  private readonly fragment = toSignal(this.route.fragment, { requireSync: true });

  private readonly slug = computed(() => this.params().get('guia') ?? '');
  private readonly pages = allPages(this.guide);
  private readonly place = computed(() => this.pages.findIndex(({ slug }) => slug === this.slug()));

  /** What is known of the guide before it is downloaded; undefined if there is no such guide. */
  protected readonly summary = computed(() =>
    this.pages.at(this.place() === -1 ? Infinity : this.place()),
  );
  protected readonly section = computed(() =>
    this.guide.sections.find(({ title }) => title === this.summary()?.section),
  );
  protected readonly previous = computed(() =>
    this.place() > 0 ? this.pages[this.place() - 1] : undefined,
  );
  protected readonly next = computed(() =>
    this.place() === -1 ? undefined : this.pages[this.place() + 1],
  );

  protected readonly page = signal<GuidePage | null>(null);
  protected readonly state = signal<LoadState>('loading');
  protected readonly headings = computed(() =>
    (this.page()?.blocks ?? []).flatMap((block) =>
      block.kind === 'heading' && block.level === 2 ? [block] : [],
    ),
  );
  /** The guides opened so far: the answer of an earlier one is dropped. */
  private turn = 0;
  private closedForPrint: HTMLDetailsElement[] = [];

  constructor() {
    helpTitle(() => this.summary()?.title ?? null);
    effect(() => {
      this.slug();
      untracked(() => void this.load());
    });
    effect(() => {
      const fragment = this.fragment();
      if (fragment && untracked(this.state) === 'ready') {
        this.goTo(fragment);
      }
    });
  }

  protected async load(retry = false): Promise<void> {
    const turn = ++this.turn;
    const slug = this.slug();
    // Coming from another guide: the reader is taken to the start of this one.
    const moved = this.page() !== null;
    this.page.set(null);
    if (!this.summary()) {
      this.state.set('notFound');
      return;
    }
    this.state.set('loading');
    const fetchPage = this.guide.pages[slug];
    try {
      const page = await (retry ? this.download.again(fetchPage) : fetchPage());
      if (turn === this.turn) {
        this.page.set(page);
        this.state.set('ready');
        this.settle(moved);
      }
    } catch {
      if (turn === this.turn) {
        this.state.set('failed');
      }
    }
  }

  /** Once the guide is drawn: to the heading of the address or, after another guide, to its start. */
  private settle(moved: boolean): void {
    const fragment = this.fragment();
    const back = this.router.lastSuccessfulNavigation()?.trigger === 'popstate';
    afterNextRender(
      () => {
        if (fragment) {
          this.goTo(fragment);
        } else if (moved) {
          this.host.querySelector<HTMLElement>('main')?.focus({ preventScroll: true });
          if (!back) {
            this.document.defaultView?.scrollTo(0, 0);
          }
        }
      },
      { injector: this.injector },
    );
  }

  private goTo(id: string): void {
    const heading = this.document.getElementById(id);
    if (heading && this.host.contains(heading)) {
      heading.scrollIntoView();
      heading.focus({ preventScroll: true });
    }
  }

  protected openMenu(): void {
    this.dialog.open(HelpMenuDialog);
  }

  /** Waits for the captures nobody has scrolled to yet, which would be blank on the paper. */
  protected async print(): Promise<void> {
    const captures = [...this.host.querySelectorAll('img')];
    captures.forEach((image) => (image.loading = 'eager'));
    await Promise.race([
      Promise.allSettled(captures.map((image) => image.decode())),
      new Promise((resolve) => setTimeout(resolve, PRINT_WAIT_MS)),
    ]);
    this.document.defaultView?.print();
  }

  /** What is folded could not be read on the paper. */
  protected beforePrint(): void {
    this.closedForPrint = [
      ...this.host.querySelectorAll<HTMLDetailsElement>('details:not([open])'),
    ];
    this.closedForPrint.forEach((item) => (item.open = true));
  }

  protected afterPrint(): void {
    this.closedForPrint.forEach((item) => (item.open = false));
    this.closedForPrint = [];
  }
}
