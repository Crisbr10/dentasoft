import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  computed,
  inject,
  signal,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialog, MatDialogModule } from '@angular/material/dialog';
import { MatProgressSpinnerModule } from '@angular/material/progress-spinner';
import { DomSanitizer, SafeResourceUrl } from '@angular/platform-browser';
import { TranslocoPipe } from '@jsverse/transloco';

import { DocumentDetails } from '../../api/models/document-details';
import { Alert } from '../../shared/layout/alert';
import { DocumentLink, DocumentLinks } from './document-links';
import { isImage } from './document-rules';

export interface ViewerData {
  readonly patientId: string;
  readonly document: DocumentDetails;
}

/** How long before a URL expires the viewer asks for the next one. */
export const RENEW_BEFORE_MS = 20_000;
/** The shortest wait before renewing: every URL is audited, so the viewer never asks in a loop. */
export const MIN_RENEW_MS = 30_000;
/**
 * The longest wait: no URL lives longer than 5 minutes (ADR 0034). It also keeps a far expiry from
 * overflowing `setTimeout`, which would fire at once and ask in a loop.
 */
export const MAX_RENEW_MS = 5 * 60_000 - RENEW_BEFORE_MS;

/**
 * Shows a document in the browser (M05-T05): an image with `<img>` and a PDF with the browser's
 * own viewer in an `<iframe>`, both on a signed URL of the storage (ADR 0034). The page never
 * reads the file: the browser does, and a PDF viewer may read a large one in parts.
 *
 * The URL is asked for when the viewer opens and lives only here, while it is open. Before it
 * expires the viewer asks for another one: an image changes without notice, while a PDF viewer
 * loads again from the first page, because the page cannot read another origin's position. A PDF
 * gets the longest lifetime, 5 minutes, so that happens seldom.
 *
 * The `<iframe>` has no `sandbox`: it would stop the browser's PDF viewer. The storage only serves
 * the document under a signed URL, and the CSP lets frames come from its origin only.
 */
@Component({
  selector: 'app-document-viewer',
  imports: [Alert, MatButtonModule, MatDialogModule, MatProgressSpinnerModule, TranslocoPipe],
  template: `
    <h2 mat-dialog-title class="viewer__title">{{ data.document.originalName }}</h2>
    <mat-dialog-content class="viewer__content">
      @if (failed()) {
        <app-alert kind="error">{{ 'documents.viewer.failed' | transloco }}</app-alert>
        <button mat-stroked-button type="button" data-viewer-retry (click)="open()">
          {{ 'states.retry' | transloco }}
        </button>
      } @else if (link(); as current) {
        @if (image) {
          <img
            class="viewer__image"
            data-viewer-image
            referrerpolicy="no-referrer"
            [src]="current.url"
            [alt]="data.document.originalName"
            (load)="onImageLoad()"
            (error)="onImageError()"
          />
        } @else {
          <iframe
            class="viewer__frame"
            data-viewer-frame
            referrerpolicy="no-referrer"
            [src]="frameUrl()"
            [title]="data.document.originalName ?? ''"
          ></iframe>
        }
      } @else {
        <div class="viewer__loading" role="status">
          <mat-spinner diameter="24" aria-hidden="true" />
          <span>{{ 'states.loading' | transloco }}</span>
        </div>
      }
    </mat-dialog-content>
    <mat-dialog-actions [align]="'end'">
      <button mat-button type="button" [mat-dialog-close]="undefined">
        {{ 'documents.viewer.close' | transloco }}
      </button>
    </mat-dialog-actions>
  `,
  styles: `
    .viewer__title {
      overflow-wrap: anywhere;
    }

    .viewer__content {
      display: flex;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      block-size: 100%;
      max-block-size: none;
    }

    .viewer__image {
      max-inline-size: 100%;
      max-block-size: 100%;
      object-fit: contain;
    }

    .viewer__frame {
      flex: 1;
      inline-size: 100%;
      border: var(--ds-border-width) solid var(--ds-color-border-subtle);
    }

    .viewer__loading {
      display: flex;
      align-items: center;
      gap: var(--ds-space-2);
      color: var(--ds-color-text-secondary);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DocumentViewer {
  protected readonly data = inject<ViewerData>(MAT_DIALOG_DATA);
  private readonly links = inject(DocumentLinks);
  private readonly sanitizer = inject(DomSanitizer);

  protected readonly image = isImage(this.data.document);
  protected readonly link = signal<DocumentLink | null>(null);
  protected readonly failed = signal(false);
  // DocumentLinks has checked that the URL points to the storage, the only frame source the CSP allows.
  protected readonly frameUrl = computed<SafeResourceUrl | null>(() => {
    const current = this.link();
    return current ? this.sanitizer.bypassSecurityTrustResourceUrl(current.url) : null;
  });

  private timer: ReturnType<typeof setTimeout> | null = null;
  private retriedImage = false;
  private closed = false;
  /** Counts the requests: the answer of one overtaken by a later one is dropped. */
  private request = 0;

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      this.closed = true;
      this.clearTimer();
      // Nothing of the URL stays once the viewer is closed.
      this.link.set(null);
    });
    void this.open();
  }

  protected async open(): Promise<void> {
    this.clearTimer();
    this.failed.set(false);
    const request = ++this.request;
    try {
      const link = await this.links.inline(this.data.patientId, this.data.document);
      if (this.closed || request !== this.request) {
        return;
      }
      this.link.set(link);
      this.scheduleRenewal(link);
    } catch {
      if (!this.closed && request === this.request) {
        this.fail();
      }
    }
  }

  protected onImageLoad(): void {
    this.retriedImage = false;
  }

  /** An image that does not load, maybe because its URL expired: one more URL, then the error. */
  protected onImageError(): void {
    if (this.retriedImage) {
      this.fail();
      return;
    }
    this.retriedImage = true;
    void this.open();
  }

  /** Shows the error and asks for nothing more until the user tries again. */
  private fail(): void {
    // A renewal already asking is dropped too: it would start the wait again.
    this.request++;
    this.clearTimer();
    this.link.set(null);
    this.failed.set(true);
  }

  private scheduleRenewal(link: DocumentLink): void {
    this.clearTimer();
    const wait = Math.min(Math.max(link.lifetimeMs - RENEW_BEFORE_MS, MIN_RENEW_MS), MAX_RENEW_MS);
    this.timer = setTimeout(() => void this.open(), wait);
  }

  private clearTimer(): void {
    if (this.timer !== null) {
      clearTimeout(this.timer);
      this.timer = null;
    }
  }
}

/** Opens the viewer, as large as the window allows. */
export function openViewer(dialog: MatDialog, data: ViewerData): void {
  dialog.open(DocumentViewer, {
    data,
    width: '90vw',
    height: '90vh',
    maxWidth: '90vw',
    autoFocus: 'dialog',
  });
}
