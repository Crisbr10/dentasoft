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
import { SettingsDetails } from '../../api/models/settings-details';
import { UnsavedChanges } from '../../shared/forms/unsaved-changes';
import { ErasureBlockingPeriod } from './erasure-blocking-period';

const API = 'https://api.dentasoft.test';
const SETTINGS = `${API}/api/v1/clinic/settings`;

// Invented settings: a clinic that has not set the blocking period yet, and one that has.
const NOT_SET: SettingsDetails = {
  defaultAppointmentMinutes: 30,
  contactEmail: 'recepcion@clinica.test',
  contactPhone: '+34 600 000 000',
  retentionYears: 15,
  effectiveRetentionYears: 15,
  minimumRetentionYears: 15,
  version: 4,
};
const TWENTY_FOUR: SettingsDetails = { ...NOT_SET, erasureBlockingMonths: 24, version: 5 };

describe('ErasureBlockingPeriod', () => {
  let fixture: ComponentFixture<ErasureBlockingPeriod>;
  let http: HttpTestingController;
  let changes: UnsavedChanges;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [ErasureBlockingPeriod, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        UnsavedChanges,
      ],
    });
    http = TestBed.inject(HttpTestingController);
    changes = TestBed.inject(UnsavedChanges);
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

  async function render(details: SettingsDetails): Promise<void> {
    fixture = TestBed.createComponent(ErasureBlockingPeriod);
    fixture.detectChanges();
    (await expectRequest('GET', SETTINGS)).flush(details);
    await shows(es.privacy.blocking.applied);
  }

  function field(): HTMLInputElement {
    return root().querySelector('input') as HTMLInputElement;
  }

  function saveButton(): HTMLButtonElement {
    return root().querySelector('.form-actions__save') as HTMLButtonElement;
  }

  async function type(months: string): Promise<void> {
    field().value = months;
    field().dispatchEvent(new Event('input'));
    field().dispatchEvent(new Event('blur'));
    await settle();
  }

  async function dialogButton(selector: string): Promise<HTMLButtonElement> {
    let found: HTMLButtonElement | undefined;
    await vi.waitFor(() => {
      found = [...document.querySelectorAll<HTMLButtonElement>(selector)].at(-1);
      expect(found?.textContent?.trim()).toBeTruthy();
    });
    return found!;
  }

  it('is a block titled by its own heading, with the warning always in sight', async () => {
    fixture = TestBed.createComponent(ErasureBlockingPeriod);
    fixture.detectChanges();
    const section = root().querySelector('section[aria-labelledby]') as HTMLElement;
    const heading = section.querySelector('h3') as HTMLElement;
    expect(heading.id).toBe(section.getAttribute('aria-labelledby'));
    expect(heading.textContent?.trim()).toBe(es.privacy.blocking.title);
    // Before the settings arrive, and after they fail: the warning does not depend on them.
    expect(root().querySelector('[data-blocking-warning]')?.textContent).toContain(
      es.privacy.blocking.warning.title,
    );

    (await expectRequest('GET', SETTINGS)).flush(null, { status: 500, statusText: 'Error' });
    await shows(es.states.failed);
    expect(root().querySelector('[data-blocking-warning]')).not.toBeNull();
  });

  it('says that without a period nobody can be destroyed, and proposes no value', async () => {
    await render(NOT_SET);

    expect(root().querySelector('[data-blocking-applied]')?.textContent).toContain(
      es.privacy.blocking.notSet,
    );
    expect(root().querySelector('[data-blocking-warning]')?.textContent).toContain(
      'Sin plazo de bloqueo no se puede destruir ningún paciente',
    );
    expect(root().querySelector('[data-blocking-warning]')?.textContent).toContain(
      'Dentasoft no propone ningún valor',
    );
    expect(field().value).toBe('');
    expect(saveButton().disabled).toBe(true);
  });

  it('shows the period that applies once it is set', async () => {
    await render(TWENTY_FOUR);

    expect(root().querySelector('[data-blocking-applied]')?.textContent).toContain('24');
    expect(field().value).toBe('24');
  });

  it('sets the period for the first time without asking, leaving the retention period out', async () => {
    await render(NOT_SET);

    await type('24');
    expect(saveButton().disabled).toBe(false);
    saveButton().click();

    const saved = await expectRequest('PUT', SETTINGS);
    expect(saved.request.body).toEqual({
      defaultAppointmentMinutes: 30,
      contactEmail: 'recepcion@clinica.test',
      contactPhone: '+34 600 000 000',
      erasureBlockingMonths: 24,
      version: 4,
    });
    expect(saved.request.body).not.toHaveProperty('retentionYears');
    expect(document.querySelector('.confirm-dialog__confirm')).toBeNull();
    saved.flush(TWENTY_FOUR);
    await shows(es.privacy.blocking.saved);
    expect(root().querySelector('[data-blocking-applied]')?.textContent).toContain('24');
    expect(changes.pending()).toBe(false);
  });

  it('hands the saved settings to the page, so the next block saves with their version', async () => {
    await render(NOT_SET);
    const emitted: SettingsDetails[] = [];
    fixture.componentInstance.saved.subscribe((details) => emitted.push(details));

    await type('24');
    saveButton().click();
    (await expectRequest('PUT', SETTINGS)).flush(TWENTY_FOUR);
    await shows(es.privacy.blocking.saved);

    expect(emitted).toEqual([TWENTY_FOUR]);
  });

  it('takes the version another block saved, and then saves with it', async () => {
    await render(NOT_SET);

    fixture.componentInstance.adopt({ ...NOT_SET, retentionYears: 20, version: 9 });
    await type('12');
    saveButton().click();

    const saved = await expectRequest('PUT', SETTINGS);
    expect(saved.request.body).toMatchObject({ erasureBlockingMonths: 12, version: 9 });
    saved.flush({ ...NOT_SET, erasureBlockingMonths: 12, version: 10 });
    await shows(es.privacy.blocking.saved);
  });

  it('keeps what is being typed when another block saves', async () => {
    await render(NOT_SET);

    await type('12');
    fixture.componentInstance.adopt({ ...NOT_SET, version: 9 });
    await settle();

    expect(field().value).toBe('12');
  });

  it('asks before shortening the period, and saves it once confirmed', async () => {
    await render(TWENTY_FOUR);

    await type('12');
    saveButton().click();
    await dialogButton('.confirm-dialog__confirm');
    expect(document.querySelector('mat-dialog-content')?.textContent).toContain(
      'Vas a acortar el plazo de bloqueo (en meses) de 24 a 12',
    );
    expect(http.match((req) => req.method === 'PUT')).toEqual([]);
    (await dialogButton('.confirm-dialog__confirm')).click();

    const saved = await expectRequest('PUT', SETTINGS);
    expect(saved.request.body).toMatchObject({ erasureBlockingMonths: 12, version: 5 });
    saved.flush({ ...TWENTY_FOUR, erasureBlockingMonths: 12, version: 6 });
    await shows(es.privacy.blocking.saved);
  });

  it('sends nothing when shortening the period is cancelled', async () => {
    await render(TWENTY_FOUR);

    await type('12');
    saveButton().click();
    (await dialogButton('.confirm-dialog__cancel')).click();
    await settle();

    expect(http.match((req) => req.method === 'PUT')).toEqual([]);
  });

  it('lengthens the period without asking', async () => {
    await render(TWENTY_FOUR);

    await type('36');
    saveButton().click();

    const saved = await expectRequest('PUT', SETTINGS);
    expect(document.querySelector('.confirm-dialog__confirm')).toBeNull();
    expect(saved.request.body).toMatchObject({ erasureBlockingMonths: 36 });
    saved.flush({ ...TWENTY_FOUR, erasureBlockingMonths: 36, version: 6 });
    await shows(es.privacy.blocking.saved);
  });

  it('refuses a period out of range, or not a whole number, without sending it', async () => {
    await render(NOT_SET);

    for (const wrong of ['0', '1201', '1.5']) {
      await type(wrong);
      expect(saveButton().disabled).toBe(true);
      expect(root().querySelector('mat-error')?.textContent).toContain(
        'Escribe un número entero de meses entre 1 y 1200.',
      );
    }
    expect(http.match((req) => req.method === 'PUT')).toEqual([]);

    await type('1200');
    expect(saveButton().disabled).toBe(false);
    await type('1');
    expect(saveButton().disabled).toBe(false);
  });

  it('may stay empty until a period is set, and from then on cannot be emptied', async () => {
    await render(NOT_SET);
    expect(field().required).toBe(false);
    await type('');
    expect(field().validity.valid).toBe(true);

    fixture.destroy();
    http.verify();
    await render(TWENTY_FOUR);
    expect(field().required).toBe(true);
    await type('');
    expect(saveButton().disabled).toBe(true);
    expect(root().querySelector('mat-error')?.textContent).toContain(es.forms.errors.required);
  });

  it('asks before leaving with a period not saved, and not after discarding it', async () => {
    await render(TWENTY_FOUR);
    expect(changes.pending()).toBe(false);

    await type('36');
    expect(changes.pending()).toBe(true);
    (root().querySelector('.form-actions__discard') as HTMLButtonElement).click();
    await settle();

    expect(changes.pending()).toBe(false);
    expect(field().value).toBe('24');
  });

  it('explains a refusal of the server and keeps the period typed', async () => {
    await render(NOT_SET);

    await type('24');
    saveButton().click();
    (await expectRequest('PUT', SETTINGS)).flush(null, { status: 500, statusText: 'Error' });
    await shows(es.forms.unexpected);

    expect(changes.pending()).toBe(true);
    expect(field().value).toBe('24');
  });

  it('offers to read the period again after a change made by someone else', async () => {
    await render(NOT_SET);

    await type('24');
    saveButton().click();
    (await expectRequest('PUT', SETTINGS)).flush(
      {
        type: 'urn:dentasoft:problem:version-conflict',
        title: 'Conflicto de versión',
        detail: 'Otra persona ha cambiado estos datos. Vuelve a cargarlos.',
      },
      { status: 409, statusText: 'Conflict' },
    );
    await shows('Otra persona ha cambiado estos datos.');

    const reload = [...root().querySelectorAll<HTMLButtonElement>('button')].find((b) =>
      b.textContent?.includes(es.privacy.blocking.reload),
    )!;
    reload.click();
    (await expectRequest('GET', SETTINGS)).flush({ ...TWENTY_FOUR, version: 6 });
    await vi.waitFor(async () => {
      await settle();
      expect(field().value).toBe('24');
    });
  });
});
