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
import { RetentionPeriod } from './retention-period';

const API = 'https://api.dentasoft.test';
const SETTINGS = `${API}/api/v1/clinic/settings`;
const RESET = `${SETTINGS}/retention-reset`;

// Invented settings: a clinic that keeps its records 15 years, above the minimum of 5.
const FIFTEEN: SettingsDetails = {
  defaultAppointmentMinutes: 30,
  contactEmail: 'recepcion@clinica.test',
  contactPhone: '+34 600 000 000',
  retentionYears: 15,
  effectiveRetentionYears: 15,
  minimumRetentionYears: 5,
  version: 4,
};

const AT_MINIMUM: SettingsDetails = {
  ...FIFTEEN,
  retentionYears: undefined,
  effectiveRetentionYears: 5,
  version: 5,
};

describe('RetentionPeriod', () => {
  let fixture: ComponentFixture<RetentionPeriod>;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [RetentionPeriod, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        UnsavedChanges,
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

  async function render(details: SettingsDetails): Promise<void> {
    fixture = TestBed.createComponent(RetentionPeriod);
    fixture.detectChanges();
    (await expectRequest('GET', SETTINGS)).flush(details);
    await shows(es.privacy.retention.applied);
  }

  function button(text: string): HTMLButtonElement | undefined {
    return [...root().querySelectorAll<HTMLButtonElement>('button')].find((b) =>
      b.textContent?.trim().startsWith(text),
    );
  }

  function saveButton(): HTMLButtonElement {
    return root().querySelector('.form-actions__save') as HTMLButtonElement;
  }

  function discardButton(): HTMLButtonElement {
    return root().querySelector('.form-actions__discard') as HTMLButtonElement;
  }

  async function dialogButton(selector: string): Promise<HTMLButtonElement> {
    let found: HTMLButtonElement | undefined;
    await vi.waitFor(() => {
      found = [...document.querySelectorAll<HTMLButtonElement>(selector)].at(-1);
      expect(found?.textContent?.trim()).toBeTruthy();
    });
    return found!;
  }

  async function type(years: string): Promise<void> {
    const field = root().querySelector('input') as HTMLInputElement;
    field.value = years;
    field.dispatchEvent(new Event('input'));
    field.dispatchEvent(new Event('blur'));
    await settle();
  }

  function warning(): HTMLElement | null {
    return root().querySelector('[data-retention-warning]');
  }

  it('always shows the warning about the rules of each autonomous community', async () => {
    fixture = TestBed.createComponent(RetentionPeriod);
    fixture.detectChanges();
    expect(warning()?.textContent).toContain('en Cataluña, por ejemplo, la ley exige al menos 15');
    expect(warning()?.textContent).toContain('Compruébalo con tu asesor');

    (await expectRequest('GET', SETTINGS)).flush(null, { status: 500, statusText: 'Error' });
    await shows(es.states.failed);
    expect(warning()).not.toBeNull();
  });

  it('is a block titled by its own heading, with the warning as a status notice', async () => {
    await render(FIFTEEN);

    const section = root().querySelector('section[aria-labelledby]') as HTMLElement;
    const heading = section.querySelector('h3') as HTMLElement;
    expect(heading.id).toBe(section.getAttribute('aria-labelledby'));
    expect(heading.textContent?.trim()).toBe(es.privacy.retention.title);
    expect(warning()?.querySelector('[role="status"]')).not.toBeNull();
    expect(root().querySelector('dl')).not.toBeNull();
    expect(root().querySelector('app-action-bar')).not.toBeNull();
  });

  it('shows the period that applies and the minimum', async () => {
    await render(FIFTEEN);

    expect(root().querySelector('[data-retention-applied]')?.textContent).toContain('15 años');
    expect(root().textContent).toContain('5 años');
    expect((root().querySelector('input') as HTMLInputElement).value).toBe('15');
    expect(button('Volver al mínimo (5 años)')).toBeDefined();
  });

  it('raises the period without asking, sending the other settings as they were read', async () => {
    await render(FIFTEEN);

    await type('20');
    button(es.privacy.retention.save)!.click();

    const saved = await expectRequest('PUT', SETTINGS);
    expect(saved.request.body).toEqual({
      defaultAppointmentMinutes: 30,
      contactEmail: 'recepcion@clinica.test',
      contactPhone: '+34 600 000 000',
      retentionYears: 20,
      version: 4,
    });
    expect(document.querySelector('.confirm-dialog__confirm')).toBeNull();
    saved.flush({ ...FIFTEEN, retentionYears: 20, effectiveRetentionYears: 20, version: 5 });
    await shows('Guardado: la clínica conserva los datos 20 años.');
  });

  it('asks before lowering the period, and saves it once confirmed', async () => {
    await render(FIFTEEN);

    await type('10');
    button(es.privacy.retention.save)!.click();
    await dialogButton('.confirm-dialog__confirm');
    expect(document.querySelector('mat-dialog-content')?.textContent).toContain(
      'Vas a bajar el plazo de conservación de 15 a 10 años',
    );
    expect(http.match((req) => req.method === 'PUT')).toEqual([]);
    (await dialogButton('.confirm-dialog__confirm')).click();

    const saved = await expectRequest('PUT', SETTINGS);
    expect(saved.request.body).toMatchObject({ retentionYears: 10, version: 4 });
    saved.flush({ ...FIFTEEN, retentionYears: 10, effectiveRetentionYears: 10, version: 5 });
    await shows('Guardado: la clínica conserva los datos 10 años.');
  });

  it('keeps the period when lowering it is cancelled', async () => {
    await render(FIFTEEN);

    await type('10');
    button(es.privacy.retention.save)!.click();
    (await dialogButton('.confirm-dialog__cancel')).click();
    await settle();

    expect(http.match((req) => req.method === 'PUT')).toEqual([]);
  });

  it('refuses a period below the minimum without sending it', async () => {
    await render(FIFTEEN);

    await type('3');
    await settle();

    expect(saveButton().disabled).toBe(true);
    saveButton().click();
    await settle();
    expect(http.match((req) => req.method === 'PUT')).toEqual([]);
    expect(root().querySelector('mat-error')?.textContent).toContain(
      'Escribe un número entero de años entre 5 y 100.',
    );
  });

  it('only lets the period be saved or discarded once it changed and is valid', async () => {
    await render(FIFTEEN);
    expect(saveButton().disabled).toBe(true);
    expect(discardButton().disabled).toBe(true);

    await type('20');
    expect(saveButton().disabled).toBe(false);
    expect(discardButton().disabled).toBe(false);

    await type('');
    expect(saveButton().disabled).toBe(true);
    await type('101');
    expect(saveButton().disabled).toBe(true);
    await type('15');
    expect(discardButton().disabled).toBe(false);
  });

  it('asks before leaving with a period not saved, and not after saving or discarding it', async () => {
    const changes = TestBed.inject(UnsavedChanges);
    await render(FIFTEEN);
    expect(changes.pending()).toBe(false);

    await type('20');
    expect(changes.pending()).toBe(true);
    discardButton().click();
    await settle();
    expect(changes.pending()).toBe(false);
    expect((root().querySelector('input') as HTMLInputElement).value).toBe('15');

    await type('20');
    saveButton().click();
    (await expectRequest('PUT', SETTINGS)).flush({
      ...FIFTEEN,
      retentionYears: 20,
      effectiveRetentionYears: 20,
      version: 5,
    });
    await shows('Guardado: la clínica conserva los datos 20 años.');
    expect(changes.pending()).toBe(false);
    expect(saveButton().disabled).toBe(true);
  });

  it('keeps asking when saving the period failed', async () => {
    const changes = TestBed.inject(UnsavedChanges);
    await render(FIFTEEN);

    await type('20');
    saveButton().click();
    (await expectRequest('PUT', SETTINGS)).flush(null, { status: 500, statusText: 'Error' });
    await shows(es.forms.unexpected);

    expect(changes.pending()).toBe(true);
  });

  it('goes back to the minimum with its own action, once confirmed', async () => {
    await render(FIFTEEN);

    button('Volver al mínimo (5 años)')!.click();
    await dialogButton('.confirm-dialog__confirm');
    expect(document.querySelector('mat-dialog-content')?.textContent).toContain(
      'El plazo pasará de 15 años al mínimo de la plataforma, 5 años.',
    );
    (await dialogButton('.confirm-dialog__confirm')).click();

    const reset = await expectRequest('POST', RESET);
    expect(reset.request.body).toEqual({ version: 4 });
    reset.flush(AT_MINIMUM);
    await shows('La clínica vuelve al mínimo de la plataforma: 5 años.');
    expect(root().textContent).toContain(es.privacy.retention.isMinimum);
    expect(button('Volver al mínimo')).toBeUndefined();
  });

  it('offers to read the period again after a change made by someone else', async () => {
    await render(FIFTEEN);

    await type('20');
    button(es.privacy.retention.save)!.click();
    (await expectRequest('PUT', SETTINGS)).flush(
      {
        type: 'urn:dentasoft:problem:version-conflict',
        title: 'Conflicto de versión',
        detail: 'Otra persona ha cambiado estos datos. Vuelve a cargarlos.',
      },
      { status: 409, statusText: 'Conflict' },
    );
    await shows('Otra persona ha cambiado estos datos.');

    button(es.privacy.retention.reload)!.click();
    (await expectRequest('GET', SETTINGS)).flush({ ...FIFTEEN, version: 6 });
    await vi.waitFor(async () => {
      await settle();
      expect(button(es.privacy.retention.reload)).toBeUndefined();
    });
  });

  it('hands the saved settings to the page, so another block of it saves with their version', async () => {
    await render(FIFTEEN);
    const emitted: SettingsDetails[] = [];
    fixture.componentInstance.saved.subscribe((details) => emitted.push(details));

    await type('20');
    saveButton().click();
    const saved = { ...FIFTEEN, retentionYears: 20, effectiveRetentionYears: 20, version: 5 };
    (await expectRequest('PUT', SETTINGS)).flush(saved);
    await shows('Guardado: la clínica conserva los datos 20 años.');

    expect(emitted).toEqual([saved]);
  });

  it('takes the version another block saved, and then saves with it', async () => {
    await render(FIFTEEN);

    fixture.componentInstance.adopt({ ...FIFTEEN, erasureBlockingMonths: 24, version: 9 });
    await type('20');
    saveButton().click();

    const saved = await expectRequest('PUT', SETTINGS);
    expect(saved.request.body).toMatchObject({ retentionYears: 20, version: 9 });
    expect(saved.request.body).not.toHaveProperty('erasureBlockingMonths');
    saved.flush({ ...FIFTEEN, retentionYears: 20, effectiveRetentionYears: 20, version: 10 });
    await shows('Guardado: la clínica conserva los datos 20 años.');
  });

  it('keeps the period being typed when another block saves the settings', async () => {
    await render(FIFTEEN);

    await type('20');
    fixture.componentInstance.adopt({ ...FIFTEEN, version: 9 });
    await settle();

    expect((root().querySelector('input') as HTMLInputElement).value).toBe('20');
  });
});
