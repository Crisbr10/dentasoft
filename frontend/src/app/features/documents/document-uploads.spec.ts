import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { HttpEventType } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';

import { ApiConfiguration } from '../../api/api-configuration';
import { DocumentUploads, UploadEvent } from './document-uploads';

const API = 'https://api.dentasoft.test';

describe('DocumentUploads', () => {
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('sends the file as the raw body, with its name encoded, and reports its progress', () => {
    const file = new File(['%PDF-1.7'], 'informe ñ 😀/1.pdf', { type: 'application/pdf' });
    const events: UploadEvent[] = [];

    TestBed.inject(DocumentUploads)
      .upload('p-1', 'REPORT', file)
      .subscribe((event) => events.push(event));

    const request = http.expectOne(
      (req) => req.url === `${API}/api/v1/clinic/patients/p-1/documents`,
    );
    expect(request.request.method).toBe('POST');
    expect(request.request.params.get('category')).toBe('REPORT');
    expect(request.request.body).toBe(file);
    expect(request.request.headers.get('Content-Type')).toBe('application/octet-stream');
    expect(request.request.headers.get('X-File-Name')).toBe(
      encodeURIComponent('informe ñ 😀/1.pdf'),
    );
    expect(request.request.reportProgress).toBe(true);

    request.event({ type: HttpEventType.UploadProgress, loaded: 4, total: 8 });
    request.flush(
      { id: 'd-1', scanStatus: 'PENDING_SCAN' },
      { status: 201, statusText: 'Created' },
    );

    expect(events).toEqual([
      { kind: 'progress', percent: 50 },
      { kind: 'done', document: { id: 'd-1', scanStatus: 'PENDING_SCAN' } },
    ]);
  });
});
