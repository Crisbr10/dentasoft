import {
  ChangeDetectionStrategy,
  Component,
  computed,
  effect,
  inject,
  input,
  signal,
  untracked,
} from '@angular/core';
import { RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import {
  HelpPanelNotice,
  PanelDownloadState,
  failedDownload,
} from '../../core/layout/help-panel-notice';
import { GUIDE, allPages } from './guide';
import { GuideBlocks } from './guide-blocks';
import { GuideBlock, GuidePage } from './guide-model';
import { GUIDE_LINKS_TARGET } from './guide-text';

/** The heading of the steps: the conversion checks that a main guide has it (convert.mjs). */
const STEPS = 'pasos';
/** How many other guides it proposes. */
const MORE = 4;

/**
 * What the panel of the shell shows (docs/guia/diseno.md): the steps of the guide of the screen,
 * without its captures, and where to read more. Every link opens another tab: this one may have
 * something half written.
 */
@Component({
  selector: 'app-help-panel-content',
  imports: [GuideBlocks, HelpPanelNotice, RouterLink, TranslocoPipe],
  providers: [{ provide: GUIDE_LINKS_TARGET, useValue: '_blank' }],
  template: `
    @if (summary(); as guide) {
      <h3 class="content__title">{{ guide.title }}</h3>
      <p class="content__intro">{{ 'help.panel.intro' | transloco }}</p>
      @if (steps(); as blocks) {
        <app-guide-blocks [blocks]="blocks" />
        <p class="content__full">
          <a [routerLink]="['/ayuda', guide.slug]" target="_blank"
            >{{ 'help.panel.full' | transloco
            }}<span class="cdk-visually-hidden"> {{ 'help.panel.newTab' | transloco }}</span></a
          >
        </p>
      } @else {
        <app-help-panel-notice [state]="state()" [slug]="guide.slug" (retry)="load(true)" />
      }
    } @else {
      <p class="content__none">{{ 'help.panel.none' | transloco }}</p>
    }

    <div class="content__more">
      @if (others().length > 0) {
        <h3 class="content__subtitle">{{ 'help.panel.more' | transloco }}</h3>
        <ul class="content__links" role="list">
          @for (other of others(); track other.slug) {
            <li>
              <a [routerLink]="['/ayuda', other.slug]" target="_blank"
                >{{ other.title
                }}<span class="cdk-visually-hidden"> {{ 'help.panel.newTab' | transloco }}</span></a
              >
            </li>
          }
        </ul>
      }
      <a routerLink="/ayuda" target="_blank"
        >{{ 'help.panel.all' | transloco
        }}<span class="cdk-visually-hidden"> {{ 'help.panel.newTab' | transloco }}</span></a
      >
    </div>
  `,
  styles: `
    .content__title {
      margin: 0;
      font: var(--ds-font-section-title);
    }

    .content__intro {
      margin: var(--ds-space-1) 0 var(--ds-space-4);
      color: var(--ds-color-text-secondary);
      font: var(--ds-font-body-small);
    }

    .content__full,
    .content__none {
      margin: 0;
    }

    .content__more {
      margin-block-start: var(--ds-space-4);
      padding-block-start: var(--ds-space-4);
      border-block-start: var(--ds-border-width) solid var(--ds-color-border-subtle);
    }

    .content__subtitle {
      margin: 0 0 var(--ds-space-3);
      font: var(--ds-font-subsection-title);
    }

    .content__links {
      display: grid;
      gap: var(--ds-space-2);
      margin: 0 0 var(--ds-space-4);
      padding: 0;
      list-style: none;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HelpPanelContent {
  /** The main guide of the screen, or null if it has none. */
  readonly slug = input.required<string | null>();
  /** The route of the screen, such as `/pacientes/:id`. */
  readonly screen = input.required<string>();

  private readonly guide = inject(GUIDE);
  private readonly pages = allPages(this.guide);

  protected readonly summary = computed(() => this.pages.find(({ slug }) => slug === this.slug()));
  /** The other guides of the screen first, and then the ones of the same section. */
  protected readonly others = computed(() => {
    const others = this.pages.filter(({ slug }) => slug !== this.slug());
    const here = others.filter(({ screens }) => screens.includes(this.screen()));
    const near = others.filter(
      (each) => !here.includes(each) && each.section === this.summary()?.section,
    );
    return [...here, ...near].slice(0, MORE);
  });

  private readonly page = signal<GuidePage | null>(null);
  protected readonly state = signal<PanelDownloadState>('loading');
  protected readonly steps = computed(() => {
    const page = this.page();
    return page && stepsOf(page.blocks);
  });
  /** The guides asked for so far: the answer of an earlier one is dropped. */
  private turn = 0;

  constructor() {
    effect(() => {
      this.slug();
      untracked(() => void this.load());
    });
  }

  protected async load(retry = false): Promise<void> {
    const turn = ++this.turn;
    this.page.set(null);
    this.state.set('loading');
    const slug = this.summary()?.slug;
    if (slug === undefined) {
      return;
    }
    let state: PanelDownloadState = 'ready';
    let page: GuidePage | null = null;
    try {
      page = await this.guide.pages[slug]();
    } catch {
      state = await failedDownload(retry);
    }
    if (turn === this.turn) {
      this.page.set(page);
      this.state.set(state);
    }
  }
}

/** What goes under «Pasos», without the captures: the screen itself is beside them. */
function stepsOf(blocks: readonly GuideBlock[]): GuideBlock[] {
  const isTitle = (block: GuideBlock) => block.kind === 'heading' && block.level === 2;
  const start = blocks.findIndex(
    (block) => isTitle(block) && block.kind === 'heading' && block.id === STEPS,
  );
  const rest = blocks.slice(start + 1);
  const end = rest.findIndex(isTitle);
  return withoutCaptures(end === -1 ? rest : rest.slice(0, end));
}

function withoutCaptures(blocks: readonly GuideBlock[]): GuideBlock[] {
  return blocks
    .filter(({ kind }) => kind !== 'image')
    .map((block) =>
      block.kind === 'list' ? { ...block, items: block.items.map(withoutCaptures) } : block,
    );
}
