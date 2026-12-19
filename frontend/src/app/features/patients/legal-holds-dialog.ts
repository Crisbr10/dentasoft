import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialog, MatDialogModule } from '@angular/material/dialog';
import { TranslocoPipe } from '@jsverse/transloco';
import { firstValueFrom } from 'rxjs';

import { LegalHoldsTab } from './legal-holds-tab';

/** The patient whose holds the dialog manages. */
export interface LegalHoldsDialogData {
  readonly patientId: string;
}

/**
 * The legal holds of a patient who is blocked (M04-T08): the record of a blocked patient is no
 * longer reachable, but a claim or a request of an authority can still arrive before they are
 * destroyed, and a hold is what stops the destruction. It is the same panel as the record's tab.
 */
@Component({
  selector: 'app-legal-holds-dialog',
  imports: [LegalHoldsTab, MatButtonModule, MatDialogModule, TranslocoPipe],
  template: `
    <h2 mat-dialog-title>{{ 'patients.legalHolds.dialogTitle' | transloco }}</h2>
    <mat-dialog-content>
      <app-legal-holds-tab [patientId]="data.patientId" [showTitle]="false" />
    </mat-dialog-content>
    <mat-dialog-actions [align]="'end'">
      <button mat-stroked-button type="button" [mat-dialog-close]="true">
        {{ 'patients.legalHolds.close' | transloco }}
      </button>
    </mat-dialog-actions>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class LegalHoldsDialog {
  protected readonly data = inject<LegalHoldsDialogData>(MAT_DIALOG_DATA);
}

/** Opens the dialog and resolves once it is closed. */
export async function manageLegalHolds(dialog: MatDialog, patientId: string): Promise<void> {
  const ref = dialog.open<LegalHoldsDialog, LegalHoldsDialogData, boolean>(LegalHoldsDialog, {
    data: { patientId },
  });
  await firstValueFrom(ref.afterClosed());
}
