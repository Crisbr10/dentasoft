import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';

import { expectCorrected, expectRefused } from '../../../testing/form-actions';
import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { LegalHoldDetails } from '../../api/models/legal-hold-details';
import { LegalHoldsTab } from './legal-holds-tab';

const API = 'https://api.dentasoft.test';
const PATIENT = '0190a1b2-0000-7000-8000-000000000001';
const HOLDS = `${API}/api/v1/clinic/patients/${PATIENT}/legal-holds`;
const releaseUrl = (id: string): string => `${HOLDS}/${id}/release`;

// Invented holds: one active, whose note tries to be HTML, and one already lifted.
const ACTIVE: LegalHoldDetails = {
  id: 'hold-1',
  reason: 'CLAIM',
  note: 'Reclamación nº 123.\n<b>no es HTML</b>',
  createdAt: '2026-03-04T10:15:00Z',
};
const RELEASED: LegalHoldDetails = {
  id: 'hold-2',
  reason: 'AUTHORITY_REQUEST',
  note: 'Requerimiento de la inspección.',
  createdAt: '2025-01-10T08:00:00Z',
  releasedAt: '2025-06-01T08:00:00Z',
};

describe('LegalHoldsTab', () => {
  let fixture: ComponentFixture<LegalHoldsTab>;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [LegalHoldsTab, translocoTesting()],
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

  async function render(holds: readonly LegalHoldDetails[], title = true): Promise<void> {
    fixture = TestBed.createComponent(LegalHoldsTab);
    fixture.componentRef.setInput('patientId', PATIENT);
    fixture.componentRef.setInput('showTitle', title);
    fixture.detectChanges();
    (await expectRequest('GET', HOLDS)).flush(holds);
    await shows(es.patients.legalHolds.place.title);
  }

  async function dialogButton(selector: string): Promise<HTMLButtonElement> {
    let found: HTMLButtonElement | undefined;
    await vi.waitFor(() => {
      found = [...document.querySelectorAll<HTMLButtonElement>(selector)].at(-1);
      expect(found?.textContent?.trim()).toBeTruthy();
    });
    return found!;
  }

  function form(): HTMLElement {
    return root().querySelector('form')!;
  }

  function saveButton(): HTMLButtonElement {
    return root().querySelector('.form-actions__save') as HTMLButtonElement;
  }

  function reasonRadios(): HTMLInputElement[] {
    return [...root().querySelectorAll<HTMLInputElement>('mat-radio-button input[type="radio"]')];
  }

  function note(): HTMLTextAreaElement {
    return root().querySelector('textarea') as HTMLTextAreaElement;
  }

  async function write(text: string): Promise<void> {
    note().value = text;
    note().dispatchEvent(new Event('input'));
    note().dispatchEvent(new Event('blur'));
    await settle();
  }

  async function choose(index: number): Promise<void> {
    reasonRadios()[index].click();
    await settle();
  }

  function releaseButton(id: string): HTMLButtonElement | null {
    return root().querySelector(`[data-hold="${id}"] [data-release]`);
  }

  it('lists the holds with their reason, note, date and status, the note as plain text', async () => {
    await render([ACTIVE, RELEASED]);

    const [active, released] = [...root().querySelectorAll('tbody tr')];
    expect(active.querySelector('th')?.textContent?.trim()).toBe('Reclamación');
    expect(active.textContent).toContain('04/03/2026');
    expect(active.textContent).toContain(es.patients.legalHolds.active);
    // The note is text: its markup is shown, not run, and its line break is kept.
    expect(active.querySelector('td')?.textContent).toBe(ACTIVE.note);
    expect(active.querySelector('b')).toBeNull();
    expect(released.querySelector('th')?.textContent?.trim()).toBe(
      'Requerimiento de una autoridad',
    );
    expect(released.textContent).toContain('Levantada el 01/06/2025');
    expect(releaseButton('hold-1')).not.toBeNull();
    expect(releaseButton('hold-2')).toBeNull();
    expect(root().querySelector('table caption')?.textContent).toContain(
      es.patients.legalHolds.caption,
    );
  });

  it('shows its title, or leaves it to the dialog that holds it', async () => {
    await render([]);
    expect(root().querySelector('h2')?.textContent).toContain(es.patients.legalHolds.title);

    fixture.destroy();
    await render([], false);
    expect(root().querySelector('h2')).toBeNull();
  });

  it('says so when the patient has no holds, and still lets one be placed', async () => {
    await render([]);

    expect(root().textContent).toContain(es.patients.legalHolds.empty);
    expect(root().querySelector('table')).toBeNull();
    expect(root().querySelector('form')).not.toBeNull();
  });

  it('says so when the holds cannot be read, and reads them again on request', async () => {
    fixture = TestBed.createComponent(LegalHoldsTab);
    fixture.componentRef.setInput('patientId', PATIENT);
    fixture.detectChanges();
    (await expectRequest('GET', HOLDS)).flush(null, { status: 500, statusText: 'Error' });
    await shows(es.states.failed);

    const retry = [...root().querySelectorAll<HTMLButtonElement>('button')].find((b) =>
      b.textContent?.includes(es.states.retry),
    )!;
    retry.click();
    (await expectRequest('GET', HOLDS)).flush([ACTIVE]);
    await shows('Reclamación nº 123.');
  });

  it('offers the three reasons in Spanish, as radio buttons', async () => {
    await render([]);

    expect(
      [...root().querySelectorAll('mat-radio-button')].map((radio) => radio.textContent?.trim()),
    ).toEqual(['Reclamación', 'Procedimiento judicial', 'Requerimiento de una autoridad']);
    expect(root().querySelector('mat-radio-group')?.getAttribute('aria-labelledby')).toBe(
      'legal-holds-reason-label',
    );
  });

  it('needs a reason and a note, and refuses a note of only spaces', async () => {
    await render([]);
    await expectRefused(form(), settle);
    expect(root().querySelector('#legal-holds-reason-error')?.textContent).toContain(
      es.forms.errors.required,
    );

    await choose(0);
    await expectRefused(form(), settle);
    await write('   ');
    await expectRefused(form(), settle);
    expect(root().querySelector('mat-error')?.textContent).toContain(es.forms.errors.required);
    await write('Reclamación de un tercero');
    expectCorrected(form());
    await write('x'.repeat(2001));
    await expectRefused(form(), settle);
    expect(root().querySelector('mat-error')?.textContent).toContain('2000');
    await write('x'.repeat(2000));
    expectCorrected(form());

    expect(http.match((req) => req.method === 'POST')).toEqual([]);
  });

  it('places a hold with its reason and note, and shows it at once', async () => {
    await render([]);

    await choose(1);
    await write('  Procedimiento 456/2026  ');
    saveButton().click();

    const request = await expectRequest('POST', HOLDS);
    expect(request.request.body).toEqual({
      reason: 'JUDICIAL_PROCEEDING',
      note: 'Procedimiento 456/2026',
    });
    request.flush(
      {
        id: 'hold-3',
        reason: 'JUDICIAL_PROCEEDING',
        note: 'Procedimiento 456/2026',
        createdAt: '2026-12-18T09:00:00Z',
      },
      { status: 201, statusText: 'Created' },
    );
    await shows(es.patients.legalHolds.place.placed);

    expect(root().querySelector('[data-hold="hold-3"]')?.textContent).toContain(
      'Procedimiento judicial',
    );
    expect(root().querySelector('[data-hold="hold-3"]')?.textContent).toContain(
      es.patients.legalHolds.active,
    );
    // The form is empty again, ready for the next one.
    expect(note().value).toBe('');
    expect(reasonRadios().every((radio) => !radio.checked)).toBe(true);
    await expectRefused(form(), settle);
  });

  it("puts the server's refusal of the note on the field", async () => {
    await render([]);

    await choose(0);
    await write('Una nota');
    saveButton().click();
    (await expectRequest('POST', HOLDS)).flush(
      {
        title: 'Datos no válidos',
        errors: [{ field: 'note', message: 'no debe estar vacío' }],
      },
      { status: 400, statusText: 'Bad Request' },
    );
    await shows('no debe estar vacío');

    expect(root().querySelector('tbody')).toBeNull();
    expect(note().value).toBe('Una nota');
  });

  it('keeps a hold just placed when a list read before it arrives later', async () => {
    const tick = () => new Promise((resolve) => setTimeout(resolve));
    const lists = () => http.match((req) => req.method === 'GET' && req.url === HOLDS);
    await render([ACTIVE]);
    await choose(0);
    await write('Reclamación nueva.');
    fixture.componentRef.setInput('active', false);
    fixture.detectChanges();
    fixture.componentRef.setInput('active', true);
    fixture.detectChanges();
    const [early] = lists();

    saveButton().click();
    await tick();
    const placed = { ...ACTIVE, id: 'hold-3', note: 'Reclamación nueva.' };
    http.expectOne((req) => req.method === 'POST' && req.url === HOLDS).flush(placed);
    await tick();
    early.flush([ACTIVE]);
    await tick();
    fixture.detectChanges();
    expect(root().querySelector('[data-hold="hold-3"]')).not.toBeNull();

    // That list was not used: the holds are read once more, for what others may have changed.
    const again = lists();
    expect(again).toHaveLength(1);
    again[0].flush([ACTIVE, placed]);
    await settle();
  });

  it('discards what was typed', async () => {
    await render([]);

    await choose(2);
    await write('Algo que no se envía');
    (root().querySelector('.form-actions__discard') as HTMLButtonElement).click();
    await settle();

    expect(note().value).toBe('');
    await expectRefused(form(), settle);
    expect(http.match((req) => req.method === 'POST')).toEqual([]);
  });

  it('asks before lifting a hold, naming it, and sends nothing if cancelled', async () => {
    await render([ACTIVE]);

    releaseButton('hold-1')!.click();
    await dialogButton('.confirm-dialog__confirm');
    const text = document.querySelector('mat-dialog-content')?.textContent ?? '';
    expect(text).toContain('«Reclamación»');
    expect(text).toContain('04/03/2026');
    expect(text).toContain('Queda registrado en la auditoría');
    (await dialogButton('.confirm-dialog__cancel')).click();
    await settle();

    expect(http.match((req) => req.method === 'POST')).toEqual([]);
    expect(releaseButton('hold-1')).not.toBeNull();
  });

  it('names the button of each hold by its reason and date', async () => {
    await render([ACTIVE]);

    expect(releaseButton('hold-1')?.getAttribute('aria-label')).toBe(
      'Levantar la retención por Reclamación aplicada el 04/03/2026',
    );
  });

  it('lifts the hold once confirmed, and shows it as lifted', async () => {
    await render([ACTIVE]);

    releaseButton('hold-1')!.click();
    (await dialogButton('.confirm-dialog__confirm')).click();

    const request = await expectRequest('POST', releaseUrl('hold-1'));
    expect(request.request.body).toBeNull();
    request.flush({ ...ACTIVE, releasedAt: '2026-12-18T09:00:00Z' });
    await shows(es.patients.legalHolds.released);

    expect(root().querySelector('[data-hold="hold-1"]')?.textContent).toContain(
      'Levantada el 18/12/2026',
    );
    expect(releaseButton('hold-1')).toBeNull();
  });

  it('says it was already lifted, and reads the holds again', async () => {
    await render([ACTIVE]);

    releaseButton('hold-1')!.click();
    (await dialogButton('.confirm-dialog__confirm')).click();
    (await expectRequest('POST', releaseUrl('hold-1'))).flush(
      {
        type: 'urn:dentasoft:problem:legal-hold-released',
        title: 'Retención legal ya levantada',
        detail: 'Esta retención legal ya se levantó.',
      },
      { status: 409, statusText: 'Conflict' },
    );
    (await expectRequest('GET', HOLDS)).flush([{ ...ACTIVE, releasedAt: '2026-12-17T09:00:00Z' }]);
    await shows('Esta retención legal ya se levantó.');

    await vi.waitFor(async () => {
      await settle();
      expect(releaseButton('hold-1')).toBeNull();
    });
  });
});
