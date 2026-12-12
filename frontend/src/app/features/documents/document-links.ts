import { Injectable, inject } from '@angular/core';

import { Api } from '../../api/api';
import { issueDocumentDownloadUrl } from '../../api/fn/patient-documents-controller/issue-document-download-url';
import { DocumentDetails } from '../../api/models/document-details';
import { RuntimeConfigStore } from '../../core/config/runtime-config';
import { isImage } from './document-rules';

/** A signed URL and how long it works from now. Held only while it is used, never stored. */
export interface DocumentLink {
  readonly url: string;
  readonly lifetimeMs: number;
}

/**
 * The signed URLs of a patient's documents (M05-T03, ADR 0034), asked for at the moment they are
 * used: to show a document (`INLINE`, the viewer only) or to save it (`ATTACHMENT`). Each one is
 * audited by the backend. A URL is never kept in a shared state, in the screen's URL or in the
 * history: whoever has it can download the document until it expires.
 *
 * The viewer asks for the longest lifetime for a PDF only, which the browser may read in parts
 * while it is open; an image is read at once.
 *
 * A URL that does not point to the origin of the downloads (DENTASOFT_S3_PUBLIC_ENDPOINT) is
 * refused: the page never shows or opens anything else, whatever the API answers.
 */
@Injectable({ providedIn: 'root' })
export class DocumentLinks {
  private readonly api = inject(Api);
  private readonly config = inject(RuntimeConfigStore);

  /** A URL for the viewer. */
  inline(patientId: string, document: DocumentDetails): Promise<DocumentLink> {
    return this.issue(patientId, document, 'INLINE');
  }

  /** A URL that saves the document as a file. */
  attachment(patientId: string, document: DocumentDetails): Promise<DocumentLink> {
    return this.issue(patientId, document, 'ATTACHMENT');
  }

  /** Saves the document: the browser downloads it straight from the storage, not through the page. */
  async download(patientId: string, document: DocumentDetails): Promise<void> {
    const { url } = await this.attachment(patientId, document);
    const link = globalThis.document.createElement('a');
    link.href = url;
    link.rel = 'noopener noreferrer';
    // The response is an attachment, so the page stays where it is and the history does not change.
    link.click();
  }

  private async issue(
    patientId: string,
    document: DocumentDetails,
    disposition: 'INLINE' | 'ATTACHMENT',
  ): Promise<DocumentLink> {
    const response = await this.api.invoke(issueDocumentDownloadUrl, {
      patientId,
      documentId: document.id ?? '',
      disposition,
      lifetime: disposition === 'INLINE' && !isImage(document) ? 'MAXIMUM' : 'DEFAULT',
    });
    const url = response.url ?? '';
    const storage = new URL(this.config.config.storageUrl).origin;
    if (!URL.canParse(url) || new URL(url).origin !== storage) {
      throw new Error('The download URL does not point to the storage');
    }
    const lifetimeMs = lifetimeOf(new URL(url), response.expiresAt);
    if (lifetimeMs === null) {
      throw new Error('The download URL has no lifetime');
    }
    return { url, lifetimeMs };
  }
}

/**
 * How long the URL works from now. The lifetime signed in it (`X-Amz-Expires`, in seconds) counts
 * from when it was signed, a moment ago, and needs no clock: a workstation whose clock is off would
 * otherwise renew it too often, and every URL is audited. The expiry of the answer is the fallback
 * for a storage that signs otherwise. Null when there is neither.
 */
function lifetimeOf(url: URL, expiresAt: string | undefined): number | null {
  const signed = Number(url.searchParams.get('X-Amz-Expires'));
  if (Number.isInteger(signed) && signed > 0) {
    return signed * 1000;
  }
  const untilExpiry = Date.parse(expiresAt ?? '') - Date.now();
  return untilExpiry > 0 ? untilExpiry : null;
}
