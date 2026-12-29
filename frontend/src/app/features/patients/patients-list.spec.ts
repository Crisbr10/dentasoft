import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { WritableSignal, signal } from '@angular/core';
import { OverlayContainer } from '@angular/cdk/overlay';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { PatientSummary } from '../../api/models/patient-summary';
import { ActiveClinic, ClinicRole } from '../../core/clinic/active-clinic';
import { PatientSearchState } from './patient-search-state';
import { PatientsList } from './patients-list';

const API = 'https://api.dentasoft.test';
const LEFT_COUNT = `${API}/api/v1/clinic/patients/deactivated-with-appointments/count`;
const SEARCH = `${API}/api/v1/clinic/patients/search`;

// Invented patients: never real data, not even in tests (AGENTS.md).
const ANA: PatientSummary = {
  id: '0190a1b2-0000-7000-8000-000000000001',
  recordNumber: 12,
  givenName: 'Ana',
  familyName: 'Prueba Ejemplo',
  birthDate: '1980-03-04',
  phone: '+34 600 000 001',
};
const LUIS: PatientSummary = {
  id: '0190a1b2-0000-7000-8000-000000000002',
  recordNumber: 13,
  givenName: 'Luis',
  familyName: 'Inventado',
  deactivatedAt: '2026-11-30T10:00:00Z',
};

const ANA_SEARCH = { query: 'Ana', status: 'ACTIVE' } as const;

function page(content: PatientSummary[], number = 0, totalElements = content.length) {
  return { content, page: { number, size: 20, totalElements, totalPages: 1 } };
}

describe('PatientsList', () => {
  let fixture: ComponentFixture<PatientsList>;
  let http: HttpTestingController;
  let roles: WritableSignal<readonly ClinicRole[]>;
  let clinicId: WritableSignal<string | null>;

  beforeEach(() => {
    roles = signal<readonly ClinicRole[]>(['RECEPCION']);
    clinicId = signal<string | null>('clinic-1');
    TestBed.configureTestingModule({
      imports: [PatientsList, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        { provide: ActiveClinic, useValue: { roles, id: clinicId } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    // The notice for administrators asks for its number, which is not what these tests are about.
    http.match(LEFT_COUNT);
    http.verify();
    vi.restoreAllMocks();
  });

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  async function expectSearch(): Promise<TestRequest> {
    let found: TestRequest[] = [];
    await vi.waitFor(async () => {
      await fixture.whenStable();
      found = http.match((req) => req.method === 'POST' && req.url === SEARCH);
      expect(found.length).toBe(1);
    });
    return found[0];
  }

  async function settle(): Promise<void> {
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().textContent).not.toContain(es.patients.list.loading);
    });
  }

  async function show(content: PatientSummary[] = [ANA]): Promise<TestRequest> {
    fixture = TestBed.createComponent(PatientsList);
    fixture.detectChanges();
    const request = await expectSearch();
    request.flush(page(content));
    await settle();
    return request;
  }

  function input(name: string): HTMLInputElement {
    return root().querySelector(`[formcontrolname="${name}"]`) as HTMLInputElement;
  }

  function type(name: string, value: string): void {
    const field = input(name);
    field.value = value;
    field.dispatchEvent(new Event('input'));
  }

  function submit(): void {
    (root().querySelector('button[type="submit"]') as HTMLButtonElement).click();
  }

  /** Chooses a status in the compact filter, as a person does: opening it and picking one. */
  async function chooseStatus(label: string): Promise<void> {
    (root().querySelector('mat-select') as HTMLElement).click();
    await fixture.whenStable();
    const options = TestBed.inject(OverlayContainer)
      .getContainerElement()
      .querySelectorAll('mat-option');
    ([...options].find((option) => option.textContent?.trim() === label) as HTMLElement).click();
    await fixture.whenStable();
  }

  /** Searches for a text and answers with no patients. */
  async function searchFor(text: string): Promise<TestRequest> {
    type('query', text);
    submit();
    const request = await expectSearch();
    request.flush(page([]));
    await settle();
    return request;
  }

  it('is a list page: one h1 with the number found, one search field and the table', async () => {
    await show([ANA, LUIS]);

    expect(root().querySelectorAll('h1')).toHaveLength(1);
    expect(root().querySelector('app-page-header')?.textContent).toContain(
      es.layout.page.results.replace('{{ count }}', '2'),
    );
    const toolbar = root().querySelector('[role="search"]');
    expect(toolbar?.getAttribute('aria-label')).toBe(es.patients.search.label);
    expect(toolbar?.querySelectorAll('input')).toHaveLength(1);
    expect(toolbar?.textContent).toContain(es.patients.search.hint);
  });

  it('lists the active patients first, each one linked to its record by id only', async () => {
    const request = await show([ANA, LUIS]);

    expect(request.request.body).toEqual({});
    expect(request.request.params.get('page')).toBe('0');
    expect(request.request.params.get('size')).toBe('20');
    const link = root().querySelector(`[data-patient="${ANA.id}"] a`) as HTMLAnchorElement;
    expect(link.textContent?.trim()).toBe('Prueba Ejemplo, Ana');
    expect(link.getAttribute('href')).toBe(`/pacientes/${ANA.id}`);
    expect(root().querySelector(`[data-patient="${ANA.id}"]`)?.textContent).toContain('04/03/1980');
    expect(root().querySelector(`[data-patient="${LUIS.id}"]`)?.textContent).toContain(
      es.patients.status.DEACTIVATED,
    );
    expect(root().querySelector('caption')?.textContent).toContain('2');
  });

  it('sends the search terms only in the body, and keeps them out of the URL and of storage', async () => {
    const setItem = vi.spyOn(Storage.prototype, 'setItem');
    const router = TestBed.inject(Router);
    await show();
    const urlBefore = router.url;

    type('query', ' Ana Prueba ');
    submit();
    const request = await expectSearch();

    expect(request.request.body).toEqual({ name: 'Ana Prueba' });
    expect(request.request.urlWithParams).not.toMatch(/Ana/);
    request.flush(page([ANA]));
    await settle();
    expect(router.url).toBe(urlBefore);
    expect(setItem).not.toHaveBeenCalled();
  });

  it('sends what is typed as the criterion it is: document, telephone, record number or name', async () => {
    await show();

    expect((await searchFor('1234-5678 z')).request.body).toEqual({ nationalId: '12345678Z' });
    expect((await searchFor('+34 600 000 001')).request.body).toEqual({ phone: '+34600000001' });
    expect((await searchFor('12')).request.body).toEqual({ recordNumber: 12 });
    expect((await searchFor('García 12')).request.body).toEqual({ name: 'García 12' });
  });

  it('does not offer the status filter to roles that cannot see deactivated patients', async () => {
    roles.set(['RECEPCION', 'ODONTOLOGO']);
    const request = await show();

    expect(root().querySelector('mat-select')).toBeNull();
    expect(request.request.body).toEqual({});
  });

  it('lets the clinic administrator search deactivated patients', async () => {
    roles.set(['ADMIN_CLINICA']);
    const first = await show();
    expect(first.request.body).toEqual({ status: 'ACTIVE' });
    expect(root().querySelector('mat-select-trigger')?.textContent?.trim()).toBe(
      es.patients.search.statuses.ACTIVE,
    );

    type('query', 'Luis');
    // The status is a compact filter: choosing one searches at once, with the text typed.
    await chooseStatus(es.patients.search.statuses.DEACTIVATED);

    const request = await expectSearch();
    expect(request.request.body).toEqual({ name: 'Luis', status: 'DEACTIVATED' });
    request.flush(page([LUIS]));
    await settle();
  });

  it('tells only an administrator of deactivated patients with appointments (M04-T10)', async () => {
    roles.set(['ODONTOLOGO', 'RECEPCION']);
    await show();
    http.expectNone(LEFT_COUNT);
    fixture.destroy();

    roles.set(['ADMIN_CLINICA']);
    await show();
    http.expectOne(LEFT_COUNT).flush({ total: 2 });

    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().textContent).toContain('Hay 2 pacientes dados de baja');
    });
  });

  it('offers to create a patient only to the roles that may', async () => {
    roles.set(['FACTURACION']);
    await show();
    expect(root().querySelector('a[href="/pacientes/nuevo"]')).toBeNull();

    fixture.destroy();
    roles.set(['RECEPCION']);
    await show();
    expect(root().querySelector('a[href="/pacientes/nuevo"]')?.textContent).toContain(
      es.patients.list.create,
    );
  });

  it('refuses a text longer than the backend searches, and moves the focus to the field', async () => {
    await show();

    type('query', 'a'.repeat(101));
    submit();
    await fixture.whenStable();

    expect(http.match((req) => req.url === SEARCH)).toEqual([]);
    expect(root().querySelector('mat-error')?.textContent?.trim()).not.toBe('');
    expect(document.activeElement).toBe(input('query'));
  });

  it('makes the whole row a real link to the record, the only stop of the row', async () => {
    await show([ANA]);
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
    const row = root().querySelector(`[data-patient="${ANA.id}"]`) as HTMLElement;
    const link = row.querySelector('a') as HTMLAnchorElement;

    expect(row.querySelectorAll('a, button, input, [tabindex]')).toHaveLength(1);
    expect(link.classList).toContain('patients__row-link');

    // Ctrl+click is left to the browser, which opens the record in a new tab.
    link.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, ctrlKey: true }));
    expect(navigate).not.toHaveBeenCalled();

    link.click();
    expect(navigate).toHaveBeenCalledTimes(1);
    expect(String(navigate.mock.calls[0][0])).toBe(`/pacientes/${ANA.id}`);
  });

  it('says when nothing matches', async () => {
    await show([]);

    expect(root().querySelector('[role="status"]')?.textContent).toContain(es.patients.list.empty);
  });

  it('explains a refused search instead of breaking, and searches again on retry', async () => {
    fixture = TestBed.createComponent(PatientsList);
    fixture.detectChanges();
    (await expectSearch()).flush(
      { title: 'Acceso denegado', detail: 'No tienes permiso para realizar esta operación.' },
      { status: 403, statusText: 'Forbidden' },
    );
    await settle();

    expect(root().querySelector('[role="alert"]')?.textContent).toContain(
      'No tienes permiso para realizar esta operación.',
    );
    const retry = [...root().querySelectorAll('button')].find(
      (button) => button.textContent?.trim() === es.patients.list.retry,
    );
    retry?.click();
    (await expectSearch()).flush(page([ANA]));
    await settle();
    expect(root().querySelector(`[data-patient="${ANA.id}"]`)).not.toBeNull();
  });

  it('retries the page that failed, not the first one', async () => {
    TestBed.inject(PatientSearchState).save({ ...ANA_SEARCH }, 2);
    fixture = TestBed.createComponent(PatientsList);
    fixture.detectChanges();
    (await expectSearch()).flush(
      { title: 'Error' },
      { status: 503, statusText: 'Service Unavailable' },
    );
    await settle();

    [...root().querySelectorAll('button')]
      .find((button) => button.textContent?.trim() === es.patients.list.retry)
      ?.click();
    const retried = await expectSearch();

    expect(retried.request.params.get('page')).toBe('2');
    retried.flush(page([ANA], 2, 41));
    await settle();
  });

  it('goes back to the last page when the remembered one is past the end', async () => {
    TestBed.inject(PatientSearchState).save({ ...ANA_SEARCH }, 3);
    fixture = TestBed.createComponent(PatientsList);
    fixture.detectChanges();
    const first = await expectSearch();
    expect(first.request.params.get('page')).toBe('3');
    first.flush({ content: [], page: { number: 3, size: 20, totalElements: 21, totalPages: 2 } });
    const last = await expectSearch();

    expect(last.request.params.get('page')).toBe('1');
    last.flush(page([ANA], 1, 21));
    await settle();
    expect(root().querySelector(`[data-patient="${ANA.id}"]`)).not.toBeNull();
    expect(root().textContent).not.toContain(es.patients.list.empty);
  });

  it('puts the server message on the field the backend refused', async () => {
    await show();
    type('query', '12345678Z');
    submit();
    (await expectSearch()).flush(
      {
        title: 'Datos no válidos',
        errors: [{ field: 'nationalId', message: 'No es un DNI ni un NIE válido.' }],
      },
      { status: 400, statusText: 'Bad Request' },
    );
    await settle();

    expect(root().querySelector('mat-error')?.textContent).toContain(
      'No es un DNI ni un NIE válido.',
    );
  });

  it('remembers the last search in memory for the same clinic only', async () => {
    await show();
    type('query', 'Ana');
    submit();
    (await expectSearch()).flush(page([ANA], 0, 1));
    await settle();
    fixture.destroy();

    await show();
    expect(input('query').value).toBe('Ana');

    fixture.destroy();
    clinicId.set('clinic-2');
    const request = await show();
    expect(input('query').value).toBe('');
    expect(request.request.body).toEqual({});
    TestBed.inject(PatientSearchState).clear();
  });

  it('pages the search that is shown, not what is being typed', async () => {
    fixture = TestBed.createComponent(PatientsList);
    fixture.detectChanges();
    (await expectSearch()).flush(page([ANA], 0, 45));
    await settle();

    type('query', 'sin enviar');
    const next = root().querySelector('.mat-mdc-paginator-navigation-next') as HTMLButtonElement;
    next.click();

    const request = await expectSearch();
    expect(request.request.params.get('page')).toBe('1');
    expect(request.request.body).toEqual({});
    request.flush(page([LUIS], 1, 45));
    await settle();
  });

  it('comes back from a record with the same text, status and page, none of them in the URL', async () => {
    roles.set(['ADMIN_CLINICA']);
    const router = TestBed.inject(Router);
    fixture = TestBed.createComponent(PatientsList);
    fixture.detectChanges();
    (await expectSearch()).flush(page([ANA], 0, 45));
    await settle();
    type('query', 'Prueba');
    await chooseStatus(es.patients.search.statuses.ALL);
    (await expectSearch()).flush(page([ANA], 0, 45));
    await settle();
    (root().querySelector('.mat-mdc-paginator-navigation-next') as HTMLButtonElement).click();
    (await expectSearch()).flush(page([LUIS], 1, 45));
    await settle();
    fixture.destroy();

    fixture = TestBed.createComponent(PatientsList);
    fixture.detectChanges();
    const back = await expectSearch();

    expect(back.request.body).toEqual({ name: 'Prueba', status: 'ALL' });
    expect(back.request.params.get('page')).toBe('1');
    back.flush(page([LUIS], 1, 45));
    await settle();
    expect(input('query').value).toBe('Prueba');
    expect(root().querySelector('mat-select')?.textContent).toContain(
      es.patients.search.statuses.ALL,
    );
    expect(router.url).not.toMatch(/Prueba|ALL|page/);
    TestBed.inject(PatientSearchState).clear();
  });

  it('shows the last search asked for, even when an earlier one answers after it', async () => {
    roles.set(['ADMIN_CLINICA']);
    await show();
    type('query', 'Ana');
    submit();
    const earlier = await expectSearch();
    await chooseStatus(es.patients.search.statuses.DEACTIVATED);
    const later = http.match((req) => req.url === SEARCH && req !== earlier.request)[0];
    expect(later.request.body).toEqual({ name: 'Ana', status: 'DEACTIVATED' });
    expect(root().querySelector('mat-select-trigger')?.textContent?.trim()).toBe(
      es.patients.search.statuses.DEACTIVATED,
    );

    later.flush(page([LUIS]));
    earlier.flush(page([ANA]));
    await settle();

    expect(root().querySelector(`[data-patient="${LUIS.id}"]`)).not.toBeNull();
    expect(root().querySelector(`[data-patient="${ANA.id}"]`)).toBeNull();
  });
});
