import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { DeactivatedPatientSummary } from '../../api/models/deactivated-patient-summary';
import { DeactivatedWithAppointments } from './deactivated-with-appointments';

const API = 'https://api.dentasoft.test';
const LIST = `${API}/api/v1/clinic/patients/deactivated-with-appointments`;
const COUNT = `${LIST}/count`;
const TEXTS = es.patients.left;

// Invented data only.
const LUIS: DeactivatedPatientSummary = {
  id: '0190a1b2-0000-7000-8000-000000000002',
  recordNumber: 13,
  givenName: 'Luis',
  familyName: 'Inventado',
  upcomingAppointments: 2,
};

function page(content: DeactivatedPatientSummary[], totalElements = content.length, number = 0) {
  const totalPages = Math.ceil(totalElements / 10);
  return { content, page: { number, size: 10, totalElements, totalPages } };
}

describe('DeactivatedWithAppointments (M04-T10)', () => {
  let fixture: ComponentFixture<DeactivatedWithAppointments>;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [DeactivatedWithAppointments, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(DeactivatedWithAppointments);
    fixture.detectChanges();
  });

  afterEach(() => http.verify());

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

  const button = (text: string): HTMLButtonElement =>
    [...root().querySelectorAll('button')].find((each) => each.textContent?.trim() === text)!;

  async function counted(total: number): Promise<void> {
    (await request(COUNT)).flush({ total });
    await shows(TEXTS.show);
  }

  it('asks only for the number until the administrator opens the list', async () => {
    await counted(3);

    expect(root().textContent).toContain('Hay 3 pacientes dados de baja');
    expect(button(TEXTS.show).getAttribute('aria-expanded')).toBe('false');
    http.expectNone(LIST);

    button(TEXTS.show).click();
    const list = await request(LIST);
    expect(list.request.params.get('page')).toBe('0');
    list.flush(page([LUIS]));
    await shows('Inventado, Luis');

    expect(button(TEXTS.show).getAttribute('aria-expanded')).toBe('true');
    expect(root().querySelector('li')?.textContent).toContain('2 citas futuras');
    expect(root().querySelector('li a')?.getAttribute('href')).toBe(`/pacientes/${LUIS.id}`);
    // What was counted earlier follows the list.
    expect(root().textContent).toContain(TEXTS.one);
  });

  it('says nothing when there is nobody', async () => {
    (await request(COUNT)).flush({ total: 0 });
    await fixture.whenStable();

    expect(root().textContent?.trim()).toBe('');
    expect(root().querySelector('button')).toBeNull();
  });

  it('keeps no names once closed, not even those that arrive later', async () => {
    await counted(1);
    button(TEXTS.show).click();
    const late = await request(LIST);
    button(TEXTS.show).click();
    late.flush(page([LUIS]));
    await fixture.whenStable();

    expect(root().textContent).not.toContain('Inventado');
    expect(button(TEXTS.show).getAttribute('aria-expanded')).toBe('false');
  });

  it('keeps its button, which has the focus, when nobody is left', async () => {
    await counted(1);
    button(TEXTS.show).focus();
    button(TEXTS.show).click();
    (await request(LIST)).flush(page([]));
    await shows(TEXTS.none);

    button(TEXTS.show).click();
    await fixture.whenStable();

    expect(document.activeElement).toBe(button(TEXTS.show));
  });

  it('goes to the last page when the one asked for no longer exists', async () => {
    await counted(11);
    button(TEXTS.show).click();
    (await request(LIST)).flush(page([LUIS], 11));
    await shows('Inventado, Luis');

    root().querySelector<HTMLButtonElement>('.mat-mdc-paginator-navigation-next')!.click();
    const second = await request(LIST);
    expect(second.request.params.get('page')).toBe('1');
    second.flush(page([], 10, 1));
    const first = await request(LIST);
    expect(first.request.params.get('page')).toBe('0');
    first.flush(page([{ ...LUIS, familyName: 'Restante' }], 10));

    await shows('Restante, Luis');
  });

  it('says that the count or the list failed, and tries again', async () => {
    (await request(COUNT)).flush(null, { status: 500, statusText: 'Error' });
    await shows(TEXTS.countFailed);
    button(es.patients.list.retry).click();
    await counted(1);
    expect(root().textContent).not.toContain(TEXTS.countFailed);

    button(TEXTS.show).click();
    (await request(LIST)).flush(null, { status: 500, statusText: 'Error' });
    await shows(TEXTS.listFailed);
    button(es.patients.list.retry).click();
    (await request(LIST)).flush(page([LUIS]));
    await shows('Inventado, Luis');
  });
});
