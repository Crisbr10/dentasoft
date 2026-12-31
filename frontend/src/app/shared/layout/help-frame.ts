import { ChangeDetectionStrategy, Component, ElementRef, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

/**
 * The frame of the Help (DESIGN.md «Maquetación», «Ayuda»), instead of the shell: it opens without
 * a session, so it has no clinic, no menu of the application and no patient search. The page
 * scrolls, not a box inside it, so that it prints whole.
 *
 * The page brings its own `<main tabindex="-1">`, which the first link of the bar jumps to.
 * The `helpSearch` attribute puts a search in the middle of the bar.
 */
@Component({
  selector: 'app-help-frame',
  imports: [RouterLink, TranslocoPipe],
  template: `
    <header class="help-frame__bar">
      <button class="help-frame__skip" type="button" (click)="skip()">
        {{ 'help.skip' | transloco }}
      </button>
      <div class="help-frame__start">
        <span class="help-frame__brand">{{ 'app.name' | transloco }}</span>
        <a class="help-frame__home" routerLink="/ayuda">{{ 'help.title' | transloco }}</a>
      </div>
      <div class="help-frame__center"><ng-content select="[helpSearch]" /></div>
      <a class="help-frame__back" routerLink="/">{{ 'help.back' | transloco }}</a>
    </header>
    <ng-content />
  `,
  styles: `
    :host {
      display: block;
    }

    .help-frame__bar {
      position: sticky;
      inset-block-start: 0;
      z-index: 1;
      container-type: inline-size;
      display: flex;
      align-items: center;
      gap: var(--ds-space-4);
      block-size: var(--ds-topbar-height);
      padding-inline: var(--ds-space-4);
      border-block-end: var(--ds-border-width) solid var(--ds-color-border-subtle);
      background: var(--ds-color-surface);
    }

    .help-frame__start {
      display: flex;
      flex: 1 1 0;
      align-items: center;
      gap: var(--ds-space-3);
    }

    .help-frame__brand {
      font: var(--ds-font-section-title);
    }

    .help-frame__home {
      padding-inline-start: var(--ds-space-3);
      border-inline-start: var(--ds-border-width) solid var(--ds-color-border);
      color: var(--ds-color-text-secondary);
      font: var(--ds-font-body);
      text-decoration: none;
    }

    .help-frame__home:hover {
      color: var(--ds-color-text);
      text-decoration: underline;
    }

    .help-frame__center {
      flex: 0 1 28rem;
      min-inline-size: 0;
    }

    .help-frame__center:empty {
      display: none;
    }

    .help-frame__back {
      flex: 1 1 0;
      font: var(--ds-font-label);
      text-align: end;
    }

    // Only for whoever moves with the keyboard: it is seen when it has the focus.
    .help-frame__skip {
      position: absolute;
      inset-block-start: var(--ds-space-2);
      inset-inline-start: var(--ds-space-2);
      z-index: 1;
      padding: var(--ds-space-2) var(--ds-space-3);
      border: var(--ds-border-width) solid var(--ds-color-primary);
      border-radius: var(--ds-radius-sm);
      background: var(--ds-color-surface);
      color: var(--ds-color-primary);
      font: var(--ds-font-label);
    }

    .help-frame__skip:not(:focus) {
      inset-block-start: -100vh;
    }

    // On a phone the bar has room for the search and one way out.
    @container (inline-size < 40rem) {
      .help-frame__brand {
        display: none;
      }

      .help-frame__home {
        padding: 0;
        border: 0;
      }

      .help-frame__start,
      .help-frame__back {
        flex: 0 1 auto;
      }

      .help-frame__center {
        flex-grow: 1;
      }
    }

    @media print {
      .help-frame__bar {
        display: none;
      }
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HelpFrame {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;

  protected skip(): void {
    this.host.querySelector<HTMLElement>('main')?.focus();
  }
}
