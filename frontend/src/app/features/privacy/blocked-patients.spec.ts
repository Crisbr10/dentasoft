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
import { BlockedPatient } from '../../api/models/blocked-patient';
import { ActiveClinic, ClinicRole } from '../../core/clinic/active-clinic';
import { BlockedPatients } from './blocked-patients';

const API = 'https://api.dentasoft.test';
const ERASURES = `${API}/api/v1/clinic/patient-erasures`;
const BLOCKED = `${ERASURES}/blocked`;
const DESTRUCTIONS = `${ERASURES}/destructions`;
const holdsOf = (id: string): string => `${API}/api/v1/clinic/patients/${id}/legal-holds`;
const legalExportOf = (id: string): string => `${ERASURES}/${id}/legal-export`;

// Invented blocked patients: one that may be destroyed, one still waiting, one held, one in a
// clinic that has not set the blocking period.
function blocked(id: string, extra: Partial<BlockedPatient> = {}): BlockedPatient {
  return {
    erasure: {
      id: `erasure-${id}`,
      patientId: id,
      lastCareDate: '2005-03-04',
      eligibleFrom: '2020-03-04',
      blockedAt: '2021-01-15T09:30:00Z',
      blockingMonths: 24,
    },
    destroyableFrom: '2023-01-15T09:30:00Z',
    held: false,
    destroyable: false,
    ...extra,
  };
}
const READY = blocked('0190a1b2-aaaa-7000-8000-000000000001', { destroyable: true });
const READY_TOO = blocked('0190a1b2-bbbb-7000-8000-000000000002', { destroyable: true });
const WAITING = blocked('0190a1b2-cccc-7000-8000-000000000003', {
  destroyableFrom: '2999-01-01T00:00:00Z',
});
const HELD = blocked('0190a1b2-dddd-7000-8000-000000000004', { held: true });
const NO_PERIOD = blocked('0190a1b2-eeee-7000-8000-000000000005', { destroyableFrom: undefined });

const idOf = (patient: BlockedPatient): string => patient.erasure!.patientId!;

describe('BlockedPatients', () => {
  let fixture: ComponentFixture<BlockedPatients>;
  let http: HttpTestingController;
  const roles = signal<readonly ClinicRole[]>(['ADMIN_CLINICA']);

  beforeEach(() => {
    roles.set(['ADMIN_CLINICA']);
    TestBed.configureTestingModule({
      imports: [BlockedPatients, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        { provide: ActiveClinic, useValue: { roles } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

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

  async function render(list: readonly BlockedPatient[]): Promise<void> {
    fixture = TestBed.createComponent(BlockedPatients);
    fixture.detectChanges();
    (await expectRequest('GET', BLOCKED)).flush(list);
    await shows(list.length > 0 ? es.privacy.blocked.caption : es.privacy.blocked.empty);
  }

  async function dialogButton(selector: string): Promise<HTMLButtonElement> {
    let found: HTMLButtonElement | undefined;
    await vi.waitFor(() => {
      found = [...document.querySelectorAll<HTMLButtonElement>(selector)].at(-1);
      expect(found?.textContent?.trim()).toBeTruthy();
    });
    return found!;
  }

  function row(patient: BlockedPatient): HTMLElement {
    return root().querySelector(`[data-blocked="${idOf(patient)}"]`) as HTMLElement;
  }

  function tick(patient: BlockedPatient): HTMLInputElement {
    return row(patient).querySelector('input[type="checkbox"]') as HTMLInputElement;
  }

  function tickAll(): HTMLInputElement {
    return root().querySelector('[data-select-all] input[type="checkbox"]')!;
  }

  async function choose(box: HTMLInputElement): Promise<void> {
    box.click();
    await settle();
  }

  function destroyButton(): HTMLButtonElement {
    return root().querySelector('[data-destroy]') as HTMLButtonElement;
  }

  const disabled = (element: HTMLElement) => element.getAttribute('aria-disabled') === 'true';

  /** What the element's aria-describedby names, as it is read. */
  function reasonOf(element: HTMLElement): string {
    const ids = (element.getAttribute('aria-describedby') ?? '').split(' ').filter(Boolean);
    return ids
      .map((id) => root().querySelector(`[id="${id}"]`)?.textContent?.trim() ?? `no #${id}`)
      .join(' ')
      .replace(/\s+/g, ' ');
  }

  const notice = () =>
    root().querySelector('app-failure-message [role="alert"]')?.textContent?.trim();

  it('is a block titled by its own heading, and says that destroying is final', async () => {
    await render([READY]);

    const section = root().querySelector('section[aria-labelledby]') as HTMLElement;
    const heading = section.querySelector('h3') as HTMLElement;
    expect(heading.id).toBe(section.getAttribute('aria-labelledby'));
    expect(heading.textContent?.trim()).toBe(es.privacy.blocked.title);
    expect(root().textContent).toContain('es definitivo');
  });

  it('lists each patient by identifier, with their dates and why they can or cannot be destroyed', async () => {
    await render([READY, WAITING, HELD, NO_PERIOD]);

    expect(row(READY).textContent).toContain('0190a1b2');
    expect(row(READY).textContent).toContain('04/03/2005');
    expect(row(READY).textContent).toContain('15/01/2021');
    expect(row(READY).textContent).toContain('15/01/2023');
    expect(row(READY).textContent).toContain(es.privacy.blocked.states.destroyable);
    expect(row(WAITING).textContent).toContain('01/01/2999');
    expect(row(WAITING).textContent).toContain(es.privacy.blocked.states.waiting);
    expect(row(HELD).textContent).toContain(es.privacy.blocked.states.held);
    expect(row(NO_PERIOD).textContent).toContain(es.privacy.blocked.states.noPeriod);
    // No name, no record number: a blocked patient is hidden from the clinic.
    expect(row(READY).querySelector('th')?.textContent?.trim()).toBe('0190a1b2');
  });

  it('tells the administrator the blocking period is missing, only when it is', async () => {
    await render([READY]);
    expect(root().querySelector('[data-blocking-missing]')).toBeNull();

    fixture.destroy();
    await render([READY, NO_PERIOD]);
    expect(root().querySelector('[data-blocking-missing]')?.textContent).toContain(
      'La clínica no ha fijado el plazo de bloqueo',
    );
  });

  it('says so when nobody is blocked', async () => {
    await render([]);

    expect(root().querySelector('table')).toBeNull();
    expect(root().querySelector('[data-destroy]')).toBeNull();
  });

  it('only lets the patients that can be destroyed be ticked', async () => {
    await render([READY, WAITING, HELD, NO_PERIOD, READY_TOO]);

    expect(tick(READY).disabled).toBe(false);
    expect(tick(READY_TOO).disabled).toBe(false);
    for (const patient of [WAITING, HELD, NO_PERIOD]) {
      expect(disabled(tick(patient))).toBe(true);
      await choose(tick(patient));
      expect(tick(patient).checked).toBe(false);
    }
    expect(root().textContent).toContain('Seleccionados: 0');

    await choose(tickAll());
    expect(tick(READY).checked).toBe(true);
    expect(tick(READY_TOO).checked).toBe(true);
    expect(tick(WAITING).checked).toBe(false);
    expect(root().textContent).toContain('Seleccionados: 2');

    await choose(tick(READY));
    expect(tickAll().indeterminate).toBe(true);
    await choose(tickAll());
    await choose(tickAll());
    expect(root().textContent).toContain('Seleccionados: 0');
  });

  describe('destroying with nobody ticked (M00-T30)', () => {
    async function press(): Promise<void> {
      destroyButton().focus();
      destroyButton().click();
      await settle();
    }

    it('only says what is missing: ticks nobody, asks nothing and sends nothing', async () => {
      await render([READY, WAITING]);
      const opened = vi.spyOn(TestBed.inject(MatDialog), 'open');

      expect(disabled(destroyButton())).toBe(false);
      await press();

      expect(notice()).toBe(es.privacy.blocked.chooseOne);
      expect(opened).not.toHaveBeenCalled();
      expect(http.match(() => true)).toEqual([]);
      expect(tick(READY).checked).toBe(false);
      expect(tickAll().checked).toBe(false);
      expect(tickAll().indeterminate).toBe(false);
      // Never on a box: the next Space would tick a patient.
      expect(document.activeElement).toBe(destroyButton());
    });

    it('takes the notice away as soon as somebody is ticked, and it does not come back', async () => {
      await render([READY, READY_TOO]);

      await press();
      await choose(tick(READY));
      expect(notice()).toBeUndefined();
      await choose(tick(READY));
      expect(notice()).toBeUndefined();

      await press();
      expect(notice()).toBe(es.privacy.blocked.chooseOne);
      await choose(tickAll());
      expect(notice()).toBeUndefined();
    });
  });

  describe('when nobody can be destroyed (M00-T30)', () => {
    async function expectUnavailable(reason: string): Promise<void> {
      const opened = vi.spyOn(TestBed.inject(MatDialog), 'open');
      for (const control of [destroyButton(), tickAll()]) {
        expect(disabled(control)).toBe(true);
        // Still reached with the keyboard, to hear why.
        expect(control.disabled).toBe(false);
        expect(reasonOf(control)).toBe(reason);
        control.click();
        await settle();
      }
      expect(opened).not.toHaveBeenCalled();
      expect(notice()).toBeUndefined();
      expect(tickAll().checked).toBe(false);
      expect(root().textContent).toContain('Seleccionados: 0');
    }

    it('says from when the first one can be', async () => {
      const first = '2998-03-14T09:25:00Z';
      await render([WAITING, { ...WAITING, erasure: HELD.erasure, destroyableFrom: first }, HELD]);

      const at = new Date(first);
      const time = at.toLocaleTimeString('es-ES', { hour: '2-digit', minute: '2-digit' });
      await expectUnavailable(
        `Ninguno se puede destruir todavía. El primero, desde el 14/03/2998 a las ${time}.`,
      );
    });

    it('says it is their legal holds, and gives no date', async () => {
      await render([HELD, { ...HELD, destroyableFrom: '2999-01-01T00:00:00Z' }]);

      await expectUnavailable(es.privacy.blocked.nobody.held);
    });

    it('leads whoever can to where the blocking period is set', async () => {
      await render([NO_PERIOD]);
      const asked = vi.fn();
      fixture.componentInstance.periodWanted.subscribe(asked);

      await expectUnavailable(es.privacy.blocked.nobody.noPeriod);
      (root().querySelector('[data-set-period]') as HTMLButtonElement).click();
      expect(asked).toHaveBeenCalledOnce();
    });

    it('tells whoever cannot set it whom to ask', async () => {
      roles.set(['RECEPCION']);
      await render([NO_PERIOD]);

      await expectUnavailable(
        `${es.privacy.blocked.nobody.noPeriod} ${es.privacy.blocked.nobody.askPeriod}`,
      );
      expect(root().querySelector('[data-set-period]')).toBeNull();
    });
  });

  it('says why each patient cannot be destroyed, and from when if it is known', async () => {
    const heldStill = {
      ...HELD,
      erasure: READY_TOO.erasure,
      destroyableFrom: '2999-01-01T12:00:00Z',
    };
    await render([READY, WAITING, HELD, heldStill, NO_PERIOD]);

    expect(reasonOf(tick(READY))).toBe('');
    expect(reasonOf(tick(WAITING))).toMatch(
      /^Se podrá destruir desde el 01\/01\/2999 a las \d\d:\d\d\.$/,
    );
    // A hold keeps them even once the period has ended.
    expect(reasonOf(tick(HELD))).toBe(es.privacy.blocked.why.heldEnded);
    expect(reasonOf(tick(HELD))).toContain('mientras dure');
    expect(reasonOf(tick(heldStill))).toMatch(
      /^No se puede destruir mientras dure\. Además, su plazo de bloqueo termina el 01\/01\/2999 a las \d\d:\d\d\.$/,
    );
    expect(reasonOf(tick(NO_PERIOD))).toBe(es.privacy.blocked.why.noPeriod);
    const headers = [...root().querySelectorAll('thead th')].map((th) => th.textContent?.trim());
    expect(headers).toContain('Fin del plazo de bloqueo');
    expect(headers).not.toContain('Se puede destruir desde');
  });

  it('asks first, saying it is final and what stays, and sends nothing if cancelled', async () => {
    await render([READY, READY_TOO]);

    await choose(tick(READY));
    destroyButton().click();
    await dialogButton('.confirm-dialog__confirm');
    const text = document.querySelector('mat-dialog-content')?.textContent ?? '';
    expect(document.querySelector('[mat-dialog-title]')?.textContent).toContain(
      'Destruir pacientes definitivamente',
    );
    expect(text).toContain('Se borran sus datos personales y clínicos y sus documentos');
    expect(text).toContain('no se puede deshacer ni recuperar');
    expect(text).toContain('constancia sin datos personales');
    expect((await dialogButton('.confirm-dialog__confirm')).textContent).toContain(
      'Destruir definitivamente',
    );

    (await dialogButton('.confirm-dialog__cancel')).click();
    await settle();
    expect(http.match((req) => req.method === 'POST')).toEqual([]);
    expect(tick(READY).checked).toBe(true);
  });

  it('counts the patients in the confirmation when there are several', async () => {
    await render([READY, READY_TOO]);

    await choose(tickAll());
    destroyButton().click();
    await dialogButton('.confirm-dialog__confirm');

    const text = document.querySelector('mat-dialog-content')?.textContent ?? '';
    expect(text).toContain('Vas a destruir definitivamente a los 2 pacientes bloqueados');
    expect(text).toContain('no se destruye ninguno');
    (await dialogButton('.confirm-dialog__cancel')).click();
  });

  it('destroys the ticked patients once confirmed, and reads the list again', async () => {
    await render([READY, READY_TOO, WAITING]);

    await choose(tickAll());
    destroyButton().click();
    (await dialogButton('.confirm-dialog__confirm')).click();

    const request = await expectRequest('POST', DESTRUCTIONS);
    expect(request.request.body).toEqual({ patientIds: [idOf(READY), idOf(READY_TOO)] });
    request.flush([{ patientId: idOf(READY) }, { patientId: idOf(READY_TOO) }]);
    (await expectRequest('GET', BLOCKED)).flush([WAITING]);
    await shows('Pacientes destruidos: 2.');
    await vi.waitFor(async () => {
      await settle();
      expect(root().querySelector(`[data-blocked="${idOf(READY)}"]`)).toBeNull();
    });

    expect(row(WAITING)).not.toBeNull();
    expect(disabled(destroyButton())).toBe(true);
  });

  it('shows why the server refused when someone cannot be destroyed yet, and reads the list again', async () => {
    await render([READY, READY_TOO]);

    await choose(tick(READY));
    destroyButton().click();
    (await dialogButton('.confirm-dialog__confirm')).click();
    (await expectRequest('POST', DESTRUCTIONS)).flush(
      {
        type: 'urn:dentasoft:problem:patient-not-destroyable',
        title: 'Paciente no destruible todavía',
        detail:
          'Algún paciente no se puede destruir todavía: no ha terminado su plazo de bloqueo, la clínica no lo ha fijado o tiene una retención legal activa. No se ha destruido ninguno.',
      },
      { status: 409, statusText: 'Conflict' },
    );
    (await expectRequest('GET', BLOCKED)).flush([{ ...READY, held: true }, READY_TOO]);
    await shows('Paciente no destruible todavía');
    await vi.waitFor(async () => {
      await settle();
      expect(disabled(tick(READY))).toBe(true);
    });

    expect(root().querySelector('[role="alert"]')?.textContent).toContain(
      'No se ha destruido ninguno',
    );
    // What was ticked and can no longer be destroyed is not ticked any more.
    expect(tick(READY).checked).toBe(false);
    expect(root().textContent).toContain('Seleccionados: 0');
  });

  describe('legal export', () => {
    function reasons(): HTMLInputElement[] {
      return [
        ...document.querySelectorAll<HTMLInputElement>('mat-radio-button input[type="radio"]'),
      ];
    }

    function exportButton(patient: BlockedPatient): HTMLButtonElement {
      return row(patient).querySelector('[data-legal-export]') as HTMLButtonElement;
    }

    it('names each button of the row starting with the text it shows, as whoever uses voice control says it', async () => {
      await render([WAITING]);

      const buttons = [...row(WAITING).querySelectorAll<HTMLButtonElement>('button')];
      expect(buttons.map((button) => button.textContent?.trim())).toEqual([
        es.privacy.blocked.holds,
        es.privacy.blocked.legalExport,
      ]);
      for (const button of buttons) {
        const shown = button.textContent!.trim();
        expect(button.getAttribute('aria-label')!.slice(0, shown.length)).toBe(shown);
      }
    });

    it('asks for the reason, from the closed list in Spanish, and warns about health data', async () => {
      await render([WAITING]);

      exportButton(WAITING).click();
      await dialogButton('.reason-dialog__confirm');

      const labels = [...document.querySelectorAll('mat-radio-button')].map((radio) =>
        radio.textContent?.trim(),
      );
      expect(labels).toEqual([
        'Reclamación',
        'Procedimiento judicial',
        'Requerimiento de una autoridad',
      ]);
      const text = document.querySelector('mat-dialog-content')?.textContent ?? '';
      expect(text).toContain('incluidos los de salud');
      expect(text).toContain('queda registrado en la auditoría');
      expect(text).toContain('por un canal seguro');
    });

    it('sends nothing without a reason, nor when cancelled', async () => {
      await render([WAITING]);

      exportButton(WAITING).click();
      (await dialogButton('.reason-dialog__confirm')).click();
      await settle();
      expect(document.querySelector('.reason-dialog__error')?.textContent).toContain(
        es.dialogs.reasonRequired,
      );
      (await dialogButton('.reason-dialog__cancel')).click();
      await settle();

      expect(http.match((req) => req.method === 'POST')).toEqual([]);
    });

    it('downloads the document with the reason chosen, named by the record number, without keeping it', async () => {
      await render([WAITING]);
      let saved: Blob | undefined;
      vi.spyOn(URL, 'createObjectURL').mockImplementation((file) => {
        saved = file as Blob;
        return 'blob:legal-export';
      });
      const revoke = vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => undefined);
      const setItem = vi.spyOn(Storage.prototype, 'setItem');
      const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
        this: HTMLAnchorElement,
      ) {
        expect(this.download).toBe('paciente-42.json');
        expect(this.href).toBe('blob:legal-export');
      });

      exportButton(WAITING).click();
      await dialogButton('.reason-dialog__confirm');
      reasons()[1].click();
      (await dialogButton('.reason-dialog__confirm')).click();

      const request = await expectRequest('POST', legalExportOf(idOf(WAITING)));
      expect(request.request.body).toEqual({ reason: 'JUDICIAL_PROCEEDING' });
      const document = { formatVersion: 1, patient: { recordNumber: 42 }, consents: [] };
      request.flush(document);
      await shows(es.privacy.legalExport.done);

      expect(click).toHaveBeenCalledOnce();
      expect(JSON.parse(await saved!.text())).toEqual(document);
      await vi.waitFor(() => expect(revoke).toHaveBeenCalledWith('blob:legal-export'));
      expect(setItem).not.toHaveBeenCalled();
    });

    it('names the file by the start of the identifier when the document has no record number', async () => {
      await render([WAITING]);
      vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:legal-export');
      vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => undefined);
      const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
        this: HTMLAnchorElement,
      ) {
        expect(this.download).toBe('paciente-0190a1b2.json');
      });

      exportButton(WAITING).click();
      await dialogButton('.reason-dialog__confirm');
      reasons()[0].click();
      (await dialogButton('.reason-dialog__confirm')).click();
      (await expectRequest('POST', legalExportOf(idOf(WAITING)))).flush({ formatVersion: 1 });
      await shows(es.privacy.legalExport.done);

      expect(click).toHaveBeenCalledOnce();
    });

    it('shows why the server refused, and reads the list again when the patient is no longer blocked', async () => {
      await render([WAITING]);

      exportButton(WAITING).click();
      await dialogButton('.reason-dialog__confirm');
      reasons()[2].click();
      (await dialogButton('.reason-dialog__confirm')).click();
      (await expectRequest('POST', legalExportOf(idOf(WAITING)))).flush(
        {
          title: 'Paciente no encontrado',
          detail: 'No existe ningún paciente con ese identificador en la clínica.',
        },
        { status: 404, statusText: 'Not Found' },
      );
      (await expectRequest('GET', BLOCKED)).flush([]);

      await shows('No existe ningún paciente con ese identificador en la clínica.');
    });
  });

  describe('legal holds', () => {
    it('opens the holds of the patient in a dialog, and reads the list again when it closes', async () => {
      await render([READY]);

      (row(READY).querySelector('[data-holds]') as HTMLButtonElement).click();
      (await expectRequest('GET', holdsOf(idOf(READY)))).flush([]);
      await vi.waitFor(() => {
        expect(document.querySelector('[mat-dialog-title]')?.textContent).toContain(
          es.patients.legalHolds.dialogTitle,
        );
        expect(document.querySelector('app-legal-holds-tab')?.textContent).toContain(
          es.patients.legalHolds.place.title,
        );
      });

      const close = [
        ...document.querySelectorAll<HTMLButtonElement>('mat-dialog-actions button'),
      ].at(-1)!;
      close.click();
      (await expectRequest('GET', BLOCKED)).flush([{ ...READY, held: true }]);
      await shows(es.privacy.blocked.states.held);

      expect(disabled(tick(READY))).toBe(true);
    });
  });
});
