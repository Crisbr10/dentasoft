import { Injectable, signal } from '@angular/core';

/** What was being saved, in general terms: the notice never says more (it is on every screen). */
export type SaveSubject = 'record' | 'create';

/** A save that failed once the user had left its page. */
export interface LostSave {
  readonly id: number;
  readonly subject: SaveSubject;
  /** `refused`: it was not saved. `unsure`: no answer arrived, so it may have been saved or not. */
  readonly outcome: 'refused' | 'unsure';
  /** The page to open again, which has an identifier and nothing else; null if there is none. */
  readonly link: string | null;
  /** It was sent from the clinic the user worked in before. */
  readonly otherClinic: boolean;
}

/** How the user is leaving, when it changes what they can be told. */
export interface Leaving {
  /** Nothing can be told later: the session, and its notices, end with the click. */
  readonly loggingOut: boolean;
}

/** A page, or an area, that may have work not saved yet (`UnsavedChanges`). */
export interface LeavablePage {
  /** Whether the user may leave: at once if nothing is pending, else once they have answered. */
  mayLeave(leaving?: Leaving): boolean | Promise<boolean>;
  /** The page is gone: what it had pending no longer keeps anyone from leaving. */
  abandon(): void;
}

/**
 * Leaving a page by a way the router's guards do not see (#296): changing clinic and logging out
 * ask through `mayLeave`, as the guards do. A session that ends by itself (`end`) never asks nor
 * waits: whatever was pending is dropped.
 *
 * It also keeps the saves that failed after the user left their page, which the shell shows on any
 * screen until they are dismissed. They live in memory only, never in the browser's storage, and
 * the end of the session or another clinic clears them.
 */
@Injectable({ providedIn: 'root' })
export class PageExit {
  private readonly pages = new Set<LeavablePage>();
  private readonly lostSaves = signal<readonly LostSave[]>([]);
  private nextId = 0;
  private over = false;
  private clinicTurn = 0;

  readonly lost = this.lostSaves.asReadonly();

  register(page: LeavablePage): void {
    this.pages.add(page);
  }

  /** Whether the session has ended: nothing may ask any more. */
  get ended(): boolean {
    return this.over;
  }

  /** Changes with the clinic, to know whether a save was sent from the one in use. */
  get clinic(): number {
    return this.clinicTurn;
  }

  async mayLeave(leaving?: Leaving): Promise<boolean> {
    for (const page of this.pages) {
      if (!(await page.mayLeave(leaving))) {
        return false;
      }
    }
    return true;
  }

  /** The user works in another clinic, or in none: every page starts again. */
  clinicChanged(): void {
    this.clinicTurn++;
    this.lostSaves.set([]);
    this.pages.forEach((page) => page.abandon());
  }

  /** The session has ended, by the user or by itself: the browser goes to the login. */
  end(): void {
    this.over = true;
    this.lostSaves.set([]);
    this.pages.forEach((page) => page.abandon());
  }

  /** Notes a failed save whose page the user has left. The same one twice is noted once. */
  lose(save: Omit<LostSave, 'id'>): void {
    if (this.over) {
      return;
    }
    const known = this.lostSaves().some(
      (other) =>
        other.subject === save.subject &&
        other.outcome === save.outcome &&
        other.link === save.link &&
        other.otherClinic === save.otherClinic,
    );
    if (!known) {
      this.lostSaves.update((all) => [...all, { ...save, id: this.nextId++ }]);
    }
  }

  dismiss(id: number): void {
    this.lostSaves.update((all) => all.filter((save) => save.id !== id));
  }
}
