import { ChangeDetectionStrategy, Component, effect, inject, input, output } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { AbstractControl } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { TranslocoPipe } from '@jsverse/transloco';
import { map, startWith, switchMap } from 'rxjs';

import { ActionBar } from '../layout/action-bar';
import { FailureMessage } from './failure-message';
import { SaveFailure } from './save-failure';
import { UnsavedChanges } from './unsaved-changes';

/**
 * The common end of a block of a settings page (M02-T09): why the last save failed, and the buttons
 * to save and to discard the changes, in a non-sticky `app-action-bar` (M00-T18). Both are disabled
 * while nothing changed or while saving, and saving also while the changes are not valid; the
 * section saves on (save) and puts back the last saved values on (discard). A section the user
 * only sees (access VIEW) does not show it.
 *
 * On a page that provides `UnsavedChanges` it tracks its form, so leaving with changes asks first;
 * the section marks the form pristine once saved.
 */
@Component({
  selector: 'app-form-actions',
  imports: [ActionBar, FailureMessage, MatButtonModule, TranslocoPipe],
  template: `
    <app-failure-message [failure]="failure()" />
    <app-action-bar [sticky]="false">
      <button
        mat-stroked-button
        type="button"
        class="form-actions__discard"
        [disabled]="!state().dirty || saving()"
        (click)="discard.emit()"
      >
        {{ 'forms.discard' | transloco }}
      </button>
      <button
        mat-flat-button
        type="button"
        class="form-actions__save"
        [disabled]="!state().dirty || (!state().valid && !validateOnSave()) || saving()"
        (click)="save.emit()"
      >
        {{ (saving() ? 'forms.saving' : (saveKey() ?? 'forms.save')) | transloco }}
      </button>
    </app-action-bar>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class FormActions {
  readonly form = input.required<AbstractControl>();
  readonly saving = input(false);
  readonly failure = input<SaveFailure | null>(null);
  /** The text of the save button, such as «Enviar invitación»; «Guardar» by default. */
  readonly saveKey = input<string | undefined>('forms.save');
  /**
   * Keeps saving open while the changes are not valid, so the section marks the errors and focuses
   * the first one on (save). Only the screens not yet rebuilt as settings blocks (M00-T19 and
   * M00-T20) use it.
   */
  readonly validateOnSave = input(false);

  readonly save = output<void>();
  readonly discard = output<void>();

  protected readonly state = toSignal(
    toObservable(this.form).pipe(
      switchMap((form) =>
        form.events.pipe(
          startWith(null),
          map(() => ({ dirty: form.dirty, valid: form.valid })),
        ),
      ),
    ),
    { initialValue: { dirty: false, valid: true } },
  );

  constructor() {
    const changes = inject(UnsavedChanges, { optional: true });
    if (changes) {
      effect((onCleanup) => onCleanup(changes.track(this.form())));
    }
  }
}
