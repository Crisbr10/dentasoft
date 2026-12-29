import { HttpEventType, provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { WritableSignal, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { stable } from '../../../testing/stable';
import { ApiConfiguration } from '../../api/api-configuration';
import { DocumentDetails } from '../../api/models/document-details';
import { ActiveClinic, ClinicRole } from '../../core/clinic/active-clinic';
import { RuntimeConfigStore } from '../../core/config/runtime-config';
import { MAX_UPLOAD_BYTES } from './document-rules';
import { DocumentsTab } from './documents-tab';

const API = 'https://api.dentasoft.test';
const LIST = `${API}/api/v1/clinic/patients/p-1/documents`;
const STORAGE = 'https://s3.dentasoft.test';

// Invented documents.
const RADIOGRAPH: DocumentDetails = {
  id: 'd-1',
  category: 'RADIOGRAPH',
  originalName: 'panoramica.png',
  mediaType: 'image/png',
  scanStatus: 'CLEAN',
  createdAt: '2026-12-01T09:30:00Z',
};
const CONSENT: DocumentDetails = {
  id: 'd-2',
  category: 'CONSENT',
  originalName: 'consentimiento-firmado.pdf',
  mediaType: 'application/pdf',
  scanStatus: 'CLEAN',
  createdAt: '2026-12-02T10:00:00Z',
};
const PENDING: DocumentDetails = {
  id: 'd-3',
  category: 'REPORT',
  originalName: 'informe-nuevo.pdf',
  mediaType: 'application/pdf',
  scanStatus: 'PENDING_SCAN',
  createdAt: '2026-12-03T11:00:00Z',
};

describe('DocumentsTab', () => {
  let fixture: ComponentFixture<DocumentsTab>;
  let http: HttpTestingController;
  let roles: WritableSignal<readonly ClinicRole[]>;

  beforeEach(() => {
    roles = signal<readonly ClinicRole[]>(['ODONTOLOGO']);
    TestBed.configureTestingModule({
      imports: [DocumentsTab, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        { provide: ActiveClinic, useValue: { roles, id: signal('clinic-1') } },
        {
          provide: RuntimeConfigStore,
          useValue: { config: { apiUrl: API, authUrl: API, storageUrl: STORAGE } },
        },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    vi.restoreAllMocks();
    vi.useRealTimers();
    http.verify();
  });

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  /** Lets pending promises run and renders, without waiting on timers. */
  async function settle(): Promise<void> {
    for (let i = 0; i < 5; i++) {
      await stable(fixture);
      fixture.detectChanges();
    }
  }

  function lists(): TestRequest[] {
    return http.match((req) => req.method === 'GET' && req.url === LIST);
  }

  async function render(held: readonly ClinicRole[], documents: DocumentDetails[]): Promise<void> {
    roles.set(held);
    fixture = TestBed.createComponent(DocumentsTab);
    fixture.componentRef.setInput('patientId', 'p-1');
    fixture.detectChanges();
    const requests = lists();
    expect(requests).toHaveLength(1);
    requests[0].flush(documents);
    await settle();
  }

  function rows(): string[] {
    return [...root().querySelectorAll('tr[data-document]')].map(
      (row) => row.getAttribute('data-document') ?? '',
    );
  }

  async function openSelect(selector: string): Promise<string[]> {
    (root().querySelector(`${selector} .mat-mdc-select-trigger`) as HTMLElement).click();
    await settle();
    return options().map((option) => option.textContent!.trim());
  }

  /** The options of the panel opened last: a closed one may still be in the page. */
  function options(): HTMLElement[] {
    const panel = [...document.querySelectorAll('.mat-mdc-select-panel')].at(-1);
    return [...(panel?.querySelectorAll<HTMLElement>('mat-option') ?? [])];
  }

  async function pick(text: string): Promise<void> {
    const option = options().find((found) => found.textContent!.trim() === text);
    option!.click();
    await settle();
  }

  function drop(...files: File[]): void {
    // jsdom has no DataTransfer: the event carries the files as a browser's would.
    const event = new Event('drop', { cancelable: true });
    Object.defineProperty(event, 'dataTransfer', { value: { files } });
    root().querySelector('[data-drop-zone]')!.dispatchEvent(event);
    expect(event.defaultPrevented).toBe(true);
  }

  function pdf(name: string, size = 16): File {
    return new File([new Uint8Array(size)], name, { type: 'application/pdf' });
  }

  it('lists the documents with their category, date and status in words', async () => {
    await render(['ODONTOLOGO'], [RADIOGRAPH, PENDING, CONSENT]);

    expect(rows()).toEqual(['panoramica.png', 'informe-nuevo.pdf', 'consentimiento-firmado.pdf']);
    expect(root().textContent).toContain(es.documents.categories.RADIOGRAPH);
    expect(root().textContent).toContain('01/12/2026');
    expect(root().textContent).toContain(es.documents.scan.status.CLEAN);
    expect(root().textContent).toContain(es.documents.scan.status.PENDING_SCAN);
    // The pending document is watched: one check is waiting.
    fixture.destroy();
  });

  it('filters by category', async () => {
    await render(['ODONTOLOGO'], [RADIOGRAPH, CONSENT]);

    await openSelect('[data-category-filter]');
    await pick(es.documents.categories.CONSENT);

    expect(rows()).toEqual(['consentimiento-firmado.pdf']);

    await openSelect('[data-category-filter]');
    await pick(es.documents.categories.PHOTO);

    expect(rows()).toEqual([]);
    expect(root().textContent).toContain(es.documents.emptyCategory);
  });

  it('offers the clinical categories only to the clinical roles', async () => {
    await render(['RECEPCION'], [CONSENT]);

    const filter = await openSelect('[data-category-filter]');
    expect(filter).toEqual([
      es.documents.filter.all,
      es.documents.categories.CONSENT,
      es.documents.categories.QUOTE,
    ]);
    await pick(es.documents.filter.all);
    const upload = await openSelect('[data-upload-category]');
    expect(upload).toEqual([es.documents.categories.CONSENT, es.documents.categories.QUOTE]);
    await pick(es.documents.categories.CONSENT);
  });

  it('shows no upload to FACTURACION', async () => {
    await render(['FACTURACION'], [CONSENT]);

    expect(root().querySelector('[data-drop-zone]')).toBeNull();
    expect(rows()).toEqual(['consentimiento-firmado.pdf']);
  });

  it('says so when the patient has no documents, and still offers the upload', async () => {
    await render(['ODONTOLOGO'], []);

    expect(root().textContent).toContain(es.documents.empty);
    expect(root().querySelector('[data-drop-zone]')).not.toBeNull();
  });

  it('checks each file before uploading it, and uploads nothing it refuses', async () => {
    await render(['ODONTOLOGO'], []);

    drop(pdf('sin-categoria.pdf'));
    await settle();
    expect(root().textContent).toContain(es.documents.upload.refused.category);

    await openSelect('[data-upload-category]');
    await pick(es.documents.categories.REPORT);
    drop(
      pdf('enorme.pdf', MAX_UPLOAD_BYTES + 1),
      new File(['x'], 'nota.txt', { type: 'text/plain' }),
    );
    await settle();

    expect(root().textContent).toContain('El fichero ocupa más de 20 MB.');
    expect(root().textContent).toContain(es.documents.upload.refused.type);
    expect(http.match((req) => req.method === 'POST')).toHaveLength(0);
  });

  it('uploads a dropped file with its progress, then lists it as pending', async () => {
    vi.useFakeTimers({
      toFake: ['setTimeout', 'clearTimeout', 'requestAnimationFrame', 'cancelAnimationFrame'],
    });
    await render(['ODONTOLOGO'], [RADIOGRAPH]);
    await openSelect('[data-upload-category]');
    await pick(es.documents.categories.REPORT);

    drop(pdf('informe-nuevo.pdf'));
    await settle();
    const upload = http.expectOne((req) => req.method === 'POST' && req.url === LIST);
    expect(upload.request.params.get('category')).toBe('REPORT');
    expect(upload.request.headers.get('X-File-Name')).toBe('informe-nuevo.pdf');

    upload.event({ type: HttpEventType.UploadProgress, loaded: 8, total: 16 });
    await settle();
    expect(root().querySelector('[data-upload="informe-nuevo.pdf"]')!.textContent).toContain(
      '50 %',
    );
    expect(root().querySelector('mat-progress-bar')!.getAttribute('aria-label')).toBe(
      'Subida de informe-nuevo.pdf',
    );

    upload.flush(PENDING, { status: 201, statusText: 'Created' });
    await settle();
    lists()[0].flush([PENDING, RADIOGRAPH]);
    await settle();

    expect(rows()).toEqual(['informe-nuevo.pdf', 'panoramica.png']);
    expect(root().querySelector('[data-upload]')).toBeNull();
    fixture.destroy();
  });

  it('never uploads to another patient a file chosen for the one shown before', async () => {
    await render(['ODONTOLOGO'], []);
    await openSelect('[data-upload-category]');
    await pick(es.documents.categories.REPORT);

    drop(pdf('de-ana-1.pdf'), pdf('de-ana-2.pdf'));
    await settle();
    const first = http.expectOne((req) => req.method === 'POST');
    expect(first.request.url).toBe(LIST);

    fixture.componentRef.setInput('patientId', 'p-2');
    fixture.detectChanges();
    await settle();

    expect(first.cancelled).toBe(true);
    http.expectOne(`${API}/api/v1/clinic/patients/p-2/documents`).flush([]);
    await settle();
    expect(http.match((req) => req.method === 'POST')).toHaveLength(0);
    expect(root().querySelector('[data-upload]')).toBeNull();
  });

  it('shows why the backend refused an upload', async () => {
    await render(['ODONTOLOGO'], []);
    await openSelect('[data-upload-category]');
    await pick(es.documents.categories.PHOTO);

    drop(pdf('falso.pdf'));
    await settle();
    http
      .expectOne((req) => req.method === 'POST')
      .flush(
        { title: 'Tipo de fichero no admitido', detail: 'Solo se admiten imágenes.' },
        { status: 415, statusText: 'Unsupported Media Type' },
      );
    await settle();

    expect(root().textContent).toContain('Solo se admiten imágenes.');
  });

  describe('viewing and saving', () => {
    function urlRequest(id: string): TestRequest {
      return http.expectOne((req) => req.url === `${LIST}/${id}/download-url`);
    }

    it('offers to view or save a checked document only', async () => {
      await render(['ODONTOLOGO'], [PENDING, RADIOGRAPH]);

      const actions = [...root().querySelectorAll('tbody tr')].map((row) => [
        row.querySelector('[data-view]')?.getAttribute('aria-label') ?? null,
        row.querySelector('[data-download]')?.getAttribute('aria-label') ?? null,
      ]);
      expect(actions).toEqual([
        [null, null],
        ['Ver panoramica.png', 'Descargar panoramica.png'],
      ]);
    });

    it('opens the viewer, which asks for its own URL to show the document', async () => {
      await render(['ODONTOLOGO'], [RADIOGRAPH]);

      root().querySelector<HTMLButtonElement>('[data-view]')!.click();
      await settle();

      const request = urlRequest('d-1');
      expect(request.request.params.get('disposition')).toBe('INLINE');
      request.flush({ url: `${STORAGE}/b/x?sig=1`, expiresAt: '2030-01-01T00:00:00Z' });
      await settle();
      expect(document.querySelector('[data-viewer-image]')).not.toBeNull();
      expect(location.href).not.toContain('sig=1');
    });

    it('asks for a URL that saves the file at the moment of the click', async () => {
      const clicked: string[] = [];
      vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
        this: HTMLAnchorElement,
      ) {
        clicked.push(this.href);
      });
      await render(['ODONTOLOGO'], [CONSENT]);

      root().querySelector<HTMLButtonElement>('[data-download]')!.click();
      await settle();
      const request = urlRequest('d-2');
      expect(request.request.params.get('disposition')).toBe('ATTACHMENT');
      request.flush({ url: `${STORAGE}/b/y?sig=1`, expiresAt: '2030-01-01T00:00:00Z' });
      await settle();

      expect(clicked).toEqual([`${STORAGE}/b/y?sig=1`]);
      expect(root().querySelector('a[href*="sig=1"]')).toBeNull();
    });

    it("never shows on a patient's tab why a file of the one shown before was not saved", async () => {
      await render(['ODONTOLOGO'], [CONSENT]);

      // A failure shown, then a late one: neither belongs to the next patient.
      root().querySelector<HTMLButtonElement>('[data-download]')!.click();
      await settle();
      urlRequest('d-2').flush(null, { status: 503, statusText: 'Unavailable' });
      await settle();
      expect(root().textContent).toContain(es.documents.download.failed);
      root().querySelector<HTMLButtonElement>('[data-download]')!.click();
      await settle();
      const late = urlRequest('d-2');

      fixture.componentRef.setInput('patientId', 'p-2');
      fixture.detectChanges();
      await settle();
      http.expectOne(`${API}/api/v1/clinic/patients/p-2/documents`).flush([]);
      await settle();
      late.flush(null, { status: 503, statusText: 'Unavailable' });
      await settle();

      expect(root().textContent).not.toContain(es.documents.download.failed);
    });

    it('says why a file could not be saved', async () => {
      await render(['ODONTOLOGO'], [CONSENT]);

      root().querySelector<HTMLButtonElement>('[data-download]')!.click();
      await settle();
      urlRequest('d-2').flush(null, { status: 503, statusText: 'Unavailable' });
      await settle();

      expect(root().textContent).toContain(es.documents.download.failed);
    });
  });

  describe('waiting for the antivirus', () => {
    beforeEach(() =>
      vi.useFakeTimers({
        toFake: ['setTimeout', 'clearTimeout', 'requestAnimationFrame', 'cancelAnimationFrame'],
      }),
    );

    async function after(ms: number): Promise<void> {
      await vi.advanceTimersByTimeAsync(ms);
      await settle();
    }

    it('asks again after a growing wait, and stops once the scan ends', async () => {
      await render(['ODONTOLOGO'], [PENDING]);

      await after(1_999);
      expect(lists()).toHaveLength(0);
      await after(1);
      lists()[0].flush([PENDING]);
      await settle();

      await after(3_999);
      expect(lists()).toHaveLength(0);
      await after(1);
      lists()[0].flush([{ ...PENDING, scanStatus: 'CLEAN' }]);
      await settle();

      expect(root().textContent).toContain(es.documents.scan.status.CLEAN);
      await after(10 * 60_000);
      expect(lists()).toHaveLength(0);
    });

    it('drops a check overtaken by an upload, and keeps one wait only', async () => {
      await render(['ODONTOLOGO'], [PENDING]);
      await openSelect('[data-upload-category]');
      await pick(es.documents.categories.REPORT);

      await after(2_000);
      const staleCheck = lists();
      expect(staleCheck).toHaveLength(1);

      drop(pdf('otro.pdf'));
      await settle();
      http
        .expectOne((req) => req.method === 'POST')
        .flush(
          { ...PENDING, id: 'd-4', originalName: 'otro.pdf' },
          { status: 201, statusText: 'Created' },
        );
      await settle();
      lists()[0].flush([{ ...PENDING, id: 'd-4', originalName: 'otro.pdf' }, PENDING, RADIOGRAPH]);
      await settle();
      // The check sent before the upload answers last, with the list as it was then: without
      // the new document, which must not count as gone.
      staleCheck[0].flush([PENDING, RADIOGRAPH]);
      await settle();

      expect(rows()).toEqual(['otro.pdf', 'informe-nuevo.pdf', 'panoramica.png']);
      expect(root().textContent).not.toContain(es.documents.scan.unavailable.slice(10));
      // One wait only: the next check comes once, after the first wait of the new watch.
      await after(2_000);
      expect(lists()).toHaveLength(1);
      fixture.destroy();
    });

    it('stops asking when the user leaves the tab', async () => {
      await render(['ODONTOLOGO'], [PENDING]);

      fixture.destroy();
      await vi.advanceTimersByTimeAsync(10 * 60_000);

      expect(lists()).toHaveLength(0);
    });

    it('does not ask while its tab is hidden, and reads the list again on coming back', async () => {
      await render(['ODONTOLOGO'], [PENDING]);
      await after(2_000);
      const asked = lists();
      expect(asked).toHaveLength(1);

      fixture.componentRef.setInput('active', false);
      await settle();
      asked[0].flush([PENDING]);
      await after(10 * 60_000);
      expect(lists()).toHaveLength(0);

      fixture.componentRef.setInput('active', true);
      await settle();
      const [again] = lists();
      again.flush([PENDING, RADIOGRAPH]);
      await settle();
      expect(rows()).toEqual(['informe-nuevo.pdf', 'panoramica.png']);
      await after(2_000);
      lists()[0].flush([PENDING]);
      await settle();

      // Hidden with a check already on its timer: not even that one is sent.
      fixture.componentRef.setInput('active', false);
      await after(10 * 60_000);
      expect(lists()).toHaveLength(0);
    });

    it('does not start asking when an upload ends in a hidden tab', async () => {
      await render(['ODONTOLOGO'], []);
      await openSelect('[data-upload-category]');
      await pick(es.documents.categories.REPORT);
      drop(pdf('otro.pdf'));
      await settle();
      fixture.componentRef.setInput('active', false);
      await settle();

      http
        .expectOne((req) => req.method === 'POST')
        .flush({ ...PENDING, id: 'd-4' }, { status: 201, statusText: 'Created' });
      await settle();
      lists().forEach((request) => request.flush([PENDING]));
      await after(10 * 60_000);

      expect(lists()).toHaveLength(0);
    });

    it('gives up after a few minutes and says the document is still being checked', async () => {
      await render(['ODONTOLOGO'], [PENDING]);

      for (let i = 0; i < 20; i++) {
        await after(30_000);
        lists().forEach((request) => request.flush([PENDING]));
        await settle();
      }

      expect(root().textContent).toContain(es.documents.scan.stillChecking);
      await after(10 * 60_000);
      expect(lists()).toHaveLength(0);
    });

    it('says, without telling why, that a document that left the list is not available', async () => {
      await render(['ODONTOLOGO'], [PENDING, RADIOGRAPH]);

      await after(2_000);
      lists()[0].flush([RADIOGRAPH]);
      await settle();

      expect(root().textContent).toContain(
        '«informe-nuevo.pdf». El documento no ha superado la comprobación y no está disponible.',
      );
      expect(root().textContent).not.toMatch(/virus|infect/i);
      expect(rows()).toEqual(['panoramica.png']);
    });
  });
});
