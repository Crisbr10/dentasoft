import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { OidcSecurityService } from 'angular-auth-oidc-client';
import { of } from 'rxjs';

import { testGuide } from '../../../testing/guide';
import { Session } from '../../core/auth/session';
import { ActiveClinic, ClinicRole } from '../../core/clinic/active-clinic';
import { HelpAudience } from './help-audience';

describe('HelpAudience', () => {
  const ensureLoaded = vi.fn();
  const { sections } = testGuide();

  function audience({
    signedIn = true,
    roles = [] as readonly (readonly ClinicRole[])[],
    active = false,
    platform = false,
  }) {
    ensureLoaded.mockReset().mockResolvedValue(undefined);
    const clinics = roles.map((held, index) => ({ clinicId: `clinic-${index}`, roles: [...held] }));
    TestBed.configureTestingModule({
      providers: [
        {
          provide: OidcSecurityService,
          useValue: { isAuthenticated$: of({ isAuthenticated: signedIn }) },
        },
        { provide: Session, useValue: { isPlatformAdmin: signal(platform) } },
        {
          provide: ActiveClinic,
          useValue: {
            ensureLoaded,
            id: signal(active ? 'clinic-0' : null),
            current: signal(active ? clinics[0] : null),
            selectable: signal(clinics),
          },
        },
      ],
    });
    const service = TestBed.inject(HelpAudience);
    TestBed.tick();
    return service;
  }
  const order = (service: HelpAudience) => service.arrange(sections).map(({ id }) => id);

  it('has the order of the index without a session, and asks nobody anything', () => {
    // Roles left in memory are not for someone who is signed out.
    const service = audience({ signedIn: false, roles: [['RECEPCION']], platform: true });

    expect(order(service)).toEqual(['primeros-pasos', 'configuracion', 'pacientes', 'agenda']);
    expect(ensureLoaded).not.toHaveBeenCalled();
  });

  it('puts the agenda and the patients first for the front desk', () => {
    const service = audience({ roles: [['RECEPCION']], active: true });

    expect(ensureLoaded).toHaveBeenCalled();
    expect(order(service)).toEqual(['agenda', 'pacientes', 'primeros-pasos', 'configuracion']);
  });

  it('puts the configuration first for whoever runs the clinic', () => {
    expect(order(audience({ roles: [['ODONTOLOGO', 'ADMIN_CLINICA']], active: true }))).toEqual([
      'primeros-pasos',
      'configuracion',
      'agenda',
      'pacientes',
    ]);
  });

  it('uses the roles of every clinic before one is chosen, and then only those of that one', () => {
    const roles: ClinicRole[][] = [['FACTURACION'], ['ADMIN_CLINICA']];
    expect(audience({ roles }).roles()).toEqual(['ADMIN_CLINICA', 'FACTURACION']);
    TestBed.resetTestingModule();
    expect(audience({ roles, active: true }).roles()).toEqual(['FACTURACION']);
  });

  it('puts «Plataforma» forward for a platform administrator, and nobody else', () => {
    expect(order(audience({ platform: true }))[0]).toBe('plataforma');
    TestBed.resetTestingModule();
    expect(order(audience({ roles: [['ADMIN_CLINICA']] }))).not.toContain('plataforma');
  });

  it('keeps the general home when the roles cannot be read', async () => {
    const service = audience({});
    ensureLoaded.mockRejectedValue(new Error('offline'));
    await Promise.resolve();

    expect(order(service)[0]).toBe('primeros-pasos');
  });
});
