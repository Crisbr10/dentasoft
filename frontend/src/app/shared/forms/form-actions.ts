import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  Injector,
  afterNextRender,
  computed,
  effect,
  inject,
  input,
  output,
  signal,
} from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { AbstractControl } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { TranslocoPipe } from '@jsverse/transloco';
import { map, startWith, switchMap } from 'rxjs';

import { ActionBar } from '../layout/action-bar';
import { FailureMessage } from './failure-message';
import { focusFirstError } from './form-focus';
import { SaveFailure } from './save-failure';
import { UnsavedChanges } from './unsaved-changes';
import { UnsavedSection } from './unsaved-section';

/** What the last press of the save button found, when it sent nothing. */
type Refusal = 'invalid' | 'unchanged';

/**
 * The common end of a block of a settings page (M02-T09): why the last save failed, and the buttons
 * to save and to discard the changes, in a non-sticky `app-action-bar` (M00-T18). The section saves
 * on (save) and puts back the last saved values on (discard). A section the user only sees (access
 * VIEW) does not show it.
 *
 * The save button can always be pressed (M00-T28), so nobody has to guess why it cannot be. (save)
 * is only emitted for valid changes, and never while `saving`:
 * - with errors, it marks them all, says so as an alert and moves the focus to the first one. A
 *   rule of several fields marks the field to go to with `data-form-error` (see `focusFirstError`);
 * - without changes, it says there is nothing to save.
 *
 * On a page that provides `UnsavedChanges` it tracks its form, so leaving with changes asks first;
 * the section marks the form pristine once saved.
 */
@Component({
  selector: 'app-form-actions',
  imports: [ActionBar, FailureMessage, MatButtonModule, TranslocoPipe],
  template: `
    <app-failure-message [failure]="shownFailure()" />
    <app-action-bar [sticky]="false">
      <!-- Always in the DOM, so that screen readers announce it. -->
      <p class="form-actions__unchanged" role="status">
        @if (refusal() === 'unchanged') {
          {{ 'forms.unchanged' | transloco }}
        }
      </p>
      @if (state().dirty) {
        <button
          mat-stroked-button
          type="button"
          class="form-actions__discard"
          disabledInteractive
          [disabled]="saving()"
          (click)="undo()"
        >
          {{ 'forms.discard' | transloco }}
        </button>
      }
      <button
        mat-flat-button
        type="button"
        class="form-actions__save"
        disabledInteractive
        [disabled]="saving()"
        (click)="submit()"
      >
        {{ (saving() ? 'forms.saving' : (saveKey() ?? 'forms.save')) | transloco }}
      </button>
    </app-action-bar>
  `,
  styles: `
    .form-actions__unchanged {
      align-self: center;
      margin: 0;
      color: var(--mat-sys-on-surface-variant);
      font: var(--mat-sys-body-small);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class FormActions {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly injector = inject(Injector);

  readonly form = input.required<AbstractControl>();
  readonly saving = input(false);
  readonly failure = input<SaveFailure | null>(null);
  /** The text of the save button, such as «Enviar invitación»; «Guardar» by default. */
  readonly saveKey = input<string | undefined>('forms.save');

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

  private readonly refused = signal<Refusal | null>(null);
  /** The last refusal, until the form is no longer as it was. */
  protected readonly refusal = computed<Refusal | null>(() => {
    const { dirty, valid } = this.state();
    const refused = this.refused();
    return (refused === 'invalid' && !valid) || (refused === 'unchanged' && !dirty)
      ? refused
      : null;
  });
  /** Sent in this turn: the section has not said yet, through `saving`, that it is saving. */
  private sent = false;
  /** A failure from before the last refusal, which is no longer what stops the save. */
  private readonly outdated = signal<SaveFailure | null>(null);
  protected readonly shownFailure = computed<SaveFailure | null>(() => {
    if (this.refusal() === 'invalid') {
      return { kind: 'validation' };
    }
    return this.failure() === this.outdated() ? null : this.failure();
  });

  constructor() {
    const changes = inject(UnsavedChanges, { optional: true });
    const section = inject(UnsavedSection, { optional: true });
    if (changes) {
      effect((onCleanup) => onCleanup(changes.track(this.form(), section)));
    }
  }

  /** What the save button does; a form that is also sent with Enter calls it on (ngSubmit). */
  submit(): void {
    const form = this.form();
    if (this.saving() || this.sent) {
      return;
    }
    if (form.valid && form.dirty) {
      this.refused.set(null);
      this.sent = true;
      this.afterRender(() => (this.sent = false));
      this.save.emit();
      return;
    }
    this.outdated.set(this.failure());
    this.refused.set(form.valid ? 'unchanged' : 'invalid');
    if (!form.valid) {
      form.markAllAsTouched();
      // Once the messages are on screen, so that the field is read with its own.
      this.afterRender(() => focusFirstError(this.host.nativeElement.closest('form')));
    }
  }

  protected undo(): void {
    if (this.saving()) {
      return;
    }
    this.refused.set(null);
    this.discard.emit();
    // Its button goes away with the changes: the focus stays in the bar.
    this.afterRender(() => {
      if (!this.form().dirty) {
        this.host.nativeElement.querySelector<HTMLElement>('.form-actions__save')?.focus();
      }
    });
  }

  private afterRender(action: () => void): void {
    afterNextRender(action, { injector: this.injector });
  }
}
