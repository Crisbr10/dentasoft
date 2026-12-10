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
import { VERSION_CONFLICT } from '../../shared/forms/save-failure';
import { MedicalHistoryForm } from './medical-history-form';

const API = 'https://api.dentasoft.test';
const URL = `${API}/api/v1/clinic/patients/p-1/medical-history`;

describe('MedicalHistoryForm', () => {
  let fixture: ComponentFixture<MedicalHistoryForm>;
  let http: HttpTestingController;
  let changes: number;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [MedicalHistoryForm, translocoTesting()],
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

  async function render(history: object | null): Promise<void> {
    fixture = TestBed.createComponent(MedicalHistoryForm);
    fixture.componentRef.setInput('patientId', 'p-1');
    fixture.componentRef.setInput('history', history);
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

  function field(name: string): HTMLTextAreaElement {
    return root().querySelector(`[formcontrolname="${name}"]`) as HTMLTextAreaElement;
  }

  function type(name: string, value: string): void {
    field(name).value = value;
    field(name).dispatchEvent(new Event('input'));
  }

  function submit(): void {
    (root().querySelector('button[type="submit"]') as HTMLButtonElement).click();
  }

  async function expectRequest(): Promise<TestRequest> {
    let found: TestRequest[] = [];
    await vi.waitFor(async () => {
      await fixture.whenStable();
      found = http.match((req) => req.method === 'PUT' && req.url === URL);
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

  describe('layout', () => {
    it('gives each text the whole row of the 12-column grid, without a page of its own', async () => {
      await render(null);

      for (const name of ['conditions', 'medications', 'notes']) {
        expect(field(name).closest('[data-span]')?.getAttribute('data-span'), name).toBe('full');
        expect(field(name).closest('app-form-grid'), name).not.toBeNull();
      }
      // Its width is the one of the page it is embedded in.
      expect(root().querySelector('app-page')).toBeNull();
    });

    it('is named by its title and ends with the action bar holding only Save', async () => {
      await render(null);

      const form = root().querySelector('form') as HTMLFormElement;
      const title = root().querySelector(`#${form.getAttribute('aria-labelledby')}`);
      expect(title?.textContent?.trim()).toBe(es.patients.clinical.history.title);
      const bar = form.lastElementChild as HTMLElement;
      expect(bar.tagName.toLowerCase()).toBe('app-action-bar');
      const buttons = [...bar.querySelectorAll('button')];
      expect(buttons.map((button) => button.textContent?.trim())).toEqual([
        es.patients.clinical.history.save,
      ]);
      expect(buttons[0].type).toBe('submit');
    });

    it('confirms the save in a status region that is in the page from the start', async () => {
      await render(null);
      const status = () => root().querySelector('app-alert [role="status"]') as HTMLElement;
      expect(status()).not.toBeNull();
      // Empty, so app-alert draws no box until there is something to confirm.
      expect(status().matches(':empty')).toBe(true);

      type('conditions', 'Hipertensión');
      submit();
      (await expectRequest()).flush({ conditions: 'Hipertensión', version: 0 });

      await shows(es.patients.clinical.history.saved);
      expect(status().textContent).toContain(es.patients.clinical.history.saved);
    });

    it('shows a version conflict as an alert, announced at once', async () => {
      await render({ conditions: 'Diabetes', version: 4 });
      type('notes', 'Nota nueva');
      submit();
      (await expectRequest()).flush(
        { type: VERSION_CONFLICT, title: 'Datos modificados por otra persona', status: 409 },
        { status: 409, statusText: 'Conflict' },
      );
      await shows(es.patients.conflict.title);

      const notice = root().querySelector('app-version-conflict-notice') as HTMLElement;
      expect(notice.querySelector('[role="alert"]')?.textContent).toContain(
        es.patients.conflict.title,
      );
      expect(notice.querySelector('[role="status"]')).toBeNull();
    });
  });

  it('labels every text and saves the first history without a version', async () => {
    await render(null);
    for (const name of ['conditions', 'medications', 'notes']) {
      expect(field(name).labels?.length).toBeGreaterThan(0);
    }

    type('conditions', ' Hipertensión ');
    submit();
    const request = await expectRequest();
    expect(request.request.body).toEqual({ conditions: 'Hipertensión' });
    request.flush({ conditions: 'Hipertensión', version: 0 });

    await shows(es.patients.clinical.history.saved);
    expect(changes).toBe(1);
  });

  it('saves with the version read', async () => {
    await render({ conditions: 'Diabetes', version: 4 });
    expect(field('conditions').value).toBe('Diabetes');

    type('medications', 'Metformina');
    submit();
    const request = await expectRequest();
    expect(request.request.body).toEqual({
      conditions: 'Diabetes',
      medications: 'Metformina',
      version: 4,
    });
    request.flush({ version: 5 });
    await settle();
  });

  it('never overwrites what the user is typing with refreshed data', async () => {
    await render({ conditions: 'Diabetes', version: 4 });
    type('notes', 'Escrito a medias');

    fixture.componentRef.setInput('history', { conditions: 'Otra cosa', version: 5 });
    await settle();

    expect(field('notes').value).toBe('Escrito a medias');
    expect(field('conditions').value).toBe('Diabetes');
  });

  it('keeps the text after a conflict, and loads the current one only if the user agrees', async () => {
    await render({ conditions: 'Diabetes', version: 4 });
    type('notes', 'Nota nueva');
    submit();
    (await expectRequest()).flush(
      { type: VERSION_CONFLICT, title: 'Datos modificados por otra persona', status: 409 },
      { status: 409, statusText: 'Conflict' },
    );
    await shows(es.patients.conflict.title);
    expect(field('notes').value).toBe('Nota nueva');

    const reload = [...root().querySelectorAll<HTMLButtonElement>('button')].find(
      (found) => found.textContent?.trim() === es.patients.conflict.reload,
    )!;
    reload.click();
    let confirmButton: HTMLButtonElement | undefined;
    await vi.waitFor(() => {
      confirmButton = [
        ...document.querySelectorAll<HTMLButtonElement>('.confirm-dialog__confirm'),
      ].at(-1);
      expect(confirmButton?.textContent?.trim()).toBeTruthy();
    });
    confirmButton!.click();
    await vi.waitFor(() => expect(changes).toBe(1));

    fixture.componentRef.setInput('history', { conditions: 'Diabetes tipo 2', version: 5 });
    await settle();
    expect(field('conditions').value).toBe('Diabetes tipo 2');
    expect(field('notes').value).toBe('');
    expect(root().querySelector('app-version-conflict-notice')).toBeNull();
  });
});
