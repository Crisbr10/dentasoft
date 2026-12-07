import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { TranslocoPipe } from '@jsverse/transloco';

/**
 * Someone else saved the record while this user was editing it (a 409 version conflict). What the
 * user typed stays where it is: the notice says so and offers to load the current version, which
 * the screen does only after the user confirms losing their changes.
 */
@Component({
  selector: 'app-version-conflict-notice',
  imports: [MatButtonModule, MatIconModule, TranslocoPipe],
  template: `
    <div class="version-conflict" role="alert">
      <mat-icon svgIcon="warning" aria-hidden="true" />
      <div class="version-conflict__body">
        <p class="version-conflict__title">{{ 'patients.conflict.title' | transloco }}</p>
        <p>{{ 'patients.conflict.detail' | transloco }}</p>
        <button mat-stroked-button type="button" [disabled]="reloading()" (click)="reload.emit()">
          <mat-icon svgIcon="refresh" />
          {{ 'patients.conflict.reload' | transloco }}
        </button>
      </div>
    </div>
  `,
  styles: `
    .version-conflict {
      display: flex;
      gap: var(--ds-space-3);
      padding: var(--ds-space-3) var(--ds-space-4);
      border: var(--ds-border-width) solid var(--ds-color-warning);
      border-radius: var(--ds-radius-sm);
      background: var(--ds-color-warning-subtle);
      color: var(--ds-color-text);

      mat-icon {
        flex: none;
        color: var(--ds-color-warning);
      }

      p {
        margin: 0 0 var(--ds-space-2);
      }
    }

    .version-conflict__title {
      font-weight: var(--ds-font-weight-semibold);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class VersionConflictNotice {
  readonly reloading = input(false);
  readonly reload = output<void>();
}
