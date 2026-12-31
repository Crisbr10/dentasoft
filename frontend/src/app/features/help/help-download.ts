import { DOCUMENT } from '@angular/common';
import { Injectable, inject } from '@angular/core';

import { RUNTIME_CONFIG_FILE } from '../../core/config/runtime-config';

/**
 * What «Reintentar» does when a guide, the search or a capture was not downloaded. Trying again is
 * enough after a cut in the connection. It is not when a new version was deployed with the tab
 * open: the old files are gone, and some browsers also remember that a module failed. So if the
 * second try fails and the server answers, the page is loaded again. In the Help nothing is being
 * written, so nothing is lost. Without a connection nothing is loaded again: the notice stays,
 * instead of the error page of the browser.
 */
@Injectable({ providedIn: 'root' })
export class HelpDownload {
  private readonly window = inject(DOCUMENT).defaultView;

  /** Downloads something again; it fails if it is still not possible. */
  async again<T>(download: () => Promise<T>): Promise<T> {
    try {
      return await download();
    } catch (error) {
      if (await this.serverAnswers()) {
        this.reload();
      }
      throw error;
    }
  }

  protected async serverAnswers(): Promise<boolean> {
    try {
      return (await fetch(RUNTIME_CONFIG_FILE, { cache: 'no-store' })).ok;
    } catch {
      return false;
    }
  }

  protected reload(): void {
    this.window?.location.reload();
  }
}
