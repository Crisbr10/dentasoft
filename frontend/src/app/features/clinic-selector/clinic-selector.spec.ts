import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { Router, provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { MeResponse } from '../../api/models/me-response';
import { MyClinic } from '../../api/models/my-clinic';
import { MyInvitation } from '../../api/models/my-invitation';
import { Session } from '../../core/auth/session';
import { ActiveClinic } from '../../core/clinic/active-clinic';
import { ClinicSelector } from './clinic-selector';

const API = 'https://api.dentasoft.test';
const ME = `${API}/api/v1/me`;

const NORTE = {
  clinicId: 'a',
  name: 'Clínica Norte',
  roles: ['ODONTOLOGO'],
  suspended: false,
} satisfies MyClinic;
const SUR = {
  clinicId: 'b',
  name: 'Clínica Sur',
  roles: ['RECEPCION'],
  suspended: false,
} satisfies MyClinic;
const CERRADA = {
  clinicId: 's',
  name: 'Clínica Cerrada',
  roles: ['ADMIN_CLINICA'],
  suspended: true,
} satisfies MyClinic;
const INVITATION = {
  id: 'inv-1',
  clinicId: 'c',
  name: 'Clínica Este',
  roles: ['HIGIENISTA'],
} satisfies MyInvitation;

describe('ClinicSelector', () => {
  let fixture: ComponentFixture<ClinicSelector>;
  let http: HttpTestingController;
  let session: { checkPlatformAdmin: ReturnType<typeof vi.fn> };
  let navigate: ReturnType<typeof vi.spyOn>;

  beforeEach(() => {
    sessionStorage.clear();
    session = { checkPlatformAdmin: vi.fn(() => Promise.resolve(false)) };
    TestBed.configureTestingModule({
      imports: [ClinicSelector, translocoTesting(), MatIconTestingModule],
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        { provide: Session, useValue: session },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
    fixture = TestBed.createComponent(ClinicSelector);
  });

  afterEach(() => {
    http.verify();
    sessionStorage.clear();
  });

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  /** Waits until the page no longer says it is loading: the component awaits promises. */
  async function loaded(): Promise<void> {
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().textContent).not.toContain(es.clinicSelector.loading);
    });
  }

  async function show(me: MeResponse): Promise<HTMLElement> {
    fixture.detectChanges();
    http.expectOne(ME).flush(me);
    await loaded();
    return root();
  }

  function clinicRow(root: HTMLElement, id: string): HTMLElement {
    return root.querySelector(`[data-clinic="${id}"]`) as HTMLElement;
  }

  it('is a form-width page with its own header and a section per list', async () => {
    const root = await show({ clinics: [NORTE], invitations: [INVITATION] });

    expect(root.querySelector('app-page')?.getAttribute('data-width')).toBe('form');
    expect(root.querySelector('app-page-header h1')?.textContent?.trim()).toBe(
      es.clinicSelector.title,
    );
    expect(
      Array.from(root.querySelectorAll('app-form-section h2')).map((h) => h.textContent?.trim()),
    ).toEqual([es.clinicSelector.clinics, es.clinicSelector.invitations]);
  });

  it('lists the clinics with the role and marks the suspended ones, which cannot be chosen', async () => {
    const root = await show({ clinics: [NORTE, SUR, CERRADA], invitations: [] });

    expect(clinicRow(root, 'a').textContent).toContain('Clínica Norte');
    expect(clinicRow(root, 'a').textContent).toContain(es.roles.ODONTOLOGO);
    expect(clinicRow(root, 'a').querySelector('button')?.textContent).toContain(
      es.clinicSelector.choose,
    );
    expect(clinicRow(root, 's').textContent).toContain(es.clinicSelector.suspended);
    expect(clinicRow(root, 's').querySelector('button')).toBeNull();
  });

  it('lists every role of a clinic and of an invitation, separated by commas', async () => {
    const root = await show({
      clinics: [{ ...NORTE, roles: ['ADMIN_CLINICA', 'ODONTOLOGO'] }],
      invitations: [{ ...INVITATION, roles: ['ODONTOLOGO', 'HIGIENISTA'] }],
    });
    // As the page reads: the browser, like Playwright, collapses the whitespace between nodes.
    const text = (element: Element | null) => element?.textContent?.replace(/\s+/g, ' ');

    expect(text(clinicRow(root, 'a'))).toContain(
      `${es.roles.ADMIN_CLINICA}, ${es.roles.ODONTOLOGO}`,
    );
    expect(text(root.querySelector('[data-invitation="inv-1"]'))).toContain(
      `${es.roles.ODONTOLOGO}, ${es.roles.HIGIENISTA}`,
    );
  });

  it('enters the chosen clinic and starts again from the home page', async () => {
    const root = await show({ clinics: [NORTE, SUR], invitations: [] });

    clinicRow(root, 'b').querySelector('button')?.click();

    expect(TestBed.inject(ActiveClinic).id()).toBe('b');
    await vi.waitFor(() => expect(navigate).toHaveBeenCalledWith('/'));
  });

  it('marks the active clinic, and leads into the application', async () => {
    const root = await show({ clinics: [NORTE, SUR], invitations: [] });
    TestBed.inject(ActiveClinic).select('a');
    await fixture.whenStable();

    expect(clinicRow(root, 'a').textContent).toContain(es.clinicSelector.current);
    expect(clinicRow(root, 'a').querySelector('button')).toBeNull();
    const start = clinicRow(root, 'a').querySelector('a');
    expect(start?.textContent?.trim()).toBe(es.clinicSelector.start);
    expect(start?.getAttribute('href')).toBe('/');
  });

  it('goes on to work after accepting the first invitation', async () => {
    const root = await show({ clinics: [], invitations: [INVITATION] });
    root.querySelector<HTMLButtonElement>('[data-invitation="inv-1"] button')?.click();
    http
      .expectOne(`${ME}/invitations/inv-1/acceptance`)
      .flush(null, { status: 204, statusText: 'No Content' });
    const { clinicId } = INVITATION;
    await vi.waitFor(() =>
      http.expectOne(ME).flush({
        clinics: [{ clinicId, name: 'Clínica Este', roles: ['HIGIENISTA'], suspended: false }],
        invitations: [],
      }),
    );

    await vi.waitFor(async () => {
      await fixture.whenStable();
      const start = clinicRow(root, clinicId!).querySelector('a');
      expect(start?.textContent?.trim()).toBe(es.clinicSelector.start);
      expect(document.activeElement).toBe(start);
    });
  });

  it('goes to the clinic just joined even if the page was started again', async () => {
    TestBed.inject(ActiveClinic).joined.set('a');
    const root = await show({ clinics: [NORTE, SUR], invitations: [] });

    expect(document.activeElement).toBe(clinicRow(root, 'a').querySelector('a, button'));
    expect(TestBed.inject(ActiveClinic).joined()).toBeNull();
  });

  it('accepts a pending invitation and shows the clinic it gives', async () => {
    const root = await show({ clinics: [NORTE], invitations: [INVITATION] });
    const invitation = root.querySelector('[data-invitation="inv-1"]') as HTMLElement;

    expect(invitation.textContent).toContain('Clínica Este');
    expect(invitation.textContent).toContain(es.roles.HIGIENISTA);
    invitation.querySelector('button')?.click();
    http
      .expectOne(`${ME}/invitations/inv-1/acceptance`)
      .flush(null, { status: 204, statusText: 'No Content' });
    await vi.waitFor(() =>
      http.expectOne(ME).flush({
        clinics: [
          NORTE,
          { clinicId: 'c', name: 'Clínica Este', roles: ['HIGIENISTA'], suspended: false },
        ],
        invitations: [],
      }),
    );
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(clinicRow(root, 'c').textContent).toContain('Clínica Este');
    });
    expect(root.querySelector('[data-invitation]')).toBeNull();
  });

  it('says so when an invitation cannot be accepted', async () => {
    const root = await show({ clinics: [], invitations: [INVITATION] });

    root.querySelector<HTMLButtonElement>('[data-invitation="inv-1"] button')?.click();
    http
      .expectOne(`${ME}/invitations/inv-1/acceptance`)
      .flush(null, { status: 404, statusText: 'Not Found' });

    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root.querySelector('app-form-section [role="alert"]')?.textContent).toContain(
        es.clinicSelector.acceptError,
      );
    });
  });

  it('tells a user without clinics or invitations what to do', async () => {
    const root = await show({ clinics: [], invitations: [] });

    expect(root.querySelector('app-empty-state')?.textContent).toContain(es.clinicSelector.empty);
    expect(root.querySelector('app-form-section')).toBeNull();
    expect(navigate).not.toHaveBeenCalled();
  });

  it('sends a platform administrator without clinics to the platform area, not to the notice', async () => {
    session.checkPlatformAdmin.mockResolvedValue(true);
    fixture.detectChanges();
    http.expectOne(ME).flush({ clinics: [], invitations: [] });

    await vi.waitFor(() => expect(navigate).toHaveBeenCalledWith('/configuracion/plataforma'));
    await fixture.whenStable();
    expect(root().textContent).not.toContain(es.clinicSelector.empty);
  });

  it('lets the user try again when the clinics cannot be read', async () => {
    fixture.detectChanges();
    http.expectOne(ME).flush(null, { status: 500, statusText: 'Server Error' });
    await loaded();

    const alert = root().querySelector('app-alert [role="alert"]');
    expect(alert?.textContent).toContain(es.clinicSelector.loadError);
    alert?.querySelector('button')?.click();
    http.expectOne(ME).flush({ clinics: [NORTE, SUR], invitations: [] });
    await loaded();

    expect(clinicRow(root(), 'a')).not.toBeNull();
  });
});
