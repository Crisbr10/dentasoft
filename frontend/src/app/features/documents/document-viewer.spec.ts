import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { Component, inject } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { DocumentDetails } from '../../api/models/document-details';
import { RuntimeConfigStore } from '../../core/config/runtime-config';
import { RENEW_BEFORE_MS, openViewer } from './document-viewer';

const API = 'https://api.dentasoft.test';
const STORAGE = 'https://s3.dentasoft.test';
const PDF: DocumentDetails = {
  id: 'd-1',
  mediaType: 'application/pdf',
  originalName: 'informe.pdf',
};
const PNG: DocumentDetails = { id: 'd-2', mediaType: 'image/png', originalName: 'foto.png' };

@Component({ template: '' })
class Host {
  readonly dialog = inject(MatDialog);
}

describe('DocumentViewer', () => {
  let fixture: ComponentFixture<Host>;
  let http: HttpTestingController;

  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] });
    vi.setSystemTime(new Date('2026-12-12T10:00:00Z'));
    TestBed.configureTestingModule({
      imports: [Host, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        {
          provide: RuntimeConfigStore,
          useValue: { config: { apiUrl: API, authUrl: API, storageUrl: STORAGE } },
        },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(Host);
  });

  afterEach(() => {
    fixture.componentInstance.dialog.closeAll();
    vi.useRealTimers();
    http.verify();
  });

  async function settle(): Promise<void> {
    for (let i = 0; i < 5; i++) {
      await fixture.whenStable();
      fixture.detectChanges();
    }
  }

  function urlRequests(id: string): TestRequest[] {
    return http.match(
      (req) => req.url === `${API}/api/v1/clinic/patients/p-1/documents/${id}/download-url`,
    );
  }

  async function open(document: DocumentDetails, url: string, minutes: number): Promise<void> {
    openViewer(fixture.componentInstance.dialog, { patientId: 'p-1', document });
    await settle();
    const requests = urlRequests(document.id!);
    expect(requests).toHaveLength(1);
    requests[0].flush({ url, expiresAt: new Date(Date.now() + minutes * 60_000).toISOString() });
    await settle();
  }

  it('shows an image with <img> on its signed URL, asked for when it opens', async () => {
    await open(PNG, `${STORAGE}/b/foto?sig=1`, 2);

    const image = document.querySelector<HTMLImageElement>('[data-viewer-image]')!;
    expect(image.src).toBe(`${STORAGE}/b/foto?sig=1`);
    expect(image.alt).toBe('foto.png');
    expect(image.getAttribute('referrerpolicy')).toBe('no-referrer');
    expect(document.querySelector('[data-viewer-frame]')).toBeNull();
    expect(location.href).not.toContain('sig=1');
  });

  it('shows a PDF in the browser viewer, with the longest lifetime', async () => {
    openViewer(fixture.componentInstance.dialog, { patientId: 'p-1', document: PDF });
    await settle();
    const request = urlRequests('d-1')[0];
    expect(request.request.params.get('lifetime')).toBe('MAXIMUM');
    request.flush({
      url: `${STORAGE}/b/informe?sig=1`,
      expiresAt: new Date(Date.now() + 5 * 60_000).toISOString(),
    });
    await settle();

    const frame = document.querySelector<HTMLIFrameElement>('[data-viewer-frame]')!;
    expect(frame.src).toBe(`${STORAGE}/b/informe?sig=1`);
    expect(frame.title).toBe('informe.pdf');
    expect(frame.hasAttribute('sandbox')).toBe(false);
    expect(frame.getAttribute('referrerpolicy')).toBe('no-referrer');
  });

  it('asks for another URL before the one shown expires', async () => {
    await open(PNG, `${STORAGE}/b/foto?sig=1`, 2);

    await vi.advanceTimersByTimeAsync(2 * 60_000 - RENEW_BEFORE_MS - 1);
    expect(urlRequests('d-2')).toHaveLength(0);
    await vi.advanceTimersByTimeAsync(1);
    urlRequests('d-2')[0].flush({
      url: `${STORAGE}/b/foto?sig=2`,
      expiresAt: new Date(Date.now() + 2 * 60_000).toISOString(),
    });
    await settle();

    expect(document.querySelector<HTMLImageElement>('[data-viewer-image]')!.src).toBe(
      `${STORAGE}/b/foto?sig=2`,
    );
  });

  it('asks for nothing more once closed', async () => {
    await open(PDF, `${STORAGE}/b/informe?sig=1`, 5);

    fixture.componentInstance.dialog.closeAll();
    await settle();
    await vi.advanceTimersByTimeAsync(30 * 60_000);

    expect(urlRequests('d-1')).toHaveLength(0);
  });

  it('asks once more when an image does not load, then says it failed', async () => {
    await open(PNG, `${STORAGE}/b/foto?sig=1`, 2);

    document.querySelector('[data-viewer-image]')!.dispatchEvent(new Event('error'));
    await settle();
    urlRequests('d-2')[0].flush({
      url: `${STORAGE}/b/foto?sig=2`,
      expiresAt: new Date(Date.now() + 2 * 60_000).toISOString(),
    });
    await settle();
    document.querySelector('[data-viewer-image]')!.dispatchEvent(new Event('error'));
    await settle();

    expect(document.body.textContent).toContain(es.documents.viewer.failed);
    expect(urlRequests('d-2')).toHaveLength(0);
  });

  it('says it failed when the backend gives no URL, and tries again when asked', async () => {
    openViewer(fixture.componentInstance.dialog, { patientId: 'p-1', document: PDF });
    await settle();
    urlRequests('d-1')[0].flush(null, { status: 500, statusText: 'Error' });
    await settle();
    expect(document.body.textContent).toContain(es.documents.viewer.failed);

    document.querySelector<HTMLButtonElement>('[data-viewer-retry]')!.click();
    await settle();
    const again = urlRequests('d-1');
    expect(again).toHaveLength(1);
    again[0].flush(null, { status: 500, statusText: 'Error' });
    await settle();
  });
});
