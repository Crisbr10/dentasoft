import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { ActiveClinic, ClinicRole } from '../../core/clinic/active-clinic';
import { PatientExport } from './patient-export';

const API = 'https://api.dentasoft.test';
const SEARCH = `${API}/api/v1/clinic/patients/search`;
const EXPORT = `${API}/api/v1/clinic/patients/p-1/export`;

// Invented patients.
const ANA = { id: 'p-1', recordNumber: 42, givenName: 'Ana', familyName: 'Prueba Ficticia' };
const OLD = {
  id: 'p-2',
  recordNumber: 7,
  givenName: 'Ana',
  familyName: 'Antigua',
  deactivatedAt: '2026-01-01T00:00:00Z',
};
const DOCUMENT = { patient: { recordNumber: 42 }, consents: [] };

describe('PatientExport', () => {
  let fixture: ComponentFixture<PatientExport>;
  let http: HttpTestingController;

  function setUp(roles: readonly ClinicRole[]): void {
    TestBed.configureTestingModule({
      imports: [PatientExport, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        { provide: ActiveClinic, useValue: { roles: signal(roles), id: signal('clinic-1') } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(PatientExport);
    fixture.detectChanges();
  }

  afterEach(() => {
    TestBed.inject(MatDialog).closeAll();
    http.verify();
    vi.restoreAllMocks();
  });

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  async function settle(): Promise<void> {
    await fixture.whenStable();
    fixture.detectChanges();
    await fixture.whenStable();
  }

  async function expectRequest(method: string, url: string): Promise<TestRequest> {
    let found: TestRequest[] = [];
    await vi.waitFor(async () => {
      await fixture.whenStable();
      found = http.match((req) => req.method === method && req.url === url);
      expect(found.length).toBe(1);
    });
    return found[0];
  }

  async function shows(text: string): Promise<void> {
    await vi.waitFor(async () => {
      await settle();
      expect(root().textContent).toContain(text);
    });
  }

  async function dialogButton(selector: string): Promise<HTMLButtonElement> {
    let found: HTMLButtonElement | undefined;
    await vi.waitFor(() => {
      found = [...document.querySelectorAll<HTMLButtonElement>(selector)].at(-1);
      expect(found?.textContent?.trim()).toBeTruthy();
    });
    return found!;
  }

  async function search(query: string): Promise<TestRequest> {
    const field = root().querySelector('input') as HTMLInputElement;
    field.value = query;
    field.dispatchEvent(new Event('input'));
    (root().querySelector('button[type="submit"]') as HTMLButtonElement).click();
    return expectRequest('POST', SEARCH);
  }

  async function found(): Promise<void> {
    (await search('Ana')).flush({ content: [ANA, OLD] });
    await shows('Prueba Ficticia');
  }

  function exportButton(id: string): HTMLButtonElement {
    return root().querySelector(`[data-patient="${id}"] button`) as HTMLButtonElement;
  }

  it('is a block titled by its own heading, with a search named by it', async () => {
    setUp(['ADMIN_CLINICA', 'ODONTOLOGO']);

    const section = root().querySelector('section[aria-labelledby]') as HTMLElement;
    const heading = section.querySelector('h3') as HTMLElement;
    expect(heading.id).toBe(section.getAttribute('aria-labelledby'));
    expect(heading.textContent?.trim()).toBe(es.privacy.export.title);
    expect(root().querySelector('form[role="search"]')?.getAttribute('aria-label')).toBe(
      es.privacy.export.title,
    );
    expect(root().querySelector('[role="status"]')?.textContent).toContain(
      es.privacy.export.warning.text,
    );
  });

  it('explains to an administrator without a clinical role who can export', async () => {
    setUp(['ADMIN_CLINICA', 'RECEPCION']);
    await settle();

    const unavailable = root().querySelector('[data-export-unavailable]');
    expect(unavailable?.textContent).toContain(es.privacy.export.notAllowed);
    expect(unavailable?.querySelector('[role="status"]')).not.toBeNull();
    expect(root().querySelector('form')).toBeNull();
  });

  it('looks the patient up by name or record number, deactivated ones included', async () => {
    setUp(['ADMIN_CLINICA', 'ODONTOLOGO']);

    const byName = await search('Ana');
    expect(byName.request.body).toEqual({ name: 'Ana', status: 'ALL' });
    expect(byName.request.params.get('size')).toBe('10');
    byName.flush({ content: [ANA, OLD] });
    await shows('Prueba Ficticia');
    expect(root().querySelector('[data-patient="p-2"]')?.textContent).toContain(
      es.privacy.export.deactivated,
    );

    const byRecord = await search('42');
    expect(byRecord.request.body).toEqual({ recordNumber: 42, status: 'ALL' });
    byRecord.flush({ content: [] });
    await shows(es.privacy.export.noResults);
    expect(root().querySelector('table')).toBeNull();
  });

  it('warns about health data and a secure channel, then downloads without keeping it', async () => {
    setUp(['ADMIN_CLINICA', 'HIGIENISTA']);
    expect(root().textContent).toContain(es.privacy.export.warning.title);
    let saved: Blob | undefined;
    const createObjectURL = vi.spyOn(URL, 'createObjectURL').mockImplementation((file) => {
      saved = file as Blob;
      return 'blob:export';
    });
    const revoke = vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => undefined);
    const setItem = vi.spyOn(Storage.prototype, 'setItem');
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
      this: HTMLAnchorElement,
    ) {
      expect(this.download).toBe('paciente-42.json');
      expect(this.href).toBe('blob:export');
    });
    await found();

    expect(exportButton('p-1').getAttribute('aria-label')).toBe(
      'Exportar los datos de Ana Prueba Ficticia (historia 42)',
    );
    exportButton('p-1').click();
    await dialogButton('.confirm-dialog__confirm');
    const message = document.querySelector('mat-dialog-content')?.textContent ?? '';
    expect(message).toContain('incluidos sus datos de salud');
    expect(message).toContain('por un canal seguro');
    expect(http.match((req) => req.url === EXPORT)).toEqual([]);
    (await dialogButton('.confirm-dialog__confirm')).click();

    (await expectRequest('GET', EXPORT)).flush(DOCUMENT);
    await shows('Descargado el fichero de la historia 42.');
    expect(createObjectURL).toHaveBeenCalledOnce();
    expect(click).toHaveBeenCalledOnce();
    expect(JSON.parse(await saved!.text())).toEqual(DOCUMENT);
    await vi.waitFor(() => expect(revoke).toHaveBeenCalledWith('blob:export'));
    expect(setItem).not.toHaveBeenCalled();
  });

  it('exports nothing when the confirmation is cancelled', async () => {
    setUp(['ADMIN_CLINICA', 'ODONTOLOGO']);
    await found();

    exportButton('p-1').click();
    (await dialogButton('.confirm-dialog__cancel')).click();
    await settle();

    expect(http.match((req) => req.url === EXPORT)).toEqual([]);
  });

  it('shows why the backend refused the export', async () => {
    setUp(['ADMIN_CLINICA', 'ODONTOLOGO']);
    await found();

    exportButton('p-1').click();
    (await dialogButton('.confirm-dialog__confirm')).click();
    (await expectRequest('GET', EXPORT)).flush(
      { title: 'Sin permiso', detail: 'No tienes permiso para exportar este paciente.' },
      { status: 403, statusText: 'Forbidden' },
    );

    await shows('No tienes permiso para exportar este paciente.');
  });
});
