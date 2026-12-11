import { Injectable, inject } from '@angular/core';
import { AbstractControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import { CanDeactivateFn } from '@angular/router';

import { confirm } from '../dialogs/confirm-dialog';

/**
 * The blocks of a settings page with changes not saved yet (M00-T18). A page provides it on its
 * route; each block's form is tracked while it is shown (`app-form-actions` does it for its form),
 * and leaving the page or changing section asks first while any of them has changes.
 */
@Injectable()
export class UnsavedChanges {
  private readonly forms = new Set<AbstractControl>();

  /** Tracks a form until the returned function is called. */
  track(form: AbstractControl): () => void {
    this.forms.add(form);
    return () => this.forms.delete(form);
  }

  /** Whether any block has changes that are neither saved nor discarded. */
  pending(): boolean {
    return [...this.forms].some((form) => form.dirty);
  }

  /** For `beforeunload`: the browser asks before closing or reloading a page with changes. */
  warnBeforeUnload(event: Event): void {
    if (this.pending()) {
      event.preventDefault();
    }
  }
}

/**
 * Asks before leaving a section of a settings page with unsaved changes; the user stays unless
 * they confirm. Outside such a page (no `UnsavedChanges`) it never asks.
 */
export const unsavedChangesGuard: CanDeactivateFn<unknown> = () => {
  const changes = inject(UnsavedChanges, { optional: true });
  if (!changes?.pending()) {
    return true;
  }
  return confirm(inject(MatDialog), {
    titleKey: 'forms.unsaved.title',
    messageKey: 'forms.unsaved.message',
    confirmKey: 'forms.unsaved.leave',
  });
};
