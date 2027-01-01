import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { AuditLogEntry } from '../../api/models/audit-log-entry';
import { ClinicUserDetails } from '../../api/models/clinic-user-details';
import { AUDIT_LOG_PAGE_SIZE, AuditLogHome, EXPORT_FILE_NAME } from './audit-log-home';

const API = 'https://api.dentasoft.test';
const LOG = `${API}/api/v1/clinic/audit-log`;
const EXPORT = `${LOG}/export`;
const USERS = `${API}/api/v1/clinic/users`;

const BY_SYSTEM: AuditLogEntry = {
  id: 'e-1',
  occurredAt: '2026-11-28T09:30:00Z',
  actorType: 'SYSTEM',
  action: 'CREATE',
  entityType: 'CLINIC',
  entityId: 'c-1',
  outcome: 'SUCCESS',
};
const BY_ANA: AuditLogEntry = {
  id: 'e-2',
  occurredAt: '2026-11-28T09:00:00Z',
  actorType: 'USER',
  actorId: 'kc-ana',
  actorName: 'Ana Prueba',
  actorEmail: 'ana@clinica-norte.test',
  action: 'UPDATE',
  entityType: 'LOCATION',
  entityId: 'l-1',
  outcome: 'SUCCESS',
};
/** Someone the backend could not name: Keycloak did not answer, or the clinic does not know them. */
const UNNAMED: AuditLogEntry = {
  id: 'e-3',
  occurredAt: '2026-11-28T08:00:00Z',
  actorType: 'USER',
  actorId: 'kc-unknown',
  action: 'READ',
  entityType: 'AUDIT_LOG',
  entityId: 'c-1',
  outcome: 'DENIED',
};

function member(id: string, firstName: string, extra: Partial<ClinicUserDetails> = {}) {
  return {
    id: `m-${id}`,
    userId: `kc-${id}`,
    roles: ['ODONTOLOGO'],
    active: true,
    invitationPending: false,
    version: 0,
    profile: { email: `${id}@clinica-norte.test`, firstName, lastName: 'Prueba' },
    ...extra,
  } satisfies ClinicUserDetails;
}

function page<T>(content: T[], number = 0, totalElements = content.length, size = 50) {
  return {
    content,
    page: { number, size, totalElements, totalPages: Math.ceil(totalElements / size) },
  };
}

/** Midnight, local time, of a calendar day, as the API receives it. */
function localMidnight(year: number, month: number, day: number): string {
  return new Date(year, month - 1, day).toISOString();
}

describe('AuditLogHome', () => {
  let fixture: ComponentFixture<AuditLogHome>;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [AuditLogHome, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    http.verify();
    vi.restoreAllMocks();
  });

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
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

  async function settled(): Promise<void> {
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().textContent).not.toContain(es.auditLog.list.loading);
    });
  }

  /** Renders the screen with the first page of the log and the clinic's users. */
  async function show(
    entries: AuditLogEntry[],
    users: ClinicUserDetails[] = [member('ana', 'Ana')],
    total = entries.length,
  ): Promise<TestRequest> {
    fixture = TestBed.createComponent(AuditLogHome);
    fixture.detectChanges();
    const list = await expectRequest('GET', LOG);
    list.flush(page(entries, 0, total));
    (await expectRequest('GET', USERS)).flush(page(users, 0, users.length, 100));
    await settled();
    return list;
  }

  function row(id: string): HTMLElement {
    return root().querySelector(`[data-entry="${id}"]`) as HTMLElement;
  }

  function button(text: string): HTMLButtonElement {
    const found = [...root().querySelectorAll('button')].find((b) => b.textContent?.includes(text));
    expect(found).toBeDefined();
    return found as HTMLButtonElement;
  }

  function input(name: string): HTMLInputElement {
    return root().querySelector(`input[name="${name}"]`) as HTMLInputElement;
  }

  function type(name: string, value: string): void {
    const field = input(name);
    field.value = value;
    field.dispatchEvent(new Event('input'));
  }

  async function choose(name: string, label: string): Promise<void> {
    const trigger = root().querySelector(
      `mat-select[name="${name}"] .mat-mdc-select-trigger`,
    ) as HTMLElement;
    trigger.click();
    await fixture.whenStable();
    const option = [...document.querySelectorAll('mat-option')].find(
      (o) => o.textContent?.trim() === label,
    ) as HTMLElement;
    expect(option).toBeDefined();
    option.click();
    await fixture.whenStable();
  }

  function submit(): void {
    button(es.auditLog.filters.apply).click();
  }

  it('reads the log newest first up to a fixed end, and names who acted', async () => {
    const before = Date.now();
    const list = await show([BY_SYSTEM, BY_ANA, UNNAMED]);

    const params = list.request.params;
    expect(params.get('size')).toBe(String(AUDIT_LOG_PAGE_SIZE));
    expect(params.get('page')).toBe('0');
    expect(params.has('sort')).toBe(false);
    expect(params.has('from')).toBe(false);
    const to = Date.parse(params.get('to') ?? '');
    expect(to).toBeGreaterThanOrEqual(before);
    expect(to).toBeLessThanOrEqual(Date.now());

    expect(row('e-1').textContent).toContain(es.auditLog.actor.SYSTEM);
    expect(row('e-1').textContent).toContain(es.auditLog.actions.CREATE);
    expect(row('e-1').textContent).toContain(es.auditLog.entityTypes.CLINIC);
    expect(row('e-2').textContent).toContain('Ana Prueba');
    expect(row('e-2').textContent).toContain('ana@clinica-norte.test');
    expect(row('e-2').textContent).not.toContain('kc-ana');
    expect(row('e-3').textContent).toContain(es.auditLog.actor.nameUnavailable);
    expect(row('e-3').textContent).toContain('kc-unknown');
    expect(row('e-3').textContent).toContain(es.auditLog.outcomes.DENIED);
    expect(row('e-2').querySelector('time')?.getAttribute('datetime')).toBe(BY_ANA.occurredAt);
    expect(root().textContent).toContain(Intl.DateTimeFormat().resolvedOptions().timeZone);
  });

  it('pages with the same end, so the consultations it records do not shift the entries', async () => {
    const first = await show([BY_SYSTEM], undefined, 120);
    const to = first.request.params.get('to');

    (root().querySelector('.mat-mdc-paginator-navigation-next') as HTMLButtonElement).click();
    const second = await expectRequest('GET', LOG);

    expect(second.request.params.get('page')).toBe('1');
    expect(second.request.params.get('to')).toBe(to);
    second.flush(page([BY_ANA], 1, 120));
    await settled();
    expect(row('e-2')).not.toBeNull();
  });

  it('filters by user, action, kind of record and local calendar days', async () => {
    await show([BY_SYSTEM], [member('ana', 'Ana'), member('luis', 'Luis')]);
    await choose('actorId', 'Luis Prueba');
    await choose('action', es.auditLog.actions.UPDATE);
    await choose('entityType', es.auditLog.entityTypes.LOCATION);
    type('from', '10/01/2026');
    type('to', '12/01/2026');

    submit();
    const filtered = await expectRequest('GET', LOG);

    const params = filtered.request.params;
    expect(params.get('actorId')).toBe('kc-luis');
    expect(params.get('action')).toBe('UPDATE');
    expect(params.get('entityType')).toBe('LOCATION');
    expect(params.get('from')).toBe(localMidnight(2026, 1, 10));
    // The whole last day: up to the next midnight.
    expect(params.get('to')).toBe(localMidnight(2026, 1, 13));
    expect(params.get('page')).toBe('0');
    filtered.flush(page([BY_ANA]));
    await settled();
  });

  it('offers every kind of record in the filter, with its text', async () => {
    await show([BY_SYSTEM]);

    const trigger = root().querySelector(
      'mat-select[name="entityType"] .mat-mdc-select-trigger',
    ) as HTMLElement;
    trigger.click();
    await fixture.whenStable();
    const offered = [...document.querySelectorAll('mat-option')].map((o) => o.textContent?.trim());

    expect(offered.sort()).toEqual(
      [es.auditLog.filters.anyEntity, ...Object.values(es.auditLog.entityTypes)].sort(),
    );
  });

  it('never asks beyond now, even for a day still to come', async () => {
    await show([]);
    type('to', '31/12/2999');
    const before = Date.now();

    submit();
    const filtered = await expectRequest('GET', LOG);

    expect(Date.parse(filtered.request.params.get('to') ?? '')).toBeLessThanOrEqual(Date.now());
    expect(Date.parse(filtered.request.params.get('to') ?? '')).toBeGreaterThanOrEqual(before);
    filtered.flush(page([]));
    await settled();
    expect(root().textContent).toContain(es.auditLog.list.empty);
  });

  it('refuses a period that ends before it begins without asking the backend', async () => {
    await show([BY_SYSTEM]);
    type('from', '10/02/2026');
    type('to', '01/02/2026');

    submit();
    await fixture.whenStable();

    expect(http.match(LOG).length).toBe(0);
    expect(root().textContent).toContain(es.auditLog.filters.periodError);
    expect(input('from').getAttribute('aria-invalid')).toBe('true');
    expect(input('from').getAttribute('aria-describedby')).toContain('audit-log-period-error');
  });

  // #234: a native date field read the day in the browser's language, and corrected a day that
  // does not exist instead of refusing it.
  it.each(['from', 'to'])(
    'refuses a %s day that does not exist without asking the backend',
    async (name) => {
      await show([BY_SYSTEM]);
      type(name, '31/02/2026');

      submit();
      await fixture.whenStable();
      fixture.detectChanges();

      expect(http.match(LOG).length).toBe(0);
      expect(input(name).value).toBe('31/02/2026');
      expect(input(name).getAttribute('aria-invalid')).toBe('true');
      expect(root().textContent).toContain(es.forms.errors.date);
    },
  );

  it('reads 03/04/2026 as 3 April with the browser in English', async () => {
    vi.spyOn(navigator, 'language', 'get').mockReturnValue('en-US');
    vi.spyOn(navigator, 'languages', 'get').mockReturnValue(['en-US', 'en']);
    await show([BY_SYSTEM]);
    type('from', '03/04/2026');

    submit();
    const filtered = await expectRequest('GET', LOG);

    expect(filtered.request.params.get('from')).toBe(localMidnight(2026, 4, 3));
    filtered.flush(page([]));
    await settled();
  });

  it('clears the filters back to the whole log', async () => {
    await show([BY_SYSTEM]);
    type('from', '10/02/2026');
    submit();
    (await expectRequest('GET', LOG)).flush(page([]));
    await settled();

    button(es.auditLog.filters.clear).click();
    const cleared = await expectRequest('GET', LOG);

    expect(cleared.request.params.has('from')).toBe(false);
    cleared.flush(page([BY_SYSTEM]));
    await settled();
    expect(input('from').value).toBe('');
  });

  it('offers only the users who accepted the invitation', async () => {
    await show(
      [BY_SYSTEM],
      [
        member('ana', 'Ana'),
        member('nueva', 'Nueva', { invitationPending: true }),
        member('eva', 'Eva', { active: false }),
      ],
    );
    (
      root().querySelector('mat-select[name="actorId"] .mat-mdc-select-trigger') as HTMLElement
    ).click();
    await fixture.whenStable();

    const options = [...document.querySelectorAll('mat-option')].map((o) => o.textContent?.trim());
    expect(options).toEqual([es.auditLog.filters.anyUser, 'Ana Prueba', 'Eva Prueba']);
  });

  it('still filters by the rest when the users cannot be read', async () => {
    fixture = TestBed.createComponent(AuditLogHome);
    fixture.detectChanges();
    (await expectRequest('GET', LOG)).flush(page([BY_SYSTEM]));
    (await expectRequest('GET', USERS)).flush(null, { status: 503, statusText: 'Unavailable' });
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().textContent).toContain(es.auditLog.filters.usersError);
    });
    expect(row('e-1')).not.toBeNull();
  });

  it('offers to try again when the log cannot be read', async () => {
    fixture = TestBed.createComponent(AuditLogHome);
    fixture.detectChanges();
    (await expectRequest('GET', LOG)).flush(null, { status: 500, statusText: 'Error' });
    (await expectRequest('GET', USERS)).flush(page([]));
    await settled();
    expect(root().textContent).toContain(es.auditLog.list.loadError);

    button(es.auditLog.list.retry).click();
    (await expectRequest('GET', LOG)).flush(page([BY_SYSTEM]));
    await settled();

    expect(row('e-1')).not.toBeNull();
  });

  it('exports with the filters shown and hands the file to the browser', async () => {
    const createObjectURL = vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:csv');
    vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => undefined);
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
      this: HTMLAnchorElement,
    ) {
      expect(this.download).toBe(EXPORT_FILE_NAME);
      expect(this.href).toBe('blob:csv');
    });
    await show([BY_SYSTEM]);
    await choose('action', es.auditLog.actions.READ);
    submit();
    const filtered = await expectRequest('GET', LOG);
    filtered.flush(page([UNNAMED]));
    await settled();

    button(es.auditLog.export.button).click();
    const exported = await expectRequest('GET', EXPORT);

    expect(exported.request.params.get('action')).toBe('READ');
    expect(exported.request.params.get('to')).toBe(filtered.request.params.get('to'));
    expect(exported.request.params.has('page')).toBe(false);
    exported.flush(new Blob(['﻿Fecha (UTC);…'], { type: 'text/csv' }));
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().textContent).toContain(es.auditLog.export.done);
    });
    expect(createObjectURL).toHaveBeenCalledOnce();
    expect(click).toHaveBeenCalledOnce();
  });

  it('shows why the backend refused the export', async () => {
    await show([BY_SYSTEM]);

    button(es.auditLog.export.button).click();
    const exported = await expectRequest('GET', EXPORT);
    const problem = {
      title: 'Demasiadas entradas',
      detail: 'La exportación admite como mucho 10.000 entradas. Acota el periodo o añade filtros.',
    };
    exported.flush(new Blob([JSON.stringify(problem)], { type: 'application/problem+json' }), {
      status: 400,
      statusText: 'Bad Request',
    });

    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().querySelector('[role="alert"]')?.textContent).toContain(problem.detail);
    });
    expect(button(es.auditLog.export.button).disabled).toBe(false);
  });
});
