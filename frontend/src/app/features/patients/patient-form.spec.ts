import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { WritableSignal, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { PatientDetails } from '../../api/models/patient-details';
import { ActiveClinic, ClinicRole } from '../../core/clinic/active-clinic';
import { provideDates } from '../../shared/forms/dates';
import { DEACTIVATED_PATIENT_EXISTS, VERSION_CONFLICT } from '../../shared/forms/save-failure';
import { PatientForm } from './patient-form';

const API = 'https://api.dentasoft.test';
const PATIENTS = `${API}/api/v1/clinic/patients`;
const DUPLICATES = `${PATIENTS}/duplicates`;

// Invented data only.
const ANA: PatientDetails = {
  id: '0190a1b2-0000-7000-8000-000000000001',
  recordNumber: 12,
  givenName: 'Ana',
  familyName: 'Prueba Ejemplo',
  birthDate: '1980-03-04',
  sex: 'FEMALE',
  nationalId: '12345678Z',
  phone: '+34 600 000 001',
  countryCode: 'ES',
  version: 3,
};

describe('PatientForm', () => {
  let fixture: ComponentFixture<PatientForm>;
  let http: HttpTestingController;
  let roles: WritableSignal<readonly ClinicRole[]>;
  let saved: PatientDetails[];

  beforeEach(() => {
    roles = signal<readonly ClinicRole[]>(['RECEPCION']);
    TestBed.configureTestingModule({
      imports: [PatientForm, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        { provide: ActiveClinic, useValue: { roles, id: signal('clinic-1') } },
        provideDates(),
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

  async function render(patient: PatientDetails | null = null): Promise<void> {
    fixture = TestBed.createComponent(PatientForm);
    fixture.componentRef.setInput('patient', patient);
    saved = [];
    fixture.componentInstance.saved.subscribe((value) => saved.push(value));
    fixture.detectChanges();
    await fixture.whenStable();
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

  function submitText(): string {
    return (root().querySelector('button[type="submit"]') as HTMLButtonElement).textContent!.trim();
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

  async function settle(): Promise<void> {
    await fixture.whenStable();
    fixture.detectChanges();
    await fixture.whenStable();
  }

  /** Waits for an element the screen shows once a request has answered. */
  async function find(selector: string): Promise<HTMLElement> {
    let found: HTMLElement | null = null;
    await vi.waitFor(async () => {
      await settle();
      found = root().querySelector<HTMLElement>(selector);
      expect(found).not.toBeNull();
    });
    return found!;
  }

  function fillNewPatient(): void {
    type('givenName', ' Lucía ');
    type('familyName', 'Inventada Prueba');
    type('birthDate', '06/05/1990');
    type('nationalId', '87654321X');
    type('phone', '600 000 002');
    type('countryCode', 'es');
  }

  it('labels every field and keeps the browser from autofilling the user’s own data', async () => {
    await render();

    const fields = [...root().querySelectorAll<HTMLInputElement>('input[formcontrolname]')];
    expect(fields.length).toBeGreaterThan(8);
    for (const field of fields) {
      expect(field.labels?.length, field.getAttribute('formcontrolname') ?? '').toBeGreaterThan(0);
      expect(field.getAttribute('autocomplete')).toBe('off');
    }
    expect(root().querySelector('mat-radio-group')?.getAttribute('aria-labelledby')).toBe(
      'patient-sex-label',
    );
  });

  it('shows the language chosen in its field, the clinic’s one when none is', async () => {
    await render();
    // MatSelect picks the option of the value a microtask after its options exist.
    await vi.waitFor(() => {
      fixture.detectChanges();
      expect(root().querySelector('mat-select-trigger')).not.toBeNull();
    });

    expect(root().querySelector('mat-select-trigger')?.textContent?.trim()).toBe(
      es.patients.form.clinicLanguage,
    );
    fixture.componentInstance['form'].controls.preferredLanguage.setValue('en');
    fixture.detectChanges();
    expect(root().querySelector('mat-select-trigger')?.textContent?.trim()).toBe(
      es.patients.languages.en,
    );
  });

  it('asks for the names before sending anything, and moves the focus to the first one', async () => {
    await render();

    submit();
    await settle();

    expect(http.match(() => true)).toEqual([]);
    expect(root().querySelectorAll('mat-error').length).toBeGreaterThanOrEqual(2);
    expect(root().textContent).toContain(es.forms.errors.required);
    expect(document.activeElement).toBe(input('givenName'));
  });

  it('checks for duplicates and then creates the patient with the values typed, trimmed', async () => {
    await render();
    fillNewPatient();
    submit();

    const check = await expectRequest('POST', DUPLICATES);
    expect(check.request.body).toEqual({
      givenName: 'Lucía',
      familyName: 'Inventada Prueba',
      birthDate: '1990-05-06',
      nationalId: '87654321X',
    });
    check.flush([]);

    const create = await expectRequest('POST', PATIENTS);
    expect(create.request.body).toEqual({
      givenName: 'Lucía',
      familyName: 'Inventada Prueba',
      birthDate: '1990-05-06',
      sex: 'UNKNOWN',
      nationalId: '87654321X',
      phone: '600 000 002',
      countryCode: 'ES',
    });
    create.flush({ ...ANA, id: 'new-id', givenName: 'Lucía' });
    await settle();
    expect(saved.map((patient) => patient.id)).toEqual(['new-id']);
  });

  describe('birth date', () => {
    // #234: a native date field follows the browser's language, and in English 03/04/1980 is
    // 4 March. The field reads dd/mm/yyyy whatever that language is.
    it('sends 03/04/1980 as 3 April with the browser in English', async () => {
      vi.spyOn(navigator, 'language', 'get').mockReturnValue('en-US');
      vi.spyOn(navigator, 'languages', 'get').mockReturnValue(['en-US', 'en']);
      await render();
      type('givenName', 'Lucía');
      type('familyName', 'Inventada Prueba');
      type('birthDate', '03/04/1980');
      submit();

      const check = await expectRequest('POST', DUPLICATES);
      expect(check.request.body).toEqual(expect.objectContaining({ birthDate: '1980-04-03' }));
      check.flush([]);
      const create = await expectRequest('POST', PATIENTS);
      expect(create.request.body).toEqual(expect.objectContaining({ birthDate: '1980-04-03' }));
      create.flush({ ...ANA, id: 'new-id', birthDate: '1980-04-03' });
      await settle();
    });

    it.each(['31/02/1980', '03/04', '1980-04-03'])(
      'refuses %s with the field’s error and sends nothing',
      async (text) => {
        await render();
        type('givenName', 'Lucía');
        type('familyName', 'Inventada Prueba');
        type('birthDate', text);
        submit();
        await settle();

        expect(http.match(() => true)).toEqual([]);
        expect(input('birthDate').value).toBe(text);
        expect(input('birthDate').getAttribute('aria-invalid')).toBe('true');
        expect(root().textContent).toContain(es.forms.errors.date);
        expect(document.activeElement).toBe(input('birthDate'));
      },
    );

    it('refuses a day after today and before 1900', async () => {
      await render();
      type('birthDate', '31/12/1899');
      input('birthDate').dispatchEvent(new Event('blur'));
      fixture.detectChanges();
      expect(root().textContent).toContain(
        es.forms.errors.minDate.replace('{{date}}', '01/01/1900'),
      );

      type('birthDate', '01/01/9999');
      fixture.detectChanges();
      expect(root().textContent).toContain(es.forms.errors.maxDate.split('{{date}}')[0]);
    });

    it('says how to write the date', async () => {
      await render();

      expect(input('birthDate').closest('mat-form-field')?.textContent).toContain(
        es.forms.dateHint,
      );
    });
  });

  it('warns about possible duplicates without blocking the creation', async () => {
    await render();
    fillNewPatient();
    submit();
    (await expectRequest('POST', DUPLICATES)).flush([
      {
        id: ANA.id,
        recordNumber: 12,
        givenName: 'Lucía',
        familyName: 'Inventada Prueba',
        reasons: ['NATIONAL_ID', 'NAME_AND_BIRTH_DATE'],
      },
    ]);
    const warning = await find('.patient-form__duplicates');
    // A warning that blocks nothing: a notice (role="status") in a region that was already there.
    expect(warning.closest('[role]')?.getAttribute('role')).toBe('status');
    expect(warning.querySelector('a')?.getAttribute('href')).toBe(`/pacientes/${ANA.id}`);
    expect(warning.textContent).toContain(es.patients.duplicates.reasons.NATIONAL_ID);
    expect(warning.textContent).toContain(es.patients.duplicates.reasons.NAME_AND_BIRTH_DATE);
    expect(submitText()).toBe(es.patients.form.createAnyway);
    expect(saved).toEqual([]);

    submit();
    const create = await expectRequest('POST', PATIENTS);
    create.flush({ ...ANA, id: 'new-id' });
    await settle();
    expect(saved.length).toBe(1);
  });

  it('asks for duplicates again after the identity changes', async () => {
    await render();
    fillNewPatient();
    submit();
    (await expectRequest('POST', DUPLICATES)).flush([
      {
        id: ANA.id,
        recordNumber: 12,
        givenName: 'Lucía',
        familyName: 'X',
        reasons: ['NATIONAL_ID'],
      },
    ]);
    await settle();

    type('nationalId', '11111111H');
    await settle();
    expect(root().querySelector('.patient-form__duplicates')).toBeNull();
    submit();
    (await expectRequest('POST', DUPLICATES)).flush([]);
    (await expectRequest('POST', PATIENTS)).flush({ ...ANA, id: 'new-id' });
    await settle();
  });

  it.each([
    [['ADMIN_CLINICA'] as ClinicRole[], es.patients.deactivatedExists.admin],
    [['RECEPCION'] as ClinicRole[], es.patients.deactivatedExists.others],
  ])('explains to %s that a deactivated patient has that document', async (held, expected) => {
    roles.set(held);
    await render();
    fillNewPatient();
    submit();
    (await expectRequest('POST', DUPLICATES)).flush([]);
    (await expectRequest('POST', PATIENTS)).flush(
      { type: DEACTIVATED_PATIENT_EXISTS, title: 'Existe una ficha dada de baja', status: 409 },
      { status: 409, statusText: 'Conflict' },
    );
    const blocked = await find('.patient-form__blocked');
    expect(blocked.querySelector('[role]')?.getAttribute('role')).toBe('alert');
    expect(blocked.textContent).toContain(es.patients.deactivatedExists.title);
    expect(blocked.textContent).toContain(expected);
    expect(input('givenName').value).toBe(' Lucía ');
  });

  it('edits a patient with the version it read', async () => {
    await render(ANA);
    expect(input('givenName').value).toBe('Ana');
    expect(input('nationalId').value).toBe('12345678Z');
    expect(input('birthDate').value).toBe('04/03/1980');
    expect(submitText()).toBe(es.patients.form.save);

    type('phone', '600 000 009');
    submit();

    const update = await expectRequest('PUT', `${PATIENTS}/${ANA.id}`);
    expect(http.match((req) => req.url === DUPLICATES)).toEqual([]);
    expect(update.request.body).toEqual(
      expect.objectContaining({
        phone: '600 000 009',
        version: 3,
        givenName: 'Ana',
        birthDate: '1980-03-04',
      }),
    );
    update.flush({ ...ANA, phone: '600 000 009', version: 4 });
    await settle();
    expect(saved.map((patient) => patient.version)).toEqual([4]);
  });

  it('keeps what was typed after a version conflict, and reloads only if the user agrees', async () => {
    await render(ANA);
    type('phone', '600 000 009');
    submit();
    (await expectRequest('PUT', `${PATIENTS}/${ANA.id}`)).flush(
      { type: VERSION_CONFLICT, title: 'Datos modificados por otra persona', status: 409 },
      { status: 409, statusText: 'Conflict' },
    );
    const notice = await find('app-version-conflict-notice');
    expect(notice.querySelector('[role="alert"]')?.textContent).toContain(
      es.patients.conflict.title,
    );
    expect(notice.querySelector('[role="status"]')).toBeNull();
    expect(input('phone').value).toBe('600 000 009');

    const reload = () =>
      [...notice.querySelectorAll('button')]
        .find((button) => button.textContent?.trim() === es.patients.conflict.reload)!
        .click();
    reload();
    await dialogButton('.confirm-dialog__cancel');
    expect(http.match(() => true)).toEqual([]);
    expect(input('phone').value).toBe('600 000 009');

    reload();
    await dialogButton('.confirm-dialog__confirm');
    (await expectRequest('GET', `${PATIENTS}/${ANA.id}`)).flush({
      ...ANA,
      phone: '600 000 077',
      version: 4,
    });
    await vi.waitFor(async () => {
      await settle();
      expect(input('phone').value).toBe('600 000 077');
      expect(root().querySelector('app-version-conflict-notice')).toBeNull();
    });
    expect(saved.map((patient) => patient.version)).toEqual([4]);
  });

  it('puts the backend’s message on the refused field and moves the focus there', async () => {
    await render();
    fillNewPatient();
    submit();
    (await expectRequest('POST', DUPLICATES)).flush([]);
    (await expectRequest('POST', PATIENTS)).flush(
      {
        title: 'Datos no válidos',
        errors: [{ field: 'phone', message: 'No es un teléfono válido.' }],
      },
      { status: 400, statusText: 'Bad Request' },
    );
    const error = await find('mat-error');
    expect(error.textContent).toContain('No es un teléfono válido.');
    expect(document.activeElement).toBe(input('phone'));
  });

  describe('layout', () => {
    const SPANS = {
      givenName: 'm',
      familyName: 'm',
      birthDate: 's',
      nationalId: 'm',
      phone: 'm',
      email: 'm',
      preferredLanguage: 'm',
      addressLine: 'full',
      postalCode: 's',
      city: 'm',
      province: 'm',
      countryCode: 's',
    };

    function field(name: string): Element | null {
      return root().querySelector(`[formcontrolname="${name}"]`);
    }

    function spanOf(element: Element | null): string | null | undefined {
      return element?.closest('[data-span]')?.getAttribute('data-span');
    }

    it('gives each field the span of its content in the 12-column grid', async () => {
      await render();

      const spans = Object.fromEntries(
        Object.keys(SPANS).map((name) => [name, spanOf(field(name))]),
      );
      expect(spans).toEqual(SPANS);
      expect(spanOf(root().querySelector('mat-radio-group'))).toBe('full');
      for (const name of Object.keys(SPANS)) {
        expect(field(name)?.closest('app-form-grid'), name).not.toBeNull();
      }
    });

    it('groups the fields in titled sections of the page, with no heading of its own', async () => {
      await render();

      const sections = [...root().querySelectorAll('app-form-section')];
      expect(sections.map((section) => section.querySelector('h2')?.textContent?.trim())).toEqual([
        es.patients.form.identity,
        es.patients.form.contact,
        es.patients.form.address,
      ]);
      expect(sections[0].contains(input('givenName'))).toBe(true);
      expect(sections[1].contains(input('phone'))).toBe(true);
      expect(sections[2].contains(input('postalCode'))).toBe(true);
      expect(root().querySelector('h1')).toBeNull();
      expect(root().querySelector('fieldset')).toBeNull();
    });

    it('is a named form that ends with the action bar: Cancel, then Save', async () => {
      await render();

      const form = root().querySelector('form') as HTMLFormElement;
      expect(form.getAttribute('aria-label')).toBe(es.patients.form.createLabel);
      const bar = form.lastElementChild as HTMLElement;
      expect(bar.tagName.toLowerCase()).toBe('app-action-bar');
      expect(bar.querySelector('[role="region"]')?.getAttribute('aria-label')).toBe(
        es.layout.page.actionBar,
      );
      const buttons = [...bar.querySelectorAll('button')];
      expect(buttons.map((button) => button.textContent?.trim())).toEqual([
        es.dialogs.cancel,
        es.patients.form.create,
      ]);
      expect(buttons.map((button) => button.type)).toEqual(['button', 'submit']);
    });

    it('cancels from the action bar without sending anything', async () => {
      await render();
      let cancelled = 0;
      fixture.componentInstance.cancelled.subscribe(() => cancelled++);

      (root().querySelector('app-action-bar button') as HTMLButtonElement).click();

      expect(cancelled).toBe(1);
      expect(http.match(() => true)).toEqual([]);
    });

    it('has the live region of the duplicates warning in the page before anything happens', async () => {
      await render();

      expect(root().querySelectorAll('app-alert [role="status"]').length).toBeGreaterThan(0);
      expect(root().querySelector('.patient-form__duplicates')).toBeNull();
      expect(root().querySelector('[role="alert"]')).toBeNull();
    });
  });

  async function dialogButton(selector: string): Promise<void> {
    let found: HTMLButtonElement | undefined;
    // Rendered and translated: before that, the button has no result bound yet.
    await vi.waitFor(() => {
      found = [...document.querySelectorAll<HTMLButtonElement>(selector)].at(-1);
      expect(found?.textContent?.trim()).toBeTruthy();
    });
    found!.click();
    await settle();
    await vi.waitFor(() => expect(document.querySelector(selector)).toBeNull());
    await settle();
  }
});
