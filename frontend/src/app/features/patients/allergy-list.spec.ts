import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { PatientClinicalDetails } from '../../api/models/patient-clinical-details';
import { VERSION_CONFLICT } from '../../shared/forms/save-failure';
import { AllergyList } from './allergy-list';

const API = 'https://api.dentasoft.test';
const PATIENT = 'p-1';
const BASE = `${API}/api/v1/clinic/patients/${PATIENT}`;

// Invented data only.
const WITH_PENICILLIN: PatientClinicalDetails = {
  allergyStatus: 'ALLERGIES',
  allergies: [{ id: 'a1', substance: 'Penicilina', severity: 'SEVERE', version: 2 }],
};

describe('AllergyList', () => {
  let fixture: ComponentFixture<AllergyList>;
  let http: HttpTestingController;
  let changes: number;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [AllergyList, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    TestBed.inject(MatDialog).closeAll();
    http.verify();
  });

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  async function render(clinical: PatientClinicalDetails): Promise<void> {
    fixture = TestBed.createComponent(AllergyList);
    fixture.componentRef.setInput('patientId', PATIENT);
    fixture.componentRef.setInput('clinical', clinical);
    changes = 0;
    fixture.componentInstance.changed.subscribe(() => changes++);
    fixture.detectChanges();
    await fixture.whenStable();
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

  function button(text: string, within: ParentNode = root()): HTMLButtonElement {
    return [...within.querySelectorAll<HTMLButtonElement>('button')].find(
      (found) => found.textContent?.trim() === text,
    )!;
  }

  async function dialogButton(selector: string): Promise<HTMLButtonElement> {
    let found: HTMLButtonElement | undefined;
    await vi.waitFor(() => {
      found = [...document.querySelectorAll<HTMLButtonElement>(selector)].at(-1);
      expect(found?.textContent?.trim()).toBeTruthy();
    });
    return found!;
  }

  function type(form: string, name: string, value: string): void {
    const field = root().querySelector(`.${form} [formcontrolname="${name}"]`) as HTMLInputElement;
    field.value = value;
    field.dispatchEvent(new Event('input'));
  }

  it('lists the allergies with their severity, and names each row’s actions', async () => {
    await render(WITH_PENICILLIN);

    const row = root().querySelector('[data-allergy="a1"]') as HTMLElement;
    expect(row.querySelector('th')?.textContent).toContain('Penicilina');
    expect(row.textContent).toContain(es.patients.severity.SEVERE);
    const labels = [...row.querySelectorAll('button')].map((found) =>
      found.getAttribute('aria-label'),
    );
    expect(labels).toEqual(['Cambiar la alergia a Penicilina', 'Retirar la alergia a Penicilina']);
    expect(button(es.patients.clinical.allergies.none.action)).toBeUndefined();
  });

  it('adds an allergy, trimmed, and asks the record to reload', async () => {
    await render({ allergyStatus: 'UNKNOWN', allergies: [] });

    type('allergy-add', 'substance', ' Látex ');
    button(es.patients.clinical.allergies.add).click();
    const request = await expectRequest('POST', `${BASE}/allergies`);
    expect(request.request.body).toEqual({ substance: 'Látex', severity: 'UNKNOWN' });
    request.flush({ id: 'a2', substance: 'Látex', severity: 'UNKNOWN', version: 0 });

    await shows(es.patients.clinical.allergies.added);
    expect(changes).toBe(1);
    expect(
      (root().querySelector('.allergy-add [formcontrolname="substance"]') as HTMLInputElement)
        .value,
    ).toBe('');
  });

  it('asks for the substance before adding, with the focus on it', async () => {
    await render({ allergyStatus: 'UNKNOWN', allergies: [] });

    button(es.patients.clinical.allergies.add).click();
    await settle();

    expect(http.match(() => true)).toEqual([]);
    expect(root().querySelector('.allergy-add mat-error')?.textContent).toContain(
      es.forms.errors.required,
    );
    expect(document.activeElement).toBe(
      root().querySelector('.allergy-add [formcontrolname="substance"]'),
    );
  });

  it('withdraws an allergy with the reason chosen and the version read', async () => {
    await render(WITH_PENICILLIN);

    button(es.patients.clinical.allergies.withdraw).click();
    await dialogButton('.reason-dialog__confirm');
    expect(document.querySelector('mat-dialog-content')?.textContent).toContain('Penicilina');
    [...document.querySelectorAll<HTMLInputElement>('input[type="radio"]')]
      .find((radio) => radio.value === 'REFUTED')!
      .click();
    (await dialogButton('.reason-dialog__confirm')).click();

    const request = await expectRequest('POST', `${BASE}/allergies/a1/withdrawal`);
    expect(request.request.body).toEqual({ reason: 'REFUTED', version: 2 });
    request.flush(null, { status: 204, statusText: 'No Content' });
    await shows(es.patients.clinical.allergies.withdrawn);
    expect(changes).toBe(1);
  });

  it('does nothing when the withdrawal is cancelled', async () => {
    await render(WITH_PENICILLIN);

    button(es.patients.clinical.allergies.withdraw).click();
    (await dialogButton('.reason-dialog__cancel')).click();
    await settle();

    expect(http.match(() => true)).toEqual([]);
    expect(changes).toBe(0);
  });

  it('confirms «sin alergias conocidas» only after the user agrees', async () => {
    await render({ allergyStatus: 'UNKNOWN', allergies: [] });

    button(es.patients.clinical.allergies.none.action).click();
    (await dialogButton('.confirm-dialog__cancel')).click();
    await settle();
    expect(http.match(() => true)).toEqual([]);

    button(es.patients.clinical.allergies.none.action).click();
    (await dialogButton('.confirm-dialog__confirm')).click();
    (await expectRequest('POST', `${BASE}/medical-history/no-known-allergies`)).flush({
      version: 1,
    });
    await shows(es.patients.clinical.allergies.none.done);
    expect(changes).toBe(1);
  });

  it('changes the severity with the version, and explains a version conflict', async () => {
    await render(WITH_PENICILLIN);

    button(es.patients.clinical.allergies.edit).click();
    await settle();
    expect(root().querySelector('.allergy-edit h3')?.textContent).toContain('Penicilina');
    expect(root().querySelector('.allergy-edit')?.textContent).toContain(
      es.patients.clinical.allergies.substanceFixed,
    );
    type('allergy-edit', 'notes', 'Reacción cutánea');
    button(es.patients.clinical.allergies.saveEdit).click();

    const request = await expectRequest('PUT', `${BASE}/allergies/a1`);
    expect(request.request.body).toEqual({
      severity: 'SEVERE',
      notes: 'Reacción cutánea',
      version: 2,
    });
    request.flush(
      { type: VERSION_CONFLICT, title: 'Datos modificados por otra persona', status: 409 },
      { status: 409, statusText: 'Conflict' },
    );
    await shows(es.patients.conflict.title);
    expect(
      (root().querySelector('.allergy-edit [formcontrolname="notes"]') as HTMLTextAreaElement)
        .value,
    ).toBe('Reacción cutánea');
    expect(changes).toBe(0);
  });

  it('shows when the patient was confirmed to have no known allergies', async () => {
    await render({
      allergyStatus: 'NO_KNOWN_ALLERGIES',
      allergies: [],
      medicalHistory: { noKnownAllergiesConfirmedAt: '2026-11-20T09:00:00Z' },
    });

    expect(root().textContent).toContain('Sin alergias conocidas (confirmado el 20/11/2026).');
    expect(root().querySelector('table')).toBeNull();
  });

  it('hides the header of the actions column with the shared visually-hidden class', async () => {
    await render(WITH_PENICILLIN);

    const headers = [...root().querySelectorAll('thead th')];
    const hidden = headers.at(-1)!.querySelector('span')!;
    expect(hidden.classList.contains('cdk-visually-hidden')).toBe(true);
    expect(hidden.textContent?.trim()).toBe(es.patients.clinical.allergies.actions);
    // The visible headers are plain text: only the column of buttons is hidden.
    expect(
      headers.slice(0, -1).some((header) => header.querySelector('.cdk-visually-hidden')),
    ).toBe(false);
    expect(root().querySelector('.allergy-list__actions-head')).toBeNull();
  });
});
