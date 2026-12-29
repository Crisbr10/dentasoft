import { HttpErrorResponse } from '@angular/common/http';
import { DestroyRef, Injectable, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatDialog, MatDialogRef, MatDialogState } from '@angular/material/dialog';
import { NavigationCancel, NavigationEnd, NavigationError, Router } from '@angular/router';
import { CanDeactivateFn } from '@angular/router';

import { Leaving, PageExit, SaveSubject } from '../../core/leaving/page-exit';
import { ConfirmDialog, Confirmation, openConfirmation } from '../dialogs/confirm-dialog';
import { UnsavedSection } from './unsaved-section';

/** Anything the user can leave half done: a form, or the files being uploaded. */
export interface Changeable {
  readonly dirty: boolean;
}

/** Changes that are not just those of a form, such as a form that can be closed. */
export function changesWhile(dirty: () => boolean): Changeable {
  return {
    get dirty() {
      return dirty();
    },
  };
}

/** A save on its way: what it saves, where, and whether the user has left since. */
interface PendingSave {
  readonly settled: Promise<boolean>;
  readonly changes: Changeable | null;
  readonly section: UnsavedSection | null;
  left: boolean;
  /** Notes its failure for the next screens; there once it has failed with the user still here. */
  report?: () => void;
}

interface TrackedChanges {
  readonly changes: Changeable;
  readonly section: UnsavedSection | null;
}

/** The page the changes belong to, for the notice of a save that fails once the user has left. */
export interface SavedPage {
  readonly subject: SaveSubject;
  readonly link: string | null;
}

/**
 * The work of a page not saved yet (M00-T18, #296): the forms with changes, and the saves without
 * an answer. A page provides it on its route; each block's form is tracked while it is shown
 * (`app-form-actions` does it for its form, `trackUnsaved` for the others), and leaving the page
 * or changing section asks first while any of them has changes. While something is being saved it
 * waits for the answer instead, and the user may leave without it: if that save then fails, the
 * shell says so on any screen (`PageExit`).
 */
@Injectable()
export class UnsavedChanges {
  private readonly exit = inject(PageExit);
  private readonly dialog = inject(MatDialog);
  /** One entry per call to `track`: a form may be tracked by its section and by its buttons. */
  private readonly tracked = new Set<TrackedChanges>();
  private readonly saves = new Set<PendingSave>();
  /** Where a save failed while the user was in another section. */
  private readonly failedAt = new Set<UnsavedSection>();
  private question: MatDialogRef<ConfirmDialog, boolean> | null = null;
  /** Counts the questions: only the latest one may let the user leave. */
  private turn = 0;
  private asking: Promise<boolean> | null = null;
  /** The user agreed to leave, and the page is still there. */
  private goodbye = false;
  /** Counts the pages left. */
  private departures = 0;

  /** The page on the screen, for the saves sent from now on; null where none is noted. */
  page: SavedPage | null = null;

  constructor() {
    this.exit.register(this);
    inject(Router)
      .events.pipe(takeUntilDestroyed())
      .subscribe((event) => {
        // The page they were going to is there, or never will be: this one may still be in use.
        if (
          event instanceof NavigationEnd ||
          event instanceof NavigationCancel ||
          event instanceof NavigationError
        ) {
          this.goodbye = false;
        }
      });
  }

  /** Tracks a form until the returned function is called. */
  track(changes: Changeable, section: UnsavedSection | null = null): () => void {
    const entry = { changes, section };
    this.tracked.add(entry);
    return () => this.tracked.delete(entry);
  }

  /**
   * Whether any block has changes that are neither saved nor discarded, is being saved, or has a
   * failure the user has not seen.
   */
  pending(section?: UnsavedSection): boolean {
    const here = (each: UnsavedSection | null) => section === undefined || each === section;
    return (
      [...this.saves].some((save) => here(save.section)) ||
      [...this.tracked].some(({ changes, section: each }) => changes.dirty && here(each)) ||
      this.unseenFailures().some(here)
    );
  }

  /** Whether the user is on their way out, waiting for an answer: nothing else may navigate. */
  leaving(): boolean {
    return this.asking !== null;
  }

  /**
   * For a step that must not start once the user leaves, such as creating a patient after looking
   * for duplicates: waits for the question on the screen, if any, and says whether they stay.
   */
  async stays(): Promise<boolean> {
    const { departures } = this;
    while (this.asking) {
      await this.asking;
    }
    return !this.goodbye && departures === this.departures;
  }

  /** Follows a save until its answer; `changes` are the ones it saves, which need no question. */
  save<T>(
    write: Promise<T>,
    changes: Changeable | null = null,
    section: UnsavedSection | null = null,
  ): Promise<T> {
    const { page } = this;
    const { clinic } = this.exit;
    const save: PendingSave = {
      changes,
      section,
      left: false,
      settled: write.then(
        () => {
          this.saves.delete(save);
          return true;
        },
        (error: unknown) => {
          this.saves.delete(save);
          if (section) {
            section.needsAttention();
            if (!save.left) {
              // Once left, a notice tells of it: the next page has nothing to do with it.
              this.failedAt.add(section);
            }
          }
          if (page) {
            save.report = () => {
              const otherClinic = clinic !== this.exit.clinic;
              this.exit.lose({
                subject: page.subject,
                outcome: wasRefused(error) ? 'refused' : 'unsure',
                link: otherClinic ? null : page.link,
                otherClinic,
              });
            };
          }
          if (save.left) {
            save.report?.();
          }
          return false;
        },
      ),
    };
    this.saves.add(save);
    return write;
  }

  /** Asks if there is anything to lose; only a yes to the latest question lets the user leave. */
  mayLeave(leaving?: Leaving): boolean | Promise<boolean> {
    if (this.exit.ended || !this.pending()) {
      return true;
    }
    // The saves the questions tell of: one may fail before the last question is answered.
    const told = new Set<PendingSave>();
    const asking = this.ask(told, leaving).then((leaves) => {
      if (this.asking === asking) {
        this.asking = null;
        this.goodbye = leaves;
      }
      if (leaves) {
        // From here on its failure is not seen here, however long the next page takes to load.
        new Set([...told, ...this.saves]).forEach((save) => {
          save.left = true;
          save.report?.();
        });
      }
      return leaves;
    });
    this.asking = asking;
    return asking;
  }

  /** The user has left the page: its forms no longer count, and its failed saves become notices. */
  abandon(): void {
    this.turn++;
    this.departures++;
    this.goodbye = false;
    this.question?.close(false);
    this.tracked.clear();
    this.failedAt.clear();
    this.saves.forEach((save) => (save.left = true));
    this.saves.clear();
  }

  /** For `beforeunload`: the browser asks before closing or reloading a page with changes. */
  warnBeforeUnload(event: Event): void {
    if (!this.exit.ended && this.pending()) {
      event.preventDefault();
    }
  }

  /** The sections with a failure that is not on the screen, nor has been. */
  private unseenFailures(): UnsavedSection[] {
    return [...this.failedAt].filter(
      (section) => section.unseenFailure() && !section.sectionActive(),
    );
  }

  private async ask(told: Set<PendingSave>, leaving?: Leaving): Promise<boolean> {
    const turn = ++this.turn;
    this.question?.close(false);
    let left: readonly PendingSave[] = [];
    while (this.saves.size > left.length) {
      const saves = [...this.saves];
      saves.forEach((save) => told.add(save));
      const answer = await this.waitFor(saves, leaving);
      if (turn !== this.turn) {
        return false;
      }
      if (answer === 'stay') {
        reveal(saves.map((save) => save.section));
        return false;
      }
      left = answer === 'leave' ? saves : [];
    }
    const beingSaved = new Set(left.map((save) => save.changes));
    const dirty = [...this.tracked].filter(
      ({ changes }) => changes.dirty && !beingSaved.has(changes),
    );
    const unseen = this.unseenFailures();
    if (dirty.length === 0 && unseen.length === 0) {
      return true;
    }
    const sections = [...new Set([...dirty.map(({ section }) => section), ...unseen])];
    const itemKeys = sections.flatMap((section) => section?.appUnsavedSection() ?? []);
    const leave = await this.open({
      titleKey: 'forms.unsaved.title',
      messageKey: itemKeys.length > 0 ? 'forms.unsaved.messageIn' : 'forms.unsaved.message',
      itemKeys,
      confirmKey: 'forms.unsaved.leave',
    });
    if (turn !== this.turn) {
      return false;
    }
    if (!leave) {
      reveal(sections);
    }
    return leave;
  }

  /** Waits for the saves, unless the user decides first. A failed one keeps them on the page. */
  private async waitFor(
    saves: readonly PendingSave[],
    leaving?: Leaving,
  ): Promise<'saved' | 'leave' | 'stay'> {
    let result: 'saved' | 'stay' | null = null;
    const answered = this.open({
      titleKey: 'forms.unsaved.saving.title',
      messageKey: leaving?.loggingOut
        ? 'forms.unsaved.saving.messageLogout'
        : 'forms.unsaved.saving.message',
      backKey: 'forms.unsaved.saving.stay',
      confirmKey: 'forms.unsaved.saving.leave',
    });
    const { question } = this;
    void Promise.all(saves.map((save) => save.settled)).then((outcomes) => {
      // After whoever sent them has dealt with the answer: a saved form is no longer changed.
      setTimeout(() => {
        // Not once the user has answered: whoever chose to stay stays.
        if (question?.getState() === MatDialogState.OPEN) {
          result = outcomes.every(Boolean) ? 'saved' : 'stay';
          question.close(false);
        }
      });
    });
    const leave = await answered;
    return leave ? 'leave' : (result ?? 'stay');
  }

  private async open(confirmation: Confirmation): Promise<boolean> {
    const { ref, answer } = openConfirmation(this.dialog, confirmation);
    this.question = ref;
    const confirmed = await answer;
    if (this.question === ref) {
      this.question = null;
    }
    return confirmed;
  }
}

/** Shows the first of the sections, unless one of them is already on the screen. */
function reveal(sections: readonly (UnsavedSection | null)[]): void {
  const known = sections.filter((section) => section !== null);
  if (!known.some((section) => section.sectionActive())) {
    known[0]?.show();
  }
}

/**
 * Whether the backend answered that it did not save; without its answer nobody knows. A 500 is its
 * own, after undoing the change; from 502 on, it may be the proxy that lost the answer.
 */
function wasRefused(error: unknown): boolean {
  return error instanceof HttpErrorResponse && error.status >= 400 && error.status <= 500;
}

/** Follows the saves of a component; outside a page with `UnsavedChanges` it does nothing. */
export type SaveTracker = <T>(write: Promise<T>, changes?: Changeable | null) => Promise<T>;

/**
 * Counts `changes` as unsaved while the component lives, and gives what follows its saves. To be
 * called while the component is created.
 */
export function trackUnsaved(...changes: readonly Changeable[]): SaveTracker {
  const page = inject(UnsavedChanges, { optional: true });
  const section = inject(UnsavedSection, { optional: true });
  if (!page) {
    return (write) => write;
  }
  const releases = changes.map((each) => page.track(each, section));
  inject(DestroyRef).onDestroy(() => releases.forEach((release) => release()));
  return (write, saved = null) => page.save(write, saved, section);
}

/**
 * Asks before leaving a page with unsaved changes; the user stays unless they confirm. Outside
 * such a page (no `UnsavedChanges`) it never asks.
 */
export const unsavedChangesGuard: CanDeactivateFn<unknown> = () =>
  inject(UnsavedChanges, { optional: true })?.mayLeave() ?? true;
