import { HttpClient, HttpEventType, HttpHeaders } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, filter, map } from 'rxjs';

import { ApiConfiguration } from '../../api/api-configuration';
import { upload } from '../../api/fn/patient-documents-controller/upload';
import { DocumentDetails } from '../../api/models/document-details';
import { DocumentCategory } from './document-rules';

/** How an upload goes: its progress, from 0 to 100, and then the document the backend created. */
export type UploadEvent =
  | { readonly kind: 'progress'; readonly percent: number }
  | { readonly kind: 'done'; readonly document: DocumentDetails };

/** The header with the file's name, encoded so any character reaches the backend (ADR 0033). */
export const FILE_NAME_HEADER = 'X-File-Name';

/**
 * Uploads a document as the raw body of the request, as the backend expects it
 * (`application/octet-stream`, with its length), reporting its progress. The generated client
 * sends no body for this operation, so the request is built here, on its path: the interceptor
 * adds the token and the clinic, as to any request to the API.
 *
 * The browser reads the file as it sends it; JavaScript never holds its content.
 */
@Injectable({ providedIn: 'root' })
export class DocumentUploads {
  private readonly http = inject(HttpClient);
  private readonly config = inject(ApiConfiguration);

  upload(patientId: string, category: DocumentCategory, file: File): Observable<UploadEvent> {
    const url =
      this.config.rootUrl + upload.PATH.replace('{patientId}', encodeURIComponent(patientId));
    return this.http
      .post<DocumentDetails>(url, file, {
        params: { category },
        headers: new HttpHeaders({
          'Content-Type': 'application/octet-stream',
          [FILE_NAME_HEADER]: encodeURIComponent(file.name),
        }),
        reportProgress: true,
        observe: 'events',
      })
      .pipe(
        filter(
          (event) =>
            event.type === HttpEventType.UploadProgress || event.type === HttpEventType.Response,
        ),
        map((event): UploadEvent => {
          if (event.type === HttpEventType.Response) {
            return { kind: 'done', document: event.body ?? {} };
          }
          const total = event.total ?? file.size;
          const percent = total > 0 ? Math.round((event.loaded / total) * 100) : 0;
          return { kind: 'progress', percent: Math.min(percent, 100) };
        }),
      );
  }
}
