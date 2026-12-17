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
import { MAX_RENEW_MS, MIN_RENEW_MS, RENEW_BEFORE_MS, openViewer } from './document-viewer';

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
    vi.useFakeTimers({
      toFake: [
        'setTimeout',
        'clearTimeout',
        'requestAnimationFrame',
        'cancelAnimationFrame',
        'Date',
      ],
    });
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

  /**
   * Waits for the view. Angular schedules change detection with a timer that races an animation
   * frame; with fake timers neither fires alone, so the timers already due are run first (a bare
   * whenStable hung in the CI, where no real frame came). The clock stays still: the tests below
   * measure the waits to the millisecond.
   */
  async function stable(): Promise<void> {
    let done = false;
    const view = fixture.whenStable().then(() => (done = true));
    for (let turn = 0; !done && turn < 30; turn++) {
      await vi.advanceTimersByTimeAsync(0);
    }
    if (!done) {
      throw new Error('The view was not stable after 30 turns');
    }
    await view;
  }

  async function settle(): Promise<void> {
    for (let i = 0; i < 5; i++) {
      await stable();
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

  it('renews by the lifetime signed in the URL, whatever the clock says', async () => {
    openViewer(fixture.componentInstance.dialog, { patientId: 'p-1', document: PNG });
    await settle();
    // An expiry that looks past, as with a clock that is ahead: the signed 120 s still count.
    urlRequests('d-2')[0].flush({
      url: `${STORAGE}/b/foto?X-Amz-Expires=120&sig=1`,
      expiresAt: '2000-01-01T00:00:00Z',
    });
    await settle();

    await vi.advanceTimersByTimeAsync(120_000 - RENEW_BEFORE_MS - 1);
    expect(urlRequests('d-2')).toHaveLength(0);
    await vi.advanceTimersByTimeAsync(1);
    expect(urlRequests('d-2')).toHaveLength(1);
  });

  it('never renews sooner than its shortest wait, however short the URL', async () => {
    await open(PNG, `${STORAGE}/b/foto?X-Amz-Expires=10&sig=1`, 2);

    // Every URL is audited: never more than one each 30 seconds.
    expect(MIN_RENEW_MS).toBe(30_000);
    await vi.advanceTimersByTimeAsync(30_000 - 1);
    expect(urlRequests('d-2')).toHaveLength(0);
    await vi.advanceTimersByTimeAsync(1);
    expect(urlRequests('d-2')).toHaveLength(1);
  });

  it('renews within 5 minutes even when the expiry is far away', async () => {
    // Years ahead: a wait that long would overflow the timer and fire at once.
    await open(PNG, `${STORAGE}/b/foto?sig=1`, 3 * 365 * 24 * 60);

    expect(MAX_RENEW_MS).toBe(5 * 60_000 - RENEW_BEFORE_MS);
    await vi.advanceTimersByTimeAsync(1_000);
    expect(urlRequests('d-2')).toHaveLength(0);
    await vi.advanceTimersByTimeAsync(MAX_RENEW_MS - 1_000);
    expect(urlRequests('d-2')).toHaveLength(1);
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
    // Once it says it failed, it asks for no more URLs while it stays open.
    await vi.advanceTimersByTimeAsync(30 * 60_000);
    expect(urlRequests('d-2')).toHaveLength(0);
  });

  it('drops a renewal that was asking when the image failed for good', async () => {
    await open(PNG, `${STORAGE}/b/foto?X-Amz-Expires=120&sig=1`, 2);
    document.querySelector('[data-viewer-image]')!.dispatchEvent(new Event('error'));
    await settle();
    urlRequests('d-2')[0].flush({
      url: `${STORAGE}/b/foto?X-Amz-Expires=120&sig=2`,
      expiresAt: new Date(Date.now() + 120_000).toISOString(),
    });
    await settle();

    // The renewal starts, and the image fails for good before it answers.
    await vi.advanceTimersByTimeAsync(120_000 - RENEW_BEFORE_MS);
    const renewal = urlRequests('d-2');
    expect(renewal).toHaveLength(1);
    document.querySelector('[data-viewer-image]')!.dispatchEvent(new Event('error'));
    await settle();
    renewal[0].flush({
      url: `${STORAGE}/b/foto?X-Amz-Expires=120&sig=3`,
      expiresAt: new Date(Date.now() + 120_000).toISOString(),
    });
    await settle();

    expect(document.body.textContent).toContain(es.documents.viewer.failed);
    expect(document.querySelector('[data-viewer-image]')).toBeNull();
    expect(document.body.innerHTML).not.toContain('sig=3');
    await vi.advanceTimersByTimeAsync(30 * 60_000);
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
