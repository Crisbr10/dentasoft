import { DestroyRef, effect, inject } from '@angular/core';
import { Title } from '@angular/platform-browser';
import { TranslocoService } from '@jsverse/transloco';

/**
 * Names the tab after the open guide, since the Help usually has one of its own next to the
 * application's. The title of a guide holds no data of anybody. It gives the title back on leaving.
 */
export function helpTitle(guide: () => string | null): void {
  const title = inject(Title);
  const transloco = inject(TranslocoService);
  const before = title.getTitle();
  effect(() => {
    const name = guide();
    title.setTitle(
      name === null
        ? transloco.translate('help.tabHome')
        : transloco.translate('help.tab', { title: name }),
    );
  });
  inject(DestroyRef).onDestroy(() => title.setTitle(before));
}
