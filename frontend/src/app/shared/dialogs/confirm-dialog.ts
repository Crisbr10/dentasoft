import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import {
  MAT_DIALOG_DATA,
  MatDialog,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import { MatButtonModule } from '@angular/material/button';
import { TranslocoPipe } from '@jsverse/transloco';
import { firstValueFrom } from 'rxjs';

/** What a confirmation asks: translation keys, with the parameters of the message. */
export interface Confirmation {
  readonly titleKey: string;
  readonly messageKey: string;
  readonly messageParams?: Record<string, unknown>;
  /** What the message is about, as a list below it. */
  readonly itemKeys?: readonly string[];
  readonly confirmKey: string;
  /** For an action that is itself called «Cancelar…»; `dialogs.cancel` by default. */
  readonly backKey?: string;
}

/**
 * Asks before an action that is hard to undo (suspending a clinic, cancelling an invitation…).
 * Material's dialog keeps the focus inside, closes with Esc and gives the focus back; cancelling
 * is the first button, so pressing Enter right away does not confirm.
 */
@Component({
  selector: 'app-confirm-dialog',
  imports: [MatButtonModule, MatDialogModule, TranslocoPipe],
  template: `
    <h2 mat-dialog-title>{{ data.titleKey | transloco }}</h2>
    <mat-dialog-content>
      <p>{{ data.messageKey | transloco: data.messageParams }}</p>
      @if (data.itemKeys?.length) {
        <ul class="confirm-dialog__items">
          @for (key of data.itemKeys; track key) {
            <li>{{ key | transloco }}</li>
          }
        </ul>
      }
    </mat-dialog-content>
    <mat-dialog-actions [align]="'end'">
      <button
        mat-stroked-button
        type="button"
        class="confirm-dialog__cancel"
        [mat-dialog-close]="false"
        cdkFocusInitial
      >
        {{ data.backKey ?? 'dialogs.cancel' | transloco }}
      </button>
      <button
        mat-flat-button
        type="button"
        class="confirm-dialog__confirm"
        [mat-dialog-close]="true"
      >
        {{ data.confirmKey | transloco }}
      </button>
    </mat-dialog-actions>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ConfirmDialog {
  protected readonly data = inject<Confirmation>(MAT_DIALOG_DATA);
}

/** Opens the confirmation, for whoever may have to close it before the user answers. */
export function openConfirmation(
  dialog: MatDialog,
  confirmation: Confirmation,
): { ref: MatDialogRef<ConfirmDialog, boolean>; answer: Promise<boolean> } {
  const ref = dialog.open<ConfirmDialog, Confirmation, boolean>(ConfirmDialog, {
    data: confirmation,
    role: 'alertdialog',
  });
  return { ref, answer: firstValueFrom(ref.afterClosed()).then((answer) => answer === true) };
}

/** Opens the confirmation and resolves to true only if the user confirmed. */
export function confirm(dialog: MatDialog, confirmation: Confirmation): Promise<boolean> {
  return openConfirmation(dialog, confirmation).answer;
}
