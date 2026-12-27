import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { FormControl, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import {
  MAT_DIALOG_DATA,
  MatDialog,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import { MatRadioModule } from '@angular/material/radio';
import { TranslocoPipe } from '@jsverse/transloco';
import { firstValueFrom } from 'rxjs';

import { Alert, AlertKind } from '../layout/alert';

/** Something to know before confirming, with an optional list: `items` are already in words. */
export interface ReasonNotice {
  readonly kind: AlertKind;
  readonly messageKey: string;
  readonly messageParams?: Record<string, unknown>;
  readonly items?: readonly string[];
}

/**
 * A confirmation that needs a reason, chosen from a closed list (deactivating a patient,
 * withdrawing an allergy…): translation keys, the reasons and the key prefix of their labels.
 */
export interface ReasonRequest<R extends string> {
  readonly titleKey: string;
  readonly messageKey: string;
  readonly messageParams?: Record<string, unknown>;
  /** Shown between the message and the reasons. */
  readonly notices?: readonly ReasonNotice[];
  readonly reasons: readonly R[];
  /** The reason already chosen, when the same question is asked again. */
  readonly initialReason?: R;
  /** The label of the options; «Motivo» by default. */
  readonly labelKey?: string;
  /** `prefix + reason` is the reason's label. */
  readonly reasonKeyPrefix: string;
  readonly confirmKey: string;
}

/**
 * Asks for the reason of an action that is hard to undo, and its confirmation in the same step.
 * Like ConfirmDialog, cancelling is the first button and has the initial focus, and Esc cancels.
 * Confirming without a reason shows the error under the options instead of closing.
 */
@Component({
  selector: 'app-reason-dialog',
  imports: [
    Alert,
    MatButtonModule,
    MatDialogModule,
    MatRadioModule,
    ReactiveFormsModule,
    TranslocoPipe,
  ],
  template: `
    <h2 mat-dialog-title>{{ data.titleKey | transloco }}</h2>
    <mat-dialog-content>
      <div id="reason-dialog-about" class="reason-dialog__about">
        <p class="reason-dialog__message">
          {{ data.messageKey | transloco: data.messageParams }}
        </p>
        @for (notice of data.notices; track notice.messageKey) {
          <app-alert [kind]="notice.kind">
            {{ notice.messageKey | transloco: notice.messageParams }}
            @if (notice.items?.length) {
              <ul class="reason-dialog__items">
                @for (item of notice.items; track $index) {
                  <li>{{ item }}</li>
                }
              </ul>
            }
          </app-alert>
        }
      </div>
      <p id="reason-dialog-label" class="reason-dialog__label">
        {{ data.labelKey ?? 'dialogs.reason' | transloco }}
      </p>
      <mat-radio-group
        class="reason-dialog__options"
        [formControl]="reason"
        [attr.aria-labelledby]="'reason-dialog-label'"
        [attr.aria-describedby]="showError ? 'reason-dialog-error' : null"
        [attr.aria-invalid]="showError"
        [attr.aria-required]="true"
      >
        @for (option of data.reasons; track option) {
          <mat-radio-button [value]="option">{{
            data.reasonKeyPrefix + option | transloco
          }}</mat-radio-button>
        }
      </mat-radio-group>
      @if (showError) {
        <p id="reason-dialog-error" class="reason-dialog__error">
          {{ 'dialogs.reasonRequired' | transloco }}
        </p>
      }
    </mat-dialog-content>
    <mat-dialog-actions [align]="'end'">
      <button
        mat-stroked-button
        type="button"
        class="reason-dialog__cancel"
        [mat-dialog-close]="undefined"
      >
        {{ 'dialogs.cancel' | transloco }}
      </button>
      <button mat-flat-button type="button" class="reason-dialog__confirm" (click)="confirm()">
        {{ data.confirmKey | transloco }}
      </button>
    </mat-dialog-actions>
  `,
  styles: `
    .reason-dialog__message {
      white-space: pre-line;
    }

    .reason-dialog__items {
      margin: var(--ds-space-1) 0 0;
      padding-inline-start: var(--ds-space-4);
    }

    .reason-dialog__label {
      margin-block-end: var(--ds-space-1);
      font: var(--ds-font-label);
    }

    .reason-dialog__options {
      display: flex;
      flex-direction: column;
    }

    .reason-dialog__error {
      margin: var(--ds-space-1) 0 0;
      color: var(--ds-color-error);
      font: var(--ds-font-body-small);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ReasonDialog<R extends string> {
  protected readonly data = inject<ReasonRequest<R>>(MAT_DIALOG_DATA);
  private readonly ref = inject<MatDialogRef<ReasonDialog<R>, R>>(MatDialogRef);

  protected readonly reason = new FormControl<R | null>(
    this.data.initialReason ?? null,
    Validators.required,
  );

  protected get showError(): boolean {
    return this.reason.invalid && this.reason.touched;
  }

  protected confirm(): void {
    if (this.reason.invalid || this.reason.value === null) {
      this.reason.markAsTouched();
      return;
    }
    this.ref.close(this.reason.value);
  }
}

/** Opens the dialog and resolves to the reason chosen, or null if the user cancelled. */
export async function askReason<R extends string>(
  dialog: MatDialog,
  request: ReasonRequest<R>,
): Promise<R | null> {
  const ref = dialog.open<ReasonDialog<R>, ReasonRequest<R>, R>(ReasonDialog, {
    data: request,
    role: 'alertdialog',
    // The focus starts on cancelling, after them: without this, a screen reader would skip them.
    ariaDescribedBy: request.notices?.length ? 'reason-dialog-about' : null,
    // The safe action first: the radio buttons come before it, and Enter must not confirm.
    autoFocus: '.reason-dialog__cancel',
  });
  return (await firstValueFrom(ref.afterClosed())) ?? null;
}
