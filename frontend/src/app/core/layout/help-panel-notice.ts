import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  inject,
  input,
  output,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { serverAnswers } from '../config/server-answers';

/** `outdated`: a new version was deployed with the tab open, and its files are no longer there. */
export type PanelDownloadState = 'loading' | 'ready' | 'failed' | 'outdated';

/**
 * Where a download of the panel is left when it fails. Trying again is offered once: if that fails
 * too and the server answers, no other try will work. The page is never loaded again from here, as
 * `/ayuda` does: something may be half written behind the panel.
 */
export async function failedDownload(retry: boolean): Promise<PanelDownloadState> {
  return retry && (await serverAnswers()) ? 'outdated' : 'failed';
}

/** What the panel says while something is downloaded, and when it could not be. */
@Component({
  selector: 'app-help-panel-notice',
  imports: [MatButtonModule, MatIconModule, MatProgressSpinnerModule, RouterLink, TranslocoPipe],
  template: `
    @switch (state()) {
      @case ('loading') {
        <div class="notice notice--loading" role="status">
          <mat-spinner diameter="24" aria-hidden="true" />
          <span>{{ 'states.loading' | transloco }}</span>
        </div>
      }
      @case ('failed') {
        <div class="notice" role="alert">
          <p>{{ 'help.panel.failed' | transloco }}</p>
          <button mat-stroked-button type="button" (click)="again()">
            <mat-icon svgIcon="refresh" />
            {{ 'states.retry' | transloco }}
          </button>
        </div>
      }
      @case ('outdated') {
        <div class="notice" role="alert">
          <p>{{ 'help.panel.outdated' | transloco }}</p>
          <a [routerLink]="slug() ? ['/ayuda', slug()] : '/ayuda'" target="_blank"
            >{{ (slug() ? 'help.panel.full' : 'help.panel.all') | transloco
            }}<span class="cdk-visually-hidden"> {{ 'help.panel.newTab' | transloco }}</span></a
          >
        </div>
      }
    }
  `,
  styles: `
    .notice {
      display: flex;
      flex-direction: column;
      align-items: flex-start;
      gap: var(--ds-space-3);

      p {
        margin: 0;
      }
    }

    .notice--loading {
      flex-direction: row;
      align-items: center;
      color: var(--ds-color-text-secondary);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HelpPanelNotice {
  readonly state = input.required<PanelDownloadState>();
  /** The guide of the screen, or null if it has none. */
  readonly slug = input.required<string | null>();
  readonly retry = output<void>();

  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;

  protected again(): void {
    // The button is about to go: without this the focus would be lost with it.
    this.host.closest('dialog')?.querySelector('h2')?.focus();
    this.retry.emit();
  }
}
