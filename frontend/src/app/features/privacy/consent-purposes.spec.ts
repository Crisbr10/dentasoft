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
import { PurposeDetails } from '../../api/models/purpose-details';
import { ConsentPurposes } from './consent-purposes';

const API = 'https://api.dentasoft.test';
const PURPOSES = `${API}/api/v1/clinic/consent-purposes`;

const ALL_OFFERED: PurposeDetails[] = [
  { purpose: 'APPOINTMENT_REMINDERS', offered: true },
  { purpose: 'SERVICE_NOTICES', offered: true },
  { purpose: 'MARKETING', offered: true },
];

const MARKETING_STOPPED: PurposeDetails[] = [
  { purpose: 'APPOINTMENT_REMINDERS', offered: true },
  { purpose: 'SERVICE_NOTICES', offered: true },
  { purpose: 'MARKETING', offered: false },
];

describe('ConsentPurposes', () => {
  let fixture: ComponentFixture<ConsentPurposes>;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [ConsentPurposes, translocoTesting()],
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

  async function render(purposes: PurposeDetails[]): Promise<void> {
    fixture = TestBed.createComponent(ConsentPurposes);
    fixture.detectChanges();
    (await expectRequest('GET', PURPOSES)).flush(purposes);
    await shows(es.privacy.purposes.MARKETING);
  }

  function row(purpose: string): HTMLElement {
    return root().querySelector(`[data-purpose="${purpose}"]`) as HTMLElement;
  }

  async function dialogButton(selector: string): Promise<HTMLButtonElement> {
    let found: HTMLButtonElement | undefined;
    await vi.waitFor(() => {
      found = [...document.querySelectorAll<HTMLButtonElement>(selector)].at(-1);
      expect(found?.textContent?.trim()).toBeTruthy();
    });
    return found!;
  }

  it('is a block titled by its own heading, with a table whose actions column is named', async () => {
    await render(ALL_OFFERED);

    const section = root().querySelector('section[aria-labelledby]') as HTMLElement;
    const heading = section.querySelector('h3') as HTMLElement;
    expect(heading.id).toBe(section.getAttribute('aria-labelledby'));
    expect(heading.textContent?.trim()).toBe(es.privacy.offered.title);
    const hidden = root().querySelector('th .cdk-visually-hidden');
    expect(hidden?.textContent?.trim()).toBe(es.privacy.offered.actions);
  });

  it('shows every purpose and whether the clinic offers it', async () => {
    await render(MARKETING_STOPPED);

    expect(row('APPOINTMENT_REMINDERS').textContent).toContain(es.privacy.offered.yes);
    expect(row('APPOINTMENT_REMINDERS').querySelector('button')?.textContent).toContain(
      es.privacy.offered.stop,
    );
    expect(row('MARKETING').textContent).toContain(es.privacy.offered.no);
    expect(row('MARKETING').querySelector('button')?.textContent).toContain(
      es.privacy.offered.offer,
    );
  });

  it('stops offering a purpose after explaining that the consents are kept', async () => {
    await render(ALL_OFFERED);

    row('MARKETING').querySelector('button')!.click();
    await dialogButton('.confirm-dialog__confirm');
    const message = document.querySelector('mat-dialog-content')?.textContent ?? '';
    expect(message).toContain('Si dejas de ofrecer «Comunicaciones comerciales»');
    expect(message).toContain('No se borra ningún consentimiento');
    (await dialogButton('.confirm-dialog__confirm')).click();

    const chosen = await expectRequest('PUT', PURPOSES);
    expect(chosen.request.body).toEqual({ purpose: 'MARKETING', offered: false });
    chosen.flush(MARKETING_STOPPED);
    await shows('La clínica ya no ofrece «Comunicaciones comerciales».');
    expect(root().querySelector('[role="status"]')?.textContent).toContain(
      'La clínica ya no ofrece «Comunicaciones comerciales».',
    );
    expect(row('MARKETING').textContent).toContain(es.privacy.offered.no);
  });

  it('offers a purpose again, saying the consents not revoked count again', async () => {
    await render(MARKETING_STOPPED);

    row('MARKETING').querySelector('button')!.click();
    await dialogButton('.confirm-dialog__confirm');
    expect(document.querySelector('mat-dialog-content')?.textContent).toContain(
      'volverán a valer los consentimientos que los pacientes dieron y no revocaron',
    );
    (await dialogButton('.confirm-dialog__confirm')).click();

    const chosen = await expectRequest('PUT', PURPOSES);
    expect(chosen.request.body).toEqual({ purpose: 'MARKETING', offered: true });
    chosen.flush(ALL_OFFERED);
    await shows('La clínica vuelve a ofrecer «Comunicaciones comerciales».');
  });

  it('changes nothing when the confirmation is cancelled', async () => {
    await render(ALL_OFFERED);

    row('MARKETING').querySelector('button')!.click();
    (await dialogButton('.confirm-dialog__cancel')).click();
    await settle();

    expect(http.match((req) => req.method === 'PUT')).toEqual([]);
    expect(row('MARKETING').textContent).toContain(es.privacy.offered.yes);
  });

  it('explains a change made by someone else at the same time', async () => {
    await render(ALL_OFFERED);

    row('MARKETING').querySelector('button')!.click();
    (await dialogButton('.confirm-dialog__confirm')).click();
    (await expectRequest('PUT', PURPOSES)).flush(
      {
        type: 'urn:dentasoft:problem:consent-purpose-conflict',
        title: 'Finalidad cambiada a la vez',
        detail: 'Otra persona ha cambiado esta finalidad al mismo tiempo. Vuelve a guardarla.',
      },
      { status: 409, statusText: 'Conflict' },
    );

    await shows('Otra persona ha cambiado esta finalidad al mismo tiempo.');
  });

  it('offers to try again when the purposes cannot be read', async () => {
    fixture = TestBed.createComponent(ConsentPurposes);
    fixture.detectChanges();
    (await expectRequest('GET', PURPOSES)).flush(null, { status: 500, statusText: 'Error' });

    await shows(es.states.failed);
  });
});
