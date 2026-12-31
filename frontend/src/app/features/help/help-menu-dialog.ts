import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialogModule, MatDialogRef } from '@angular/material/dialog';
import { TranslocoPipe } from '@jsverse/transloco';

import { HelpMenu } from './help-menu';

/** The menu of guides where there is no room for its column. */
@Component({
  selector: 'app-help-menu-dialog',
  imports: [HelpMenu, MatButtonModule, MatDialogModule, TranslocoPipe],
  template: `
    <h2 mat-dialog-title>{{ 'help.menu.open' | transloco }}</h2>
    <mat-dialog-content><app-help-menu (chosen)="dialog.close()" /></mat-dialog-content>
    <mat-dialog-actions [align]="'end'">
      <button mat-button type="button" mat-dialog-close>{{ 'help.menu.close' | transloco }}</button>
    </mat-dialog-actions>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HelpMenuDialog {
  protected readonly dialog = inject(MatDialogRef);
}
