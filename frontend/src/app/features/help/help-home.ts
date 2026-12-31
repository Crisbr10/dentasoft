import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { HelpFrame } from '../../shared/layout/help-frame';
import { Page } from '../../shared/layout/page';
import { PageHeader } from '../../shared/layout/page-header';
import { GUIDE, allPages } from './guide';
import { GuideSection } from './guide-model';
import { HelpAudience } from './help-audience';
import { HelpSearch } from './help-search';
import { helpTitle } from './help-title';

/**
 * What the home offers next to the search. A guide is added here, by the name of its file, when it
 * is one of the first things a new clinic asks: help-home.spec.ts checks that each one is written.
 */
export const USUAL_GUIDES: readonly string[] = ['dar-una-cita'];

/** How many guides a section shows before «Ver las N guías». */
const SHOWN = 3;

/** The home of the Help: the search first, and then the sections, those of the user's role first. */
@Component({
  selector: 'app-help-home',
  imports: [HelpFrame, HelpSearch, MatButtonModule, Page, PageHeader, RouterLink, TranslocoPipe],
  templateUrl: './help-home.html',
  styleUrl: './help-home.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HelpHome {
  private readonly guide = inject(GUIDE);
  private readonly audience = inject(HelpAudience);
  private readonly open = signal<readonly string[]>([]);

  protected readonly sections = computed(() => this.audience.arrange(this.guide.sections));
  protected readonly usual = allPages(this.guide).filter(({ slug }) => USUAL_GUIDES.includes(slug));
  /** «Pon en marcha tu clínica», once it is written. */
  protected readonly tour = allPages(this.guide).find(({ kind }) => kind === 'recorrido');

  constructor() {
    helpTitle(() => null);
  }

  protected shown(section: GuideSection) {
    return this.isWhole(section) ? section.pages : section.pages.slice(0, SHOWN);
  }

  /** Nothing is hidden: it is short, or it was opened. One more guide is not worth a button. */
  protected isWhole(section: GuideSection): boolean {
    return section.pages.length <= SHOWN + 1 || this.open().includes(section.id);
  }

  protected showAll(section: GuideSection): void {
    this.open.update((open) => [...open, section.id]);
  }
}
