import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { TranslocoPipe } from '@jsverse/transloco';

import { Alert } from '../../shared/layout/alert';

/**
 * Someone else saved the record while this user was editing it (a 409 version conflict). What the
 * user typed stays where it is: the notice says so and offers to load the current version, which
 * the screen does only after the user confirms losing their changes.
 *
 * The save failed, so it is an error of the design system's `app-alert` (`role="alert"`): it
 * appears at once, and a screen reader announces it as the old notice did. The state is said in
 * its title, not in its colour.
 */
@Component({
  selector: 'app-version-conflict-notice',
  imports: [Alert, MatButtonModule, MatIconModule, TranslocoPipe],
  template: `
    <app-alert kind="error" [title]="'patients.conflict.title' | transloco">
      <p class="version-conflict__detail">{{ 'patients.conflict.detail' | transloco }}</p>
      <button mat-stroked-button type="button" [disabled]="reloading()" (click)="reload.emit()">
        <mat-icon svgIcon="refresh" />
        {{ 'patients.conflict.reload' | transloco }}
      </button>
    </app-alert>
  `,
  styles: `
    :host {
      display: block;
    }

    .version-conflict__detail {
      margin: 0 0 var(--ds-space-2);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class VersionConflictNotice {
  readonly reloading = input(false);
  readonly reload = output<void>();
}
