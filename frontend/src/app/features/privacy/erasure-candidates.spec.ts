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
import { ErasureCandidate } from '../../api/models/erasure-candidate';
import { ErasureCandidates } from './erasure-candidates';

const API = 'https://api.dentasoft.test';
const CANDIDATES = `${API}/api/v1/clinic/patient-erasures/candidates`;
const BLOCKS = `${API}/api/v1/clinic/patient-erasures/blocks`;

// Invented patients: one still active, one deactivated.
const ANA: ErasureCandidate = {
  patientId: '0190a1b2-0000-7000-8000-000000000001',
  recordNumber: 12,
  givenName: 'Ana',
  familyName: 'Prueba Ejemplo',
  active: true,
  lastCareDate: '2010-03-04',
  retentionYears: 15,
  eligibleFrom: '2025-03-04',
};
const LUIS: ErasureCandidate = {
  patientId: '0190a1b2-0000-7000-8000-000000000002',
  recordNumber: 7,
  givenName: 'Luis',
  familyName: 'Ficticio Antiguo',
  active: false,
  lastCareDate: '2009-11-20',
  retentionYears: 15,
  eligibleFrom: '2024-11-20',
};

describe('ErasureCandidates', () => {
  let fixture: ComponentFixture<ErasureCandidates>;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [ErasureCandidates, translocoTesting()],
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

  async function render(list: readonly ErasureCandidate[]): Promise<void> {
    fixture = TestBed.createComponent(ErasureCandidates);
    fixture.detectChanges();
    (await expectRequest('GET', CANDIDATES)).flush(list);
    await shows(list.length > 0 ? 'Prueba Ejemplo, Ana' : es.privacy.candidates.empty);
  }

  async function dialogButton(selector: string): Promise<HTMLButtonElement> {
    let found: HTMLButtonElement | undefined;
    await vi.waitFor(() => {
      found = [...document.querySelectorAll<HTMLButtonElement>(selector)].at(-1);
      expect(found?.textContent?.trim()).toBeTruthy();
    });
    return found!;
  }

  function tick(id: string): HTMLInputElement {
    return root().querySelector(`[data-candidate="${id}"] input[type="checkbox"]`)!;
  }

  function tickAll(): HTMLInputElement {
    return root().querySelector('[data-select-all] input[type="checkbox"]')!;
  }

  async function choose(box: HTMLInputElement): Promise<void> {
    box.click();
    await settle();
  }

  function blockButton(): HTMLButtonElement {
    return root().querySelector('[data-block]') as HTMLButtonElement;
  }

  it('is a block titled by its own heading, and explains who is listed and what blocking does', async () => {
    await render([ANA]);

    const section = root().querySelector('section[aria-labelledby]') as HTMLElement;
    const heading = section.querySelector('h3') as HTMLElement;
    expect(heading.id).toBe(section.getAttribute('aria-labelledby'));
    expect(heading.textContent?.trim()).toBe(es.privacy.candidates.title);
    expect(root().textContent).toContain('Nada se bloquea sin tu confirmación');
  });

  it('lists each patient with their record, dates and whether they are still active', async () => {
    await render([ANA, LUIS]);

    const rows = [...root().querySelectorAll('tbody tr')].map((row) => row.textContent);
    expect(rows.length).toBe(2);
    expect(rows[0]).toContain('12');
    expect(rows[0]).toContain('Prueba Ejemplo, Ana');
    expect(rows[0]).toContain('04/03/2010');
    expect(rows[0]).toContain('04/03/2025');
    expect(rows[0]).toContain(es.privacy.candidates.active);
    expect(rows[1]).toContain('Ficticio Antiguo, Luis');
    expect(rows[1]).toContain(es.privacy.candidates.deactivated);
    expect(root().querySelector('table caption')?.textContent).toContain(
      es.privacy.candidates.caption,
    );
  });

  it('says so when nobody is eligible', async () => {
    await render([]);

    expect(root().textContent).toContain(es.privacy.candidates.empty);
    expect(root().querySelector('table')).toBeNull();
    expect(root().querySelector('[data-block]')).toBeNull();
  });

  it('says so when the list cannot be read, and reads it again on request', async () => {
    fixture = TestBed.createComponent(ErasureCandidates);
    fixture.detectChanges();
    (await expectRequest('GET', CANDIDATES)).flush(null, { status: 500, statusText: 'Error' });
    await shows(es.states.failed);

    const retry = [...root().querySelectorAll<HTMLButtonElement>('button')].find((b) =>
      b.textContent?.includes(es.states.retry),
    )!;
    retry.click();
    (await expectRequest('GET', CANDIDATES)).flush([ANA]);
    await shows('Prueba Ejemplo, Ana');
  });

  it('blocks nothing until a patient is ticked, and ticks them all from the header', async () => {
    await render([ANA, LUIS]);
    expect(root().textContent).toContain('Seleccionados: 0');

    await choose(tick(ANA.patientId!));
    expect(root().textContent).toContain('Seleccionados: 1');
    expect(tickAll().indeterminate).toBe(true);

    await choose(tickAll());
    expect(tick(LUIS.patientId!).checked).toBe(true);
    expect(root().textContent).toContain('Seleccionados: 2');

    await choose(tickAll());
    expect(tick(ANA.patientId!).checked).toBe(false);
    expect(root().textContent).toContain('Seleccionados: 0');
  });

  it('only says what is missing when blocking with nobody ticked (M00-T30)', async () => {
    await render([ANA, LUIS]);
    const opened = vi.spyOn(TestBed.inject(MatDialog), 'open');
    const notice = () =>
      root().querySelector('app-failure-message [role="alert"]')?.textContent?.trim();

    blockButton().focus();
    blockButton().click();
    await settle();

    expect(notice()).toBe(es.privacy.candidates.chooseOne);
    expect(opened).not.toHaveBeenCalled();
    expect(http.match(() => true)).toEqual([]);
    expect(tick(ANA.patientId!).checked).toBe(false);
    expect(tick(LUIS.patientId!).checked).toBe(false);
    // Never on a box: the next Space would tick a patient.
    expect(document.activeElement).toBe(blockButton());

    // Gone as soon as somebody is ticked, and it does not come back by itself.
    await choose(tick(ANA.patientId!));
    expect(notice()).toBeUndefined();
    await choose(tick(ANA.patientId!));
    expect(notice()).toBeUndefined();
  });

  it('names each box after the patient it ticks', async () => {
    await render([ANA]);

    expect(
      root()
        .querySelector(`[data-candidate="${ANA.patientId}"] input[type="checkbox"]`)
        ?.getAttribute('aria-label'),
    ).toBe('Seleccionar a Prueba Ejemplo, Ana (historia 12)');
  });

  it('asks first, naming the patient and that it cannot be undone, and sends nothing if cancelled', async () => {
    await render([ANA, LUIS]);

    await choose(tick(ANA.patientId!));
    blockButton().click();
    await dialogButton('.confirm-dialog__confirm');
    const text = document.querySelector('mat-dialog-content')?.textContent ?? '';
    expect(text).toContain('Ana Prueba Ejemplo');
    expect(text).toContain('historia 12');
    expect(text).toContain('No hay vuelta atrás desde la aplicación');
    expect(text).toContain('se le dará de baja');
    expect(http.match((req) => req.method === 'POST')).toEqual([]);

    (await dialogButton('.confirm-dialog__cancel')).click();
    await settle();
    expect(http.match((req) => req.method === 'POST')).toEqual([]);
    expect(tick(ANA.patientId!).checked).toBe(true);
  });

  it('counts the patients in the confirmation when there are several', async () => {
    await render([ANA, LUIS]);

    await choose(tickAll());
    blockButton().click();
    await dialogButton('.confirm-dialog__confirm');

    const text = document.querySelector('mat-dialog-content')?.textContent ?? '';
    expect(text).toContain('Vas a bloquear a los 2 pacientes seleccionados');
    expect(text).toContain('los que estén en activo se darán de baja');
    expect(text).toContain('no se bloquea ninguno');
    (await dialogButton('.confirm-dialog__cancel')).click();
  });

  it('blocks the ticked patients once confirmed, tells the page and reads the list again', async () => {
    await render([ANA, LUIS]);
    let told = 0;
    fixture.componentInstance.blocked.subscribe(() => told++);

    await choose(tick(ANA.patientId!));
    await choose(tick(LUIS.patientId!));
    blockButton().click();
    (await dialogButton('.confirm-dialog__confirm')).click();

    const request = await expectRequest('POST', BLOCKS);
    expect(request.request.body).toEqual({ patientIds: [ANA.patientId, LUIS.patientId] });
    request.flush([{ patientId: ANA.patientId }, { patientId: LUIS.patientId }]);
    (await expectRequest('GET', CANDIDATES)).flush([]);
    await shows('Pacientes bloqueados: 2.');
    await shows(es.privacy.candidates.empty);

    expect(told).toBe(1);
    expect(root().querySelector('table')).toBeNull();
  });

  it('shows why the server refused when someone is no longer eligible, and reads the list again', async () => {
    await render([ANA, LUIS]);

    await choose(tick(ANA.patientId!));
    blockButton().click();
    (await dialogButton('.confirm-dialog__confirm')).click();
    (await expectRequest('POST', BLOCKS)).flush(
      {
        type: 'urn:dentasoft:problem:patient-not-eligible',
        title: 'Paciente no elegible',
        detail:
          'Algún paciente no se puede bloquear: su plazo de conservación no ha vencido, tiene una retención legal activa o una cita pendiente. No se ha bloqueado ninguno.',
      },
      { status: 409, statusText: 'Conflict' },
    );
    (await expectRequest('GET', CANDIDATES)).flush([LUIS]);
    await shows('Paciente no elegible');
    await vi.waitFor(async () => {
      await settle();
      expect(root().querySelector(`[data-candidate="${ANA.patientId}"]`)).toBeNull();
    });

    expect(root().querySelector('[role="alert"]')?.textContent).toContain(
      'No se ha bloqueado ninguno',
    );
    expect(root().querySelector(`[data-candidate="${ANA.patientId}"]`)).toBeNull();
    // What was ticked and is gone no longer counts.
    expect(root().textContent).toContain('Seleccionados: 0');
  });

  it('says it could not block on any other failure, and leaves the list as it was', async () => {
    await render([ANA]);

    await choose(tick(ANA.patientId!));
    blockButton().click();
    (await dialogButton('.confirm-dialog__confirm')).click();
    (await expectRequest('POST', BLOCKS)).flush(null, { status: 500, statusText: 'Error' });
    await shows(es.forms.unexpected);

    expect(http.match((req) => req.method === 'GET')).toEqual([]);
    expect(tick(ANA.patientId!).checked).toBe(true);
  });
});
