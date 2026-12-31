import { InjectionToken } from '@angular/core';

import { PAGES, SECTIONS, loadSearch } from '../../../../generated/guide/catalogue';
import { GuidePage, GuideSearchEntry, GuideSection, GuideSummary } from './guide-model';

/** The user guide as it was when the application was built. A pending page is nowhere in it. */
export interface Guide {
  readonly sections: readonly GuideSection[];
  readonly pages: Readonly<Record<string, () => Promise<GuidePage>>>;
  readonly loadSearch: () => Promise<readonly GuideSearchEntry[]>;
}

/** A token, so that a test can have an invented guide. */
export const GUIDE = new InjectionToken<Guide>('GUIDE', {
  factory: () => ({ sections: SECTIONS, pages: PAGES, loadSearch }),
});

/** Every written page, in the order of the index. */
export function allPages(guide: Guide): readonly GuideSummary[] {
  return guide.sections.flatMap((section) => section.pages);
}
