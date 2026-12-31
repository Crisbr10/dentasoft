import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { TranslocoPipe } from '@jsverse/transloco';

import { Alert } from '../../shared/layout/alert';
import { GuideImage } from './guide-model';
import { HelpDownload } from './help-download';

/**
 * A capture of a guide, downloaded when it is about to be seen. If it cannot be, what it shows is
 * said in words, which is its alternative text, with «Reintentar».
 */
@Component({
  selector: 'app-guide-capture',
  imports: [Alert, MatButtonModule, MatIconModule, TranslocoPipe],
  template: `
    @if (failed()) {
      <app-alert kind="warning">
        {{ 'help.page.captureFailed' | transloco }}
        <em [textContent]="image().alt"></em>
        <p class="capture__retry">
          <button mat-stroked-button type="button" (click)="retry()">
            <mat-icon svgIcon="refresh" />
            {{ 'states.retry' | transloco }}
          </button>
        </p>
      </app-alert>
    } @else {
      <img
        class="capture"
        loading="lazy"
        decoding="async"
        [attr.width]="image().width"
        [attr.height]="image().height"
        [src]="src()"
        [alt]="image().alt"
        (error)="failed.set(true)"
      />
    }
  `,
  styles: `
    :host {
      display: block;
      margin-block: var(--ds-space-3);
    }

    .capture {
      display: block;
      box-sizing: border-box;
      max-inline-size: 100%;
      block-size: auto;
      border: var(--ds-border-width) solid var(--ds-color-border-subtle);
      border-radius: var(--ds-radius-md);
    }

    .capture__retry {
      margin: var(--ds-space-2) 0 0;
    }

    @media print {
      :host {
        break-inside: avoid;
      }
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class GuideCapture {
  private readonly download = inject(HelpDownload);

  readonly image = input.required<GuideImage>();
  protected readonly failed = signal(false);
  private readonly tries = signal(0);
  /** Another address each time: some browsers keep the failure of the first one. */
  protected readonly src = computed(() =>
    this.tries() === 0 ? this.image().src : `${this.image().src}?intento=${this.tries()}`,
  );

  protected async retry(): Promise<void> {
    this.tries.update((tries) => tries + 1);
    try {
      await this.download.again(() => fetchImage(this.src()));
      this.failed.set(false);
    } catch {
      // The notice is still there.
    }
  }
}

/** Downloads an image without showing it, to know whether it can be. */
function fetchImage(src: string): Promise<void> {
  return new Promise((resolve, reject) => {
    const image = new Image();
    image.onload = () => resolve();
    image.onerror = () => reject(new Error('The capture was not downloaded'));
    image.src = src;
  });
}
