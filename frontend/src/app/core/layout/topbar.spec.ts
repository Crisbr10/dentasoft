import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { Session } from '../auth/session';
import { ActiveClinic, ClinicRole } from '../clinic/active-clinic';
import { Topbar } from './topbar';

@Component({
  imports: [Topbar],
  template: `<app-topbar [menuExpanded]="expanded()" (menuToggle)="toggled = toggled + 1" />`,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {
  readonly expanded = signal(true);
  toggled = 0;
}

describe('Topbar', () => {
  let roles: ReturnType<typeof signal<readonly ClinicRole[]>>;
  let platformAdmin: ReturnType<typeof signal<boolean>>;
  let fixture: ComponentFixture<Host>;

  beforeEach(() => {
    roles = signal<readonly ClinicRole[]>(['RECEPCION']);
    platformAdmin = signal(false);
    const clinic = { name: 'Clínica Norte', clinicId: 'a' };
    TestBed.configureTestingModule({
      imports: [Host, translocoTesting(), MatIconTestingModule],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ApiConfiguration, useValue: { rootUrl: 'https://api.dentasoft.test' } },
        {
          provide: ActiveClinic,
          useValue: {
            id: signal('a'),
            roles,
            current: signal(clinic),
            clinics: signal([clinic]),
            selectable: signal([clinic]),
            invitations: signal([]),
          },
        },
        {
          provide: Session,
          useValue: { isPlatformAdmin: platformAdmin, userName: signal('Ana Prueba') },
        },
      ],
    });
  });

  async function render(): Promise<HTMLElement> {
    fixture = TestBed.createComponent(Host);
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }

  it('is the banner of the page and holds the whole frame: brand, clinic, search and user', async () => {
    const root = await render();

    const header = root.querySelector('header');
    expect(header?.closest('main, nav, aside, section, article')).toBeNull();
    expect(header?.textContent).toContain(es.app.name);
    expect(header?.querySelector('app-clinic-menu button')?.textContent).toContain('Clínica Norte');
    expect(header?.querySelector('app-patient-search search')).not.toBeNull();
    expect(header?.querySelector('app-user-menu button')?.textContent).toContain('Ana Prueba');
  });

  it('reports the state of the menu and asks the frame to toggle it', async () => {
    const root = await render();
    const toggle = root.querySelector<HTMLButtonElement>(`[aria-label="${es.layout.toggleMenu}"]`);

    expect(toggle?.getAttribute('aria-expanded')).toBe('true');
    expect(toggle?.getAttribute('aria-controls')).toBe('shell-sidenav');

    toggle?.click();
    fixture.componentInstance.expanded.set(false);
    await fixture.whenStable();

    expect(fixture.componentInstance.toggled).toBe(1);
    expect(toggle?.getAttribute('aria-expanded')).toBe('false');
  });

  it.each<ClinicRole>(['ADMIN_CLINICA', 'ODONTOLOGO', 'HIGIENISTA', 'RECEPCION', 'FACTURACION'])(
    'shows the patient search to %s, as the side menu shows «Pacientes»',
    async (role) => {
      roles.set([role]);

      expect((await render()).querySelector('app-patient-search')).not.toBeNull();
    },
  );

  it('hides the patient search from a platform administrator without a clinic', async () => {
    roles.set([]);
    platformAdmin.set(true);

    expect((await render()).querySelector('app-patient-search')).toBeNull();
  });
});
