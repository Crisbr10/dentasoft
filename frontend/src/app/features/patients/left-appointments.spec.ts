import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { LeftAppointments } from './left-appointments';

const API = 'https://api.dentasoft.test';
const ID = '0190a1b2-0000-7000-8000-000000000001';
const PENDING = `${API}/api/v1/clinic/patients/${ID}/pending-appointments`;
const CANCELLATION = `${PENDING}/cancellation`;
const TEXTS = es.patients.left.record;

const FIRST = {
  id: '0190a1b2-0000-7000-8000-0000000000a1',
  version: 2,
  startsAt: '2030-03-04T10:00:00Z',
  endsAt: '2030-03-04T10:30:00Z',
};
const SECOND = { ...FIRST, id: '0190a1b2-0000-7000-8000-0000000000a2', version: 0 };

function pending(...upcoming: (typeof FIRST)[]) {
  return { timeZone: 'Europe/Madrid', upcoming, underWay: [], unclosed: [] };
}

describe('LeftAppointments (M04-T10)', () => {
  let fixture: ComponentFixture<LeftAppointments>;
  let http: HttpTestingController;
  let cancelled: number;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [LeftAppointments, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    cancelled = 0;
    fixture = TestBed.createComponent(LeftAppointments);
    fixture.componentRef.setInput('patientId', ID);
    fixture.componentInstance.cancelled.subscribe(() => cancelled++);
    fixture.detectChanges();
  });

  afterEach(() => {
    TestBed.inject(MatDialog).closeAll();
    http.verify();
  });

  const root = (): HTMLElement => fixture.nativeElement as HTMLElement;

  async function request(url: string): Promise<TestRequest> {
    let found: TestRequest[] = [];
    await vi.waitFor(async () => {
      await fixture.whenStable();
      found = http.match((req) => req.url === url);
      expect(found.length).toBe(1);
    });
    return found[0];
  }

  async function shows(text: string): Promise<void> {
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().textContent).toContain(text);
    });
  }

  const button = (): HTMLButtonElement => root().querySelector('button')!;

  async function answer(selector: string): Promise<void> {
    button().click();
    let found: HTMLButtonElement | undefined;
    await vi.waitFor(() => {
      found = [...document.querySelectorAll<HTMLButtonElement>(selector)].at(-1);
      expect(found?.textContent?.trim()).toBeTruthy();
    });
    found!.click();
    await fixture.whenStable();
  }

  it('cancels the appointments shown, once confirmed', async () => {
    (await request(PENDING)).flush(pending(FIRST));
    await shows('lunes, 4 de marzo de 2030, 11:00');
    expect(root().querySelector('a')?.getAttribute('href')).toBe('/agenda?dia=2030-03-04');

    await answer('.confirm-dialog__confirm');
    const cancellation = await request(CANCELLATION);
    expect(cancellation.request.body).toEqual({ appointments: [{ id: FIRST.id, version: 2 }] });
    expect(cancelled).toBe(0);
    cancellation.flush(null, { status: 204, statusText: 'No Content' });

    await vi.waitFor(() => expect(cancelled).toBe(1));
    await fixture.whenStable();
    expect(root().querySelector('button')).toBeNull();
  });

  it('cancels nothing if the administrator goes back', async () => {
    (await request(PENDING)).flush(pending(FIRST));
    await shows(TEXTS.cancel);

    await answer('.confirm-dialog__cancel');

    http.expectNone(CANCELLATION);
    expect(root().textContent).toContain(TEXTS.cancel);
  });

  it('shows them again when they have changed, and sends the new ones', async () => {
    (await request(PENDING)).flush(pending(FIRST));
    await shows(TEXTS.cancel);
    await answer('.confirm-dialog__confirm');
    (await request(CANCELLATION)).flush(
      { type: 'urn:dentasoft:problem:patient-appointments-changed', status: 409 },
      { status: 409, statusText: 'Conflict' },
    );
    (await request(PENDING)).flush(pending(FIRST, SECOND));
    await shows(TEXTS.changed);
    expect(root().querySelectorAll('li').length).toBe(2);
    expect(cancelled).toBe(0);

    await answer('.confirm-dialog__confirm');
    const again = await request(CANCELLATION);
    expect(again.request.body.appointments.length).toBe(2);
    again.flush(null, { status: 204, statusText: 'No Content' });
    await vi.waitFor(() => expect(cancelled).toBe(1));
  });

  it('keeps the focus when the ones that changed are none now', async () => {
    (await request(PENDING)).flush(pending(FIRST));
    await shows(TEXTS.cancel);
    await answer('.confirm-dialog__confirm');
    (await request(CANCELLATION)).flush(
      { type: 'urn:dentasoft:problem:patient-appointments-changed', status: 409 },
      { status: 409, statusText: 'Conflict' },
    );
    (await request(PENDING)).flush(pending());
    // It may be this screen that cancelled them, in a try whose answer was lost.
    await shows(TEXTS.noneLeft);
    expect(root().textContent).not.toContain(TEXTS.changed);

    expect(document.activeElement).toBe(root());
  });

  it('does not say what is left when it could not read it again', async () => {
    (await request(PENDING)).flush(pending(FIRST));
    await shows(TEXTS.cancel);
    await answer('.confirm-dialog__confirm');
    (await request(CANCELLATION)).flush(
      { type: 'urn:dentasoft:problem:patient-appointments-changed', status: 409 },
      { status: 409, statusText: 'Conflict' },
    );
    (await request(PENDING)).flush(null, { status: 500, statusText: 'Error' });
    await shows(TEXTS.unread);

    expect(root().textContent).not.toContain(TEXTS.noneLeft);
  });

  it('shows why the server refused it', async () => {
    (await request(PENDING)).flush(pending(FIRST));
    await shows(TEXTS.cancel);
    await answer('.confirm-dialog__confirm');
    (await request(CANCELLATION)).flush(
      {
        type: 'urn:dentasoft:problem:patient-status-conflict',
        status: 409,
        detail: 'El paciente ya está activo.',
      },
      { status: 409, statusText: 'Conflict' },
    );

    await shows('El paciente ya está activo.');
    expect(cancelled).toBe(0);
  });

  it('says nothing without appointments, and that it could not read them if it failed', async () => {
    (await request(PENDING)).flush(null, { status: 500, statusText: 'Error' });
    await shows(TEXTS.unread);
    button().click();
    (await request(PENDING)).flush(pending());
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().querySelector('button')).toBeNull();
    });
    expect(root().textContent?.trim()).toBe('');
  });
});
