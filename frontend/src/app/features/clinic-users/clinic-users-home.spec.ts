import { HttpRequest, provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { provideRouter } from '@angular/router';
import { Session } from '../../core/auth/session';

import { expectCorrected, expectRefused } from '../../../testing/form-actions';
import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { ClinicUserDetails } from '../../api/models/clinic-user-details';
import { ClinicUsersHome } from './clinic-users-home';

const API = 'https://api.dentasoft.test';
const USERS = `${API}/api/v1/clinic/users`;
const PRACTITIONERS = `${API}/api/v1/clinic/practitioner-roles`;

/** The signed-in clinic administrator. */
const ME: ClinicUserDetails = {
  id: 'm-1',
  userId: 'kc-admin',
  roles: ['ADMIN_CLINICA'],
  active: true,
  invitationPending: false,
  version: 0,
  profile: { email: 'admin@clinica-norte.test', firstName: 'Ana', lastName: 'Pérez' },
};
const LUIS: ClinicUserDetails = {
  id: 'm-2',
  userId: 'kc-luis',
  roles: ['RECEPCION'],
  active: true,
  invitationPending: false,
  version: 4,
  profile: { email: 'luis@clinica-norte.test', firstName: 'Luis', lastName: 'Martín' },
};
/** Invited, not accepted yet: no names. */
const PENDING: ClinicUserDetails = {
  id: 'm-3',
  userId: 'kc-pending',
  roles: ['HIGIENISTA'],
  active: true,
  invitationPending: true,
  version: 0,
  profile: { email: 'nueva@clinica-norte.test' },
};
const FORMER: ClinicUserDetails = {
  id: 'm-4',
  userId: 'kc-former',
  roles: ['FACTURACION'],
  active: false,
  invitationPending: false,
  version: 2,
  profile: { email: 'antes@clinica-norte.test', firstName: 'Eva', lastName: 'Ruiz' },
};

function page(content: object[], number = 0, totalElements = content.length) {
  return {
    content,
    page: { number, size: 20, totalElements, totalPages: Math.ceil(totalElements / 20) },
  };
}

function problem(status: number, detail: string, errors?: { field: string; message: string }[]) {
  return [
    { title: 'No se puede hacer', detail, errors },
    { status, statusText: 'Error' },
  ] as const;
}

/** The same, as the endpoints with no body receive it: the client reads their answer as text. */
function textProblem(
  status: number,
  detail: string,
  errors?: { field: string; message: string }[],
) {
  const [body, opts] = problem(status, detail, errors);
  return [JSON.stringify(body), opts] as const;
}

describe('ClinicUsersHome', () => {
  let fixture: ComponentFixture<ClinicUsersHome>;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [ClinicUsersHome, MatIconTestingModule, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideRouter([]),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        { provide: Session, useValue: { userId: signal(ME.userId) } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(ClinicUsersHome);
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

  async function show(content: ClinicUserDetails[], total = content.length): Promise<void> {
    fixture.detectChanges();
    (await expectRequest('GET', USERS)).flush(page(content, 0, total));
    await vi.waitFor(async () => {
      await settle();
      expect(root().textContent).not.toContain(es.clinicUsers.list.loading);
    });
  }

  function row(id: string): HTMLElement {
    return root().querySelector(`[data-user="${id}"]`) as HTMLElement;
  }

  function button(scope: ParentNode, text: string): HTMLButtonElement | undefined {
    return [...scope.querySelectorAll('button')].find(
      (candidate) => candidate.textContent?.trim() === text,
    );
  }

  function click(scope: ParentNode, text: string): void {
    const found = button(scope, text);
    if (!found) {
      throw new Error(`No button ${text}`);
    }
    found.click();
  }

  async function dialogButton(selector: string): Promise<HTMLButtonElement> {
    let found: HTMLButtonElement | undefined;
    await vi.waitFor(() => {
      found = [...document.querySelectorAll<HTMLButtonElement>(selector)].at(-1);
      expect(found?.textContent?.trim()).toBeTruthy();
    });
    return found as HTMLButtonElement;
  }

  function outcome(): HTMLElement {
    return root().querySelector('.clinic-users__outcome') as HTMLElement;
  }

  /** Chooses a role in the select of a row (a Material overlay outside the component). */
  async function chooseRole(id: string, role: string): Promise<void> {
    (row(id).querySelector('.mat-mdc-select-trigger') as HTMLElement).click();
    await settle();
    let option: HTMLElement | undefined;
    await vi.waitFor(() => {
      option = [...document.querySelectorAll<HTMLElement>('mat-option')].find(
        (candidate) => candidate.textContent?.trim() === role,
      );
      expect(option).toBeTruthy();
    });
    option?.click();
    await settle();
    // A multiple select stays open after a choice: Escape closes it, as a user would.
    row(id)
      .querySelector('mat-select')
      ?.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', keyCode: 27, bubbles: true }));
    await settle();
  }

  describe('list', () => {
    it('asks for the first page in the backend order and shows each person with their access', async () => {
      fixture.detectChanges();
      const request = await expectRequest('GET', USERS);

      expect(request.request.params.get('page')).toBe('0');
      expect(request.request.params.get('size')).toBe('20');
      expect(request.request.params.has('sort')).toBe(false);
      request.flush(page([ME, LUIS, PENDING, FORMER]));
      await vi.waitFor(async () => {
        await settle();
        expect(row('m-2')).not.toBeNull();
      });

      const region = root().querySelector('[role="region"]') as HTMLElement;
      expect(region.getAttribute('tabindex')).toBe('0');
      expect(document.getElementById(region.getAttribute('aria-labelledby') ?? '')?.tagName).toBe(
        'CAPTION',
      );
      expect(row('m-2').querySelector('th')?.textContent?.trim()).toBe('Luis Martín');
      expect(row('m-2').textContent).toContain('luis@clinica-norte.test');
      expect(row('m-2').textContent).toContain(es.roles.RECEPCION);
      expect(row('m-2').textContent).toContain(es.clinicUsers.status.ACTIVE);
      // Until the person accepts, the backend has no name: the email stands for it.
      expect(row('m-3').querySelector('th')?.textContent?.trim()).toBe('nueva@clinica-norte.test');
      expect(row('m-3').textContent).toContain(es.clinicUsers.status.PENDING);
      expect(row('m-4').textContent).toContain(es.clinicUsers.status.INACTIVE);
    });

    it('shows every role of a person, separated by commas', async () => {
      fixture.detectChanges();
      const owner: ClinicUserDetails = { ...LUIS, roles: ['ADMIN_CLINICA', 'ODONTOLOGO'] };
      (await expectRequest('GET', USERS)).flush(page([ME, owner]));
      await vi.waitFor(async () => {
        await settle();
        expect(row('m-2')).not.toBeNull();
      });

      // As the page reads: the browser, like Playwright, collapses the whitespace between nodes.
      const roles = row('m-2').querySelector(`td[data-label="${es.clinicUsers.list.roles}"]`);
      expect(roles?.textContent?.replace(/\s+/g, ' ')).toContain(
        `${es.roles.ADMIN_CLINICA}, ${es.roles.ODONTOLOGO}`,
      );
    });

    it('goes to the next page', async () => {
      await show([ME], 25);

      (root().querySelector('.mat-mdc-paginator-navigation-next') as HTMLButtonElement).click();
      const request = await expectRequest('GET', USERS);

      expect(request.request.params.get('page')).toBe('1');
      expect(request.request.params.has('sort')).toBe(false);
      request.flush(page([LUIS], 1, 25));
      await vi.waitFor(async () => {
        await settle();
        expect(row('m-2')).not.toBeNull();
      });
      expect(row('m-1')).toBeNull();
      expect(root().textContent).toContain('21–25 de 25');
    });

    it('says when the list could not be read and tries again', async () => {
      fixture.detectChanges();
      (await expectRequest('GET', USERS)).flush(null, { status: 500, statusText: 'Error' });
      await vi.waitFor(async () => {
        await settle();
        expect(root().textContent).toContain(es.clinicUsers.list.loadError);
      });

      click(root(), es.clinicUsers.list.retry);
      (await expectRequest('GET', USERS)).flush(page([ME]));
      await vi.waitFor(async () => {
        await settle();
        expect(row('m-1')).not.toBeNull();
      });
      expect(root().textContent).not.toContain(es.clinicUsers.list.loadError);
    });

    it('says when there is nobody to show', async () => {
      await show([]);

      expect(root().textContent).toContain(es.clinicUsers.list.empty);
    });
  });

  describe('invitation', () => {
    function form(): HTMLElement {
      return root().querySelector('app-invite-user-form') as HTMLElement;
    }

    function input(name: string): HTMLInputElement {
      return form().querySelector(`[formcontrolname="${name}"]`) as HTMLInputElement;
    }

    async function type(name: string, value: string): Promise<void> {
      input(name).value = value;
      input(name).dispatchEvent(new Event('input'));
      await settle();
    }

    function roleOption(label: string): HTMLElement {
      return [...form().querySelectorAll<HTMLElement>('mat-list-option')].find((candidate) =>
        candidate.textContent?.includes(label),
      ) as HTMLElement;
    }

    function selected(label: string): boolean {
      return roleOption(label).getAttribute('aria-selected') === 'true';
    }

    async function chooseInvitedRole(label: string): Promise<void> {
      roleOption(label).click();
      await settle();
    }

    async function send(): Promise<void> {
      (form().querySelector('.form-actions__save') as HTMLButtonElement).click();
      await settle();
    }

    async function fill(): Promise<void> {
      await type('email', 'odontologa@clinica-norte.test');
      await type('firstName', 'Marta');
      await type('lastName', 'López Sanz');
      await chooseInvitedRole(es.roles.ODONTOLOGO);
    }

    /**
     * After inviting who treats patients: the list again, and everything needed to know whether
     * they have a practitioner record. `inactive` is null when that fails.
     */
    async function answerLookup(
      users: ClinicUserDetails[],
      inactive: object[] | null = [],
    ): Promise<void> {
      const records = (status: string) => (req: HttpRequest<unknown>) =>
        req.url === PRACTITIONERS && req.params.get('status') === status;
      await vi.waitFor(async () => {
        await settle();
        const lists = http.match((req) => req.method === 'GET' && req.url === USERS);
        expect(lists).toHaveLength(2);
        lists.forEach((list) => list.flush(page(users)));
      });
      const last = http.expectOne(records('INACTIVE'));
      http.expectOne(records('ACTIVE')).flush(page([]));
      if (inactive) {
        last.flush(page(inactive));
      } else {
        last.flush(null, { status: 500, statusText: 'Error' });
      }
    }

    it('offers the five roles, any number of them, and labels its button', async () => {
      await show([ME]);

      expect(form().querySelectorAll('mat-list-option')).toHaveLength(5);
      expect(form().querySelector('mat-selection-list')?.getAttribute('aria-multiselectable')).toBe(
        'true',
      );
      expect(form().querySelector('legend')?.textContent?.trim()).toBe(es.clinicUsers.invite.roles);
      expect(form().querySelector('.form-actions__save')?.textContent?.trim()).toBe(
        es.clinicUsers.invite.send,
      );
      expect(input('email').getAttribute('autocomplete')).toBe('off');
      expect(input('email').getAttribute('autocapitalize')).toBe('none');
    });

    it('invites an odontologist, reloads the list and announces it (S3, clinic part)', async () => {
      await show([ME]);
      await fill();

      await send();
      const request = await expectRequest('POST', `${USERS}/invitations`);

      expect(request.request.body).toEqual({
        email: 'odontologa@clinica-norte.test',
        firstName: 'Marta',
        lastName: 'López Sanz',
        roles: ['ODONTOLOGO'],
      });
      request.flush('', { status: 202, statusText: 'Accepted' });
      const marta: ClinicUserDetails = {
        ...PENDING,
        id: 'm-5',
        roles: ['ODONTOLOGO'],
        profile: { email: 'odontologa@clinica-norte.test' },
      };
      await answerLookup([ME, marta]);
      await vi.waitFor(async () => {
        await settle();
        expect(row('m-5')).not.toBeNull();
      });

      expect(row('m-5').textContent).toContain(es.roles.ODONTOLOGO);
      expect(row('m-5').textContent).toContain(es.clinicUsers.status.PENDING);
      expect(form().querySelector('.alert--success')?.textContent).toContain(
        'Invitación enviada a odontologa@clinica-norte.test.',
      );
      const link = form().querySelector('.alert--info a');
      expect(link?.textContent?.trim()).toBe(es.clinicUsers.invite.createRecord);
      expect(link?.getAttribute('href')).toBe(
        `/configuracion/profesionales?usuario=${marta.userId}`,
      );
      expect(input('email').value).toBe('');
      expect(selected(es.roles.ODONTOLOGO)).toBe(false);
    });

    it('does not send an invalid email, and shows its error once left', async () => {
      await show([ME]);
      await fill();
      await type('email', 'no-es-un-email');
      input('email').dispatchEvent(new Event('blur'));
      await settle();

      expect(form().textContent).toContain(es.forms.errors.email);
      await expectRefused(form(), settle);
      expect(http.match((req) => req.url.endsWith('/invitations'))).toEqual([]);
    });

    it('asks for a role when the last one is unchecked, and sends nothing', async () => {
      await show([ME]);
      await fill();
      expectCorrected(form());

      await chooseInvitedRole(es.roles.ODONTOLOGO);

      expect(form().querySelector('.invite-user__error')?.textContent).toContain(
        es.forms.errors.required,
      );
      await expectRefused(form(), settle);

      await chooseInvitedRole(es.roles.HIGIENISTA);
      expect(form().querySelector('.invite-user__error')?.textContent?.trim()).toBe('');
      expectCorrected(form());
    });

    it('says nothing of a practitioner record to who has one, or if it cannot be read', async () => {
      await show([ME]);
      const marta: ClinicUserDetails = {
        ...PENDING,
        id: 'm-5',
        roles: ['ODONTOLOGO'],
        profile: { email: 'odontologa@clinica-norte.test' },
      };
      for (const inactive of [[{ id: 'p-9', userId: marta.userId }], null]) {
        await fill();
        await send();
        (await expectRequest('POST', `${USERS}/invitations`)).flush('', {
          status: 202,
          statusText: 'Accepted',
        });
        await answerLookup([ME, marta], inactive);
        await settle();
        expect(form().querySelector('.alert--success')?.textContent).toContain(
          'Invitación enviada',
        );
        expect(form().querySelector('.alert--info a')).toBeNull();
      }
    });

    it('invites with several roles, sent in the order of the roles (M02-T13)', async () => {
      await show([ME]);
      await type('email', 'duena@clinica-norte.test');
      await type('firstName', 'Marta');
      await type('lastName', 'López Sanz');
      await chooseInvitedRole(es.roles.ODONTOLOGO);
      await chooseInvitedRole(es.roles.ADMIN_CLINICA);

      await send();
      const request = await expectRequest('POST', `${USERS}/invitations`);

      expect(request.request.body).toEqual({
        email: 'duena@clinica-norte.test',
        firstName: 'Marta',
        lastName: 'López Sanz',
        roles: ['ADMIN_CLINICA', 'ODONTOLOGO'],
      });
      request.flush('', { status: 202, statusText: 'Accepted' });
      await answerLookup([ME]);
      await settle();
      // The users read do not say who it is: the link chooses nobody.
      expect(form().querySelector('.alert--info a')?.getAttribute('href')).toBe(
        '/configuracion/profesionales',
      );
    });

    it('puts the field errors of the server on their fields', async () => {
      await show([ME]);
      await fill();

      await send();
      (await expectRequest('POST', `${USERS}/invitations`)).flush(
        ...textProblem(400, 'Datos no válidos', [
          { field: 'email', message: 'El email no es válido.' },
        ]),
      );

      await vi.waitFor(async () => {
        await settle();
        expect(form().querySelector('mat-error')?.textContent).toContain('El email no es válido.');
      });
      expect(document.activeElement).toBe(input('email'));
    });

    it('shows the explanation when there were too many invitations today', async () => {
      await show([ME]);
      await fill();

      await send();
      (await expectRequest('POST', `${USERS}/invitations`)).flush(
        ...textProblem(429, 'La clínica ya ha enviado 20 invitaciones hoy. Prueba mañana.'),
      );

      await vi.waitFor(async () => {
        await settle();
        expect(form().querySelector('[role="alert"]')?.textContent).toContain(
          'La clínica ya ha enviado 20 invitaciones hoy. Prueba mañana.',
        );
      });
      expect(input('email').value).toBe('odontologa@clinica-norte.test');
    });
  });

  describe('resend', () => {
    it('is offered only for pending invitations', async () => {
      await show([ME, LUIS, PENDING, FORMER]);

      expect(button(row('m-3'), es.clinicUsers.actions.resend)).toBeTruthy();
      expect(button(row('m-1'), es.clinicUsers.actions.resend)).toBeUndefined();
      expect(button(row('m-2'), es.clinicUsers.actions.resend)).toBeUndefined();
      expect(button(row('m-4'), es.clinicUsers.actions.resend)).toBeUndefined();
    });

    it('sends the invitation again and announces it', async () => {
      await show([ME, PENDING]);

      click(row('m-3'), es.clinicUsers.actions.resend);
      (await expectRequest('POST', `${USERS}/m-3/invitation`)).flush('', {
        status: 202,
        statusText: 'Accepted',
      });

      await vi.waitFor(async () => {
        await settle();
        expect(outcome().querySelector('[role="status"]')?.textContent).toContain(
          'Invitación reenviada a nueva@clinica-norte.test.',
        );
      });
    });

    it('shows why a resend was refused', async () => {
      await show([ME, PENDING]);

      click(row('m-3'), es.clinicUsers.actions.resend);
      (await expectRequest('POST', `${USERS}/m-3/invitation`)).flush(
        ...textProblem(429, 'Demasiadas invitaciones hoy. Vuelve a intentarlo en 3 horas.'),
      );

      await vi.waitFor(async () => {
        await settle();
        expect(outcome().querySelector('[role="alert"]')?.textContent).toContain(
          'Demasiadas invitaciones hoy. Vuelve a intentarlo en 3 horas.',
        );
      });
    });
  });

  describe('role change', () => {
    it('changes nothing until the user applies it, then sends the roles with the version', async () => {
      await show([ME, LUIS]);
      const apply = () =>
        button(row('m-2'), es.clinicUsers.actions.applyRoles) as HTMLButtonElement;
      apply().click();
      await settle();
      expect(row('m-2').textContent).toContain(es.clinicUsers.actions.rolesUnchanged);
      expect(document.activeElement).toBe(row('m-2').querySelector('mat-select'));

      await chooseRole('m-2', es.roles.ODONTOLOGO);
      expect(http.match((req) => req.url.endsWith('/roles'))).toEqual([]);
      expect(row('m-2').textContent).not.toContain(es.clinicUsers.actions.rolesUnchanged);

      apply().click();
      const request = await expectRequest('PUT', `${USERS}/m-2/roles`);

      // In the order of the roles, not of the clicks.
      expect(request.request.body).toEqual({ roles: ['ODONTOLOGO', 'RECEPCION'], version: 4 });
      request.flush({ ...LUIS, roles: ['ODONTOLOGO', 'RECEPCION'], version: 5 });
      await vi.waitFor(async () => {
        await settle();
        expect(outcome().querySelector('[role="status"]')?.textContent).toContain(
          `Roles de Luis Martín: ${es.roles.ODONTOLOGO}, ${es.roles.RECEPCION}.`,
        );
      });
      expect(row('m-2').textContent).toContain(`${es.roles.ODONTOLOGO}, ${es.roles.RECEPCION}`);

      // The next change goes with the new version.
      await chooseRole('m-2', es.roles.RECEPCION);
      apply().click();
      const next = await expectRequest('PUT', `${USERS}/m-2/roles`);
      expect(next.request.body).toEqual({ roles: ['ODONTOLOGO'], version: 5 });
      next.flush({ ...LUIS, roles: ['ODONTOLOGO'], version: 6 });
      await settle();
    });

    it('says why it cannot leave a member without roles, and goes to them', async () => {
      await show([ME, LUIS]);

      await chooseRole('m-2', es.roles.RECEPCION);

      click(row('m-2'), es.clinicUsers.actions.applyRoles);
      await settle();

      const select = row('m-2').querySelector('mat-select')!;
      expect(document.activeElement).toBe(select);
      const reason = document.getElementById('clinic-users-roles-refusal')!;
      expect(reason.textContent).toContain(es.clinicUsers.actions.rolesMissing);
      expect(select.getAttribute('aria-describedby')).toContain(reason.id);
      expect(http.match((req) => req.url.endsWith('/roles'))).toEqual([]);
    });

    it('shows why the change was refused', async () => {
      await show([ME, LUIS]);

      await chooseRole('m-2', es.roles.ADMIN_CLINICA);
      click(row('m-2'), es.clinicUsers.actions.applyRoles);
      (await expectRequest('PUT', `${USERS}/m-2/roles`)).flush(
        ...problem(409, 'Otra persona ha cambiado este usuario. Vuelve a cargar la lista.'),
      );

      await vi.waitFor(async () => {
        await settle();
        expect(outcome().querySelector('[role="alert"]')?.textContent).toContain(
          'Otra persona ha cambiado este usuario. Vuelve a cargar la lista.',
        );
      });
      expect(row('m-2').textContent).toContain(es.roles.RECEPCION);
    });
  });

  describe('deactivation', () => {
    it('asks first and sends nothing if the user cancels', async () => {
      await show([ME, LUIS]);

      click(row('m-2'), es.clinicUsers.actions.deactivate);
      const cancel = await dialogButton('.confirm-dialog__cancel');
      expect(document.querySelector('mat-dialog-content')?.textContent).toContain('Luis Martín');
      cancel.click();
      await settle();

      expect(http.match((req) => req.url.endsWith('/deactivation'))).toEqual([]);
    });

    it('deactivates after confirming, with the version, and shows the new access', async () => {
      await show([ME, LUIS]);

      click(row('m-2'), es.clinicUsers.actions.deactivate);
      (await dialogButton('.confirm-dialog__confirm')).click();
      const request = await expectRequest('POST', `${USERS}/m-2/deactivation`);

      expect(request.request.body).toEqual({ version: 4 });
      request.flush({ ...LUIS, active: false, version: 5 });
      await vi.waitFor(async () => {
        await settle();
        expect(row('m-2').textContent).toContain(es.clinicUsers.status.INACTIVE);
      });
      expect(outcome().querySelector('[role="status"]')?.textContent).toContain(
        'Luis Martín ya no tiene acceso a la clínica.',
      );
      expect(button(row('m-2'), es.clinicUsers.actions.deactivate)).toBeUndefined();
      expect(row('m-2').querySelector('mat-select')).toBeNull();
    });

    it('shows why the deactivation was refused', async () => {
      await show([ME, LUIS]);

      click(row('m-2'), es.clinicUsers.actions.deactivate);
      (await dialogButton('.confirm-dialog__confirm')).click();
      (await expectRequest('POST', `${USERS}/m-2/deactivation`)).flush(
        ...problem(
          409,
          'La clínica tiene que tener al menos una persona con el rol de administración.',
        ),
      );

      await vi.waitFor(async () => {
        await settle();
        expect(outcome().querySelector('[role="alert"]')?.textContent).toContain(
          'La clínica tiene que tener al menos una persona con el rol de administración.',
        );
      });
      expect(row('m-2').textContent).toContain(es.clinicUsers.status.ACTIVE);
    });
  });

  it('offers no role change or deactivation on the user’s own row', async () => {
    await show([ME, LUIS]);

    expect(row('m-1').querySelector('th')?.textContent?.trim()).toBe('Ana Pérez (tú)');
    expect(row('m-1').querySelector('mat-select')).toBeNull();
    expect(button(row('m-1'), es.clinicUsers.actions.applyRoles)).toBeUndefined();
    expect(button(row('m-1'), es.clinicUsers.actions.deactivate)).toBeUndefined();
    expect(row('m-1').textContent).toContain(es.clinicUsers.actions.self);
    expect(row('m-2').querySelector('mat-select')).not.toBeNull();
  });
});
