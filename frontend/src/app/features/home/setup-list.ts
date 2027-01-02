import { ChangeDetectionStrategy, Component, computed, input, output } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { StepState } from '../../api/models/step-state';
import { FormSection } from '../../shared/layout/form-section';
import { SETUP_LINKS, SetupState } from './setup-steps';

const ICONS: Readonly<Record<SetupState, string>> = {
  DONE: 'check-circle',
  PENDING: 'info',
  UNKNOWN: 'warning',
};

/**
 * What a new clinic still needs before its first appointment (M00-T29), each step with a link to
 * where it is done. The first one pending stands out. Nothing is ticked by hand: the backend reads
 * it from the clinic's own data.
 */
@Component({
  selector: 'app-setup-list',
  imports: [FormSection, MatButtonModule, MatIconModule, RouterLink, TranslocoPipe],
  template: `
    <app-form-section [title]="'home.setup.title' | transloco">
      <div class="setup__intro">
        <p class="setup__progress">
          {{ 'home.setup.progress' | transloco: { done: done(), total: steps().length } }}
        </p>
        <button
          mat-button
          type="button"
          [disabled]="busy()"
          disabledInteractive
          (click)="dismissed.emit()"
        >
          {{ 'home.setup.hide' | transloco }}
        </button>
      </div>
      <ol class="setup__steps">
        @for (step of rows(); track step.id) {
          <li
            class="setup__step"
            [class.setup__step--next]="step.next"
            [attr.aria-current]="step.next ? 'step' : null"
            [attr.data-step]="step.id"
            [attr.data-state]="step.state"
          >
            <div class="setup__what">
              <h3 class="setup__title">{{ step.key + '.title' | transloco }}</h3>
              <p class="setup__text">{{ step.key + '.text' | transloco }}</p>
            </div>
            <p class="setup__state">
              <mat-icon [svgIcon]="step.icon" aria-hidden="true" />
              {{ 'home.setup.state.' + step.state | transloco }}
            </p>
            <div class="setup__action">
              @let title = step.key + '.title' | transloco;
              @let action = step.actionKey | transloco;
              @if (step.next) {
                <a
                  mat-flat-button
                  [routerLink]="step.address"
                  [fragment]="step.fragment"
                  [attr.aria-label]="action + ': ' + title"
                  >{{ action }}</a
                >
              } @else {
                <a
                  mat-stroked-button
                  [routerLink]="step.address"
                  [fragment]="step.fragment"
                  [attr.aria-label]="action + ': ' + title"
                  >{{ action }}</a
                >
              }
            </div>
          </li>
        }
      </ol>
    </app-form-section>
  `,
  styles: `
    :host {
      display: block;
      container-type: inline-size;
    }

    .setup__intro {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: var(--ds-space-2) var(--ds-space-4);
      margin-block-end: var(--ds-space-4);
    }

    .setup__progress,
    .setup__text,
    .setup__state {
      margin: 0;
      color: var(--ds-color-text-secondary);
      font: var(--ds-font-body);
    }

    .setup__steps {
      // The background of a step stays inside the rounded corners.
      overflow: hidden;
      margin: 0;
      padding: 0;
      border: var(--ds-border-width) solid var(--ds-color-border-subtle);
      border-radius: var(--ds-radius-md);
      background: var(--ds-color-surface);
      list-style: none;
    }

    .setup__step {
      display: grid;
      grid-template-columns: minmax(0, 1fr) 9rem 12rem;
      align-items: center;
      gap: var(--ds-space-2) var(--ds-space-4);
      padding: var(--ds-space-4);
    }

    .setup__step + .setup__step {
      border-block-start: var(--ds-border-width) solid var(--ds-color-border-subtle);
    }

    .setup__step--next {
      background: var(--ds-color-primary-subtle);
    }

    .setup__title {
      margin: 0;
      color: var(--ds-color-text);
      font: var(--ds-font-subsection-title);
    }

    .setup__state {
      display: flex;
      align-items: center;
      gap: var(--ds-space-2);
      font: var(--ds-font-label);
    }

    .setup__state mat-icon {
      flex: none;
    }

    .setup__step[data-state='DONE'] .setup__state {
      color: var(--ds-color-success);
    }

    .setup__step[data-state='UNKNOWN'] .setup__state {
      color: var(--ds-color-warning);
    }

    .setup__action {
      justify-self: end;
    }

    // One thing under the other, with the state next to what it is about.
    @container (width < 45rem) {
      .setup__step {
        grid-template-columns: minmax(0, 1fr);
      }

      .setup__action {
        justify-self: start;
      }
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SetupList {
  readonly steps = input.required<readonly StepState[]>();
  /** Hiding it is on its way. */
  readonly busy = input(false);
  /** The user does not want to see the list any more. */
  readonly dismissed = output();

  protected readonly done = computed(
    () => this.steps().filter((step) => step.state === 'DONE').length,
  );

  protected readonly rows = computed(() => {
    const next = this.steps().find((step) => step.state === 'PENDING')?.step;
    return this.steps().flatMap(({ step: id, state }) => {
      if (!id || !state) {
        return [];
      }
      const key = `home.setup.steps.${id}`;
      return [
        {
          ...SETUP_LINKS[id],
          id,
          state,
          key,
          icon: ICONS[state],
          next: id === next,
          actionKey: state === 'PENDING' ? `${key}.action` : 'home.setup.open',
        },
      ];
    });
  });
}
