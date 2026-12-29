import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { ApiConfiguration } from '../../api/api-configuration';
import { MeResponse } from '../../api/models/me-response';
import { MyClinic } from '../../api/models/my-clinic';
import { MyInvitation } from '../../api/models/my-invitation';
import { PageExit } from '../leaving/page-exit';
import { ACTIVE_CLINIC_KEY, ActiveClinic } from './active-clinic';

const API = 'https://api.dentasoft.test';
const ME = `${API}/api/v1/me`;

const CLINIC_A = {
  clinicId: 'a',
  name: 'Clínica Norte',
  roles: ['ODONTOLOGO'],
  suspended: false,
} satisfies MyClinic;
const CLINIC_B = {
  clinicId: 'b',
  name: 'Clínica Sur',
  roles: ['RECEPCION'],
  suspended: false,
} satisfies MyClinic;
const SUSPENDED = {
  clinicId: 's',
  name: 'Clínica Cerrada',
  roles: ['ADMIN_CLINICA'],
  suspended: true,
} satisfies MyClinic;

describe('ActiveClinic', () => {
  let http: HttpTestingController;

  function create(): ActiveClinic {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    return TestBed.inject(ActiveClinic);
  }

  async function load(clinic: ActiveClinic, me: MeResponse): Promise<void> {
    const loading = clinic.load();
    http.expectOne(ME).flush(me);
    await loading;
  }

  beforeEach(() => sessionStorage.clear());
  afterEach(() => {
    http.verify();
    sessionStorage.clear();
  });

  it('chooses the only clinic without asking and remembers it in the tab', async () => {
    const clinic = create();
    await load(clinic, { clinics: [CLINIC_A, SUSPENDED], invitations: [] });

    expect(clinic.id()).toBe('a');
    expect(clinic.roles()).toEqual(['ODONTOLOGO']);
    expect(sessionStorage.getItem(ACTIVE_CLINIC_KEY)).toBe('a');
  });

  it('chooses none when there are several', async () => {
    const clinic = create();
    await load(clinic, { clinics: [CLINIC_A, CLINIC_B], invitations: [] });

    expect(clinic.id()).toBeNull();
    expect(clinic.roles()).toEqual([]);
  });

  it('changes to another of the user’s clinics', async () => {
    const clinic = create();
    await load(clinic, { clinics: [CLINIC_A, CLINIC_B], invitations: [] });

    expect(clinic.select('b')).toBe(true);
    expect(clinic.id()).toBe('b');
    expect(clinic.roles()).toEqual(['RECEPCION']);
    expect(sessionStorage.getItem(ACTIVE_CLINIC_KEY)).toBe('b');
  });

  it('drops what was unsaved or failed in the previous clinic when it changes, and only then', async () => {
    const clinic = create();
    await load(clinic, { clinics: [CLINIC_A, CLINIC_B] });
    clinic.select('a');
    const changed = vi.spyOn(TestBed.inject(PageExit), 'clinicChanged');

    clinic.select('a');
    await load(clinic, { clinics: [CLINIC_A, CLINIC_B] });
    expect(changed).not.toHaveBeenCalled();

    clinic.select('b');
    expect(changed).toHaveBeenCalledTimes(1);
    // The clinic is suspended, or the membership ends.
    await load(clinic, { clinics: [CLINIC_A, { ...CLINIC_B, suspended: true }] });
    expect(changed).toHaveBeenCalledTimes(2);
  });

  it('shows the new name of a renamed clinic without reading /me again', async () => {
    const clinic = create();
    await load(clinic, { clinics: [CLINIC_A, CLINIC_B], invitations: [] });
    clinic.select('a');

    clinic.renamed('a', 'Clínica Norte Centro');

    expect(clinic.current()?.name).toBe('Clínica Norte Centro');
    expect(clinic.clinics().find((other) => other.clinicId === 'b')?.name).toBe('Clínica Sur');
  });

  it('refuses a suspended clinic or one that is not the user’s', async () => {
    const clinic = create();
    await load(clinic, { clinics: [CLINIC_A, CLINIC_B, SUSPENDED], invitations: [] });

    expect(clinic.select('s')).toBe(false);
    expect(clinic.select('other')).toBe(false);
    expect(clinic.id()).toBeNull();
  });

  it('keeps the clinic of the tab after a reload while it is still the user’s', async () => {
    sessionStorage.setItem(ACTIVE_CLINIC_KEY, 'b');
    const clinic = create();
    await load(clinic, { clinics: [CLINIC_A, CLINIC_B], invitations: [] });

    expect(clinic.id()).toBe('b');
  });

  it('ignores a remembered clinic that has been suspended since', async () => {
    sessionStorage.setItem(ACTIVE_CLINIC_KEY, 's');
    const clinic = create();
    await load(clinic, { clinics: [CLINIC_A, CLINIC_B, SUSPENDED], invitations: [] });

    expect(clinic.id()).toBeNull();
    expect(sessionStorage.getItem(ACTIVE_CLINIC_KEY)).toBeNull();
  });

  it('says the clinic can no longer be used when the membership has ended', async () => {
    const clinic = create();
    await load(clinic, { clinics: [CLINIC_A, CLINIC_B], invitations: [] });
    clinic.select('b');

    const checking = clinic.revalidate();
    http.expectOne(ME).flush({ clinics: [CLINIC_A], invitations: [] });

    await expect(checking).resolves.toBe(false);
  });

  it('says the clinic can still be used when it is still listed', async () => {
    const clinic = create();
    await load(clinic, { clinics: [CLINIC_A, CLINIC_B], invitations: [] });
    clinic.select('b');

    const checking = clinic.revalidate();
    http.expectOne(ME).flush({ clinics: [CLINIC_A, CLINIC_B], invitations: [] });

    await expect(checking).resolves.toBe(true);
  });

  it('accepts an invitation with the endpoint of M02-T05 and reads /me again', async () => {
    const clinic = create();
    const invitation = {
      id: 'inv-1',
      clinicId: 'b',
      name: 'Clínica Sur',
      roles: ['RECEPCION'],
    } satisfies MyInvitation;
    await load(clinic, { clinics: [CLINIC_A], invitations: [invitation] });

    const accepting = clinic.accept('inv-1');
    const request = http.expectOne(`${ME}/invitations/inv-1/acceptance`);
    expect(request.request.method).toBe('POST');
    request.flush(null, { status: 204, statusText: 'No Content' });
    await vi.waitFor(() =>
      http.expectOne(ME).flush({ clinics: [CLINIC_A, CLINIC_B], invitations: [] }),
    );
    await accepting;

    expect(clinic.clinics().map((item) => item.clinicId)).toEqual(['a', 'b']);
    expect(clinic.invitations()).toEqual([]);
  });

  it('reads /me once for every caller', async () => {
    const clinic = create();
    const first = clinic.ensureLoaded();
    const second = clinic.ensureLoaded();
    http.expectOne(ME).flush({ clinics: [CLINIC_A], invitations: [] });

    await Promise.all([first, second]);
    expect(clinic.loaded()).toBe(true);
  });

  it('forgets the clinics and the choice', async () => {
    const clinic = create();
    await load(clinic, { clinics: [CLINIC_A], invitations: [] });

    clinic.clear();

    expect(clinic.loaded()).toBe(false);
    expect(clinic.id()).toBeNull();
    expect(sessionStorage.getItem(ACTIVE_CLINIC_KEY)).toBeNull();
  });
});
