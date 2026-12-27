import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import {
  AbstractControl,
  FormControl,
  ReactiveFormsModule,
  ValidationErrors,
  Validators,
} from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import {
  MAT_DIALOG_DATA,
  MatDialog,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { TranslocoPipe } from '@jsverse/transloco';
import { firstValueFrom } from 'rxjs';

import { ControlError } from '../../shared/forms/control-error';
import { AppointmentWarning } from './appointment-warnings';

/** `SpecialCaseRequest.reason`. */
const REASON_MAX = 500;

/** What the dialogs ask about: each action has its own words. */
export type AppointmentAction = 'give' | 'move';

/** What a special case lets do; `arrive`: a missed patient has come after all. */
export type SpecialCaseAction = AppointmentAction | 'arrive';

interface WarningsData {
  readonly action: AppointmentAction;
  readonly warnings: readonly AppointmentWarning[];
}

/**
 * Asks before giving or moving an appointment to the past, outside the schedules or on a block, with
 * every reason not to.
 * Cancelling is the first button and has the focus, as in `ConfirmDialog`.
 */
@Component({
  selector: 'app-warnings-dialog',
  imports: [MatButtonModule, MatDialogModule, TranslocoPipe],
  template: `
    <h2 mat-dialog-title>{{ 'agenda.warnings.title' | transloco }}</h2>
    <mat-dialog-content>
      <ul>
        @for (warning of data.warnings; track $index) {
          <li>
            @if (warning.kind === 'block') {
              {{
                'agenda.warnings.block.' + warning.scope
                  | transloco
                    : { reason: 'agendaSettings.blocks.reasons.' + warning.reason | transloco }
              }}
            } @else {
              {{ 'agenda.warnings.' + warning.kind | transloco }}
            }
          </li>
        }
      </ul>
      <p>{{ 'agenda.warnings.' + data.action + '.question' | transloco }}</p>
    </mat-dialog-content>
    <mat-dialog-actions [align]="'end'">
      <button mat-stroked-button type="button" cdkFocusInitial [mat-dialog-close]="false">
        {{ 'agenda.warnings.' + data.action + '.back' | transloco }}
      </button>
      <button mat-flat-button type="button" [mat-dialog-close]="true">
        {{ 'agenda.warnings.' + data.action + '.confirm' | transloco }}
      </button>
    </mat-dialog-actions>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class WarningsDialog {
  protected readonly data = inject<WarningsData>(MAT_DIALOG_DATA);
}

/** Resolves to true only if the user goes on in spite of the warnings. */
export async function confirmWarnings(
  dialog: MatDialog,
  action: AppointmentAction,
  warnings: readonly AppointmentWarning[],
): Promise<boolean> {
  const ref = dialog.open<WarningsDialog, WarningsData, boolean>(WarningsDialog, {
    data: { action, warnings },
    role: 'alertdialog',
  });
  return (await firstValueFrom(ref.afterClosed())) === true;
}

function notBlank({ value }: AbstractControl<string>): ValidationErrors | null {
  return value.trim() === '' ? { required: true } : null;
}

/**
 * The practitioner already has an appointment then: it may be given, moved there or go on anyway as a
 * special case, which always says why (M06-T02).
 */
@Component({
  selector: 'app-special-case-dialog',
  imports: [
    ControlError,
    MatButtonModule,
    MatDialogModule,
    MatFormFieldModule,
    MatInputModule,
    ReactiveFormsModule,
    TranslocoPipe,
  ],
  template: `
    <h2 mat-dialog-title>{{ 'agenda.special.title' | transloco }}</h2>
    <mat-dialog-content>
      <p>{{ 'agenda.special.' + action + '.message' | transloco }}</p>
      <mat-form-field class="special-case__reason">
        <mat-label>{{ 'agenda.special.reason' | transloco }}</mat-label>
        <textarea matInput required rows="3" [formControl]="reason"></textarea>
        <mat-error><app-control-error [control]="reason" /></mat-error>
      </mat-form-field>
    </mat-dialog-content>
    <mat-dialog-actions [align]="'end'">
      <button mat-stroked-button type="button" cdkFocusInitial [mat-dialog-close]="undefined">
        {{ 'agenda.special.' + action + '.back' | transloco }}
      </button>
      <button mat-flat-button type="button" (click)="confirm()">
        {{ 'agenda.special.' + action + '.confirm' | transloco }}
      </button>
    </mat-dialog-actions>
  `,
  styles: `
    .special-case__reason {
      inline-size: 100%;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SpecialCaseDialog {
  private readonly ref = inject<MatDialogRef<SpecialCaseDialog, string>>(MatDialogRef);

  protected readonly action = inject<SpecialCaseAction>(MAT_DIALOG_DATA);
  protected readonly reason = new FormControl('', {
    nonNullable: true,
    validators: [notBlank, Validators.maxLength(REASON_MAX)],
  });

  protected confirm(): void {
    if (this.reason.invalid) {
      this.reason.markAsTouched();
      return;
    }
    this.ref.close(this.reason.value.trim());
  }
}

/** Resolves to the reason of the special case, or null if the user does not want one. */
export async function askSpecialCase(
  dialog: MatDialog,
  action: SpecialCaseAction,
): Promise<string | null> {
  const ref = dialog.open<SpecialCaseDialog, SpecialCaseAction, string>(SpecialCaseDialog, {
    data: action,
    role: 'alertdialog',
  });
  return (await firstValueFrom(ref.afterClosed())) ?? null;
}
