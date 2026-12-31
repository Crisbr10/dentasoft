import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';

export type AlertKind = 'success' | 'info' | 'warning' | 'error';

/** The icon of each kind of notice (registered in core/icons). */
const ICON_OF: Record<AlertKind, string> = {
  success: 'check-circle',
  info: 'info',
  warning: 'warning',
  error: 'error',
};

/**
 * The notice of a screen (M00-T16), in place of the `X__notice` paragraphs and `.privacy-notice`
 * boxes each screen drew by itself. The screen projects the text, and may give a `title`. The
 * colours are the state's `-subtle` background and its strong colour for the text (DESIGN.md,
 * `alert-*`); the state is always said in words as well.
 *
 * Notices are `role="status"` and errors `role="alert"`. The live region is always rendered, so a
 * message that appears later is announced; while it has nothing to say it collapses and shows no
 * box, so the screen does not have to wrap it in an `@if`.
 *
 * Each kind has its icon (M00-T18). It is decorative: hidden from screen readers and outside the
 * live region, so only the text is announced. It follows the region and hides with it when empty.
 */
@Component({
  selector: 'app-alert',
  imports: [MatIconModule],
  template: `
    <div
      class="alert"
      [class]="'alert--' + kind()"
      [attr.role]="live() ? (kind() === 'error' ? 'alert' : 'status') : null"
    >
      @if (title(); as heading) {
        <p class="alert__title">{{ heading }}</p>
      }
      <ng-content />
    </div>
    <mat-icon
      class="alert__icon"
      [class]="'alert__icon--' + kind()"
      [svgIcon]="icon()"
      aria-hidden="true"
    />
  `,
  styles: `
    :host {
      display: block;
      position: relative;
    }

    // Room on the start side for the icon, which sits over the box (after it in the DOM, so an
    // empty region can hide it).
    .alert {
      margin-block-end: var(--ds-space-4);
      padding: var(--ds-space-3) var(--ds-space-4);
      padding-inline-start: calc(var(--ds-space-4) + var(--ds-space-6) + var(--ds-space-2));
      border-radius: var(--ds-radius-sm);
      font: var(--alert-font, var(--ds-font-body));
    }

    :host(:last-child) .alert {
      margin-block-end: 0;
    }

    .alert--success {
      background: var(--ds-color-success-subtle);
      color: var(--ds-color-success);
    }

    .alert--info {
      background: var(--ds-color-info-subtle);
      color: var(--ds-color-info);
    }

    .alert--warning {
      background: var(--ds-color-warning-subtle);
      color: var(--ds-color-warning);
    }

    .alert--error {
      background: var(--ds-color-error-subtle);
      color: var(--ds-color-error);
    }

    .alert__icon {
      position: absolute;
      inset-block-start: var(--ds-space-3);
      inset-inline-start: var(--ds-space-4);
      inline-size: var(--ds-space-6);
      block-size: var(--ds-space-6);
    }

    .alert__icon--success {
      color: var(--ds-color-success);
    }

    .alert__icon--info {
      color: var(--ds-color-info);
    }

    .alert__icon--warning {
      color: var(--ds-color-warning);
    }

    .alert__icon--error {
      color: var(--ds-color-error);
    }

    .alert__title {
      margin: 0;
      font-weight: var(--ds-font-weight-semibold);
    }

    // Nothing to say: no box and no room, but the live region stays in the page.
    .alert:empty {
      margin: 0;
      padding: 0;
    }

    .alert:empty + .alert__icon {
      display: none;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class Alert {
  /** `info` unless the notice confirms (`success`), warns (`warning`) or reports a failure (`error`). */
  readonly kind = input<AlertKind>('info');
  /** An optional title, already translated, above the text. */
  readonly title = input<string | undefined>(undefined);

  /**
   * Whether it is announced when it appears. `false` for a notice that is part of the text of the
   * page, such as «Conviene saber» in the Help.
   */
  readonly live = input(true);

  protected readonly icon = computed(() => ICON_OF[this.kind()]);
}
