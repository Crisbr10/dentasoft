import { CLINIC_ROLES } from '../clinic/active-clinic';
import { NAVIGATION, visibleNavigation } from './navigation';

function paths(items: { path: string }[]): string[] {
  return items.map((item) => item.path);
}

describe('visibleNavigation', () => {
  it.each(CLINIC_ROLES)('shows %s the home page, the patients and the configuration', (role) => {
    expect(paths(visibleNavigation(NAVIGATION, [role], false))).toEqual([
      '/',
      '/pacientes',
      '/configuracion',
    ]);
  });

  it('shows a platform administrator without an active clinic only the configuration', () => {
    expect(paths(visibleNavigation(NAVIGATION, [], true))).toEqual(['/configuracion']);
  });

  it('shows a platform administrator who also works in a clinic each entry once', () => {
    expect(paths(visibleNavigation(NAVIGATION, ['ADMIN_CLINICA'], true))).toEqual([
      '/',
      '/pacientes',
      '/configuracion',
    ]);
  });

  it('shows nothing without an active clinic or a platform role', () => {
    expect(visibleNavigation(NAVIGATION, [], false)).toEqual([]);
  });

  it('hides an entry from the roles it does not name', () => {
    const items = [
      { path: '/usuarios', labelKey: 'x', icon: 'x', clinicRoles: ['ADMIN_CLINICA'] as const },
    ];

    expect(paths(visibleNavigation(items, ['ADMIN_CLINICA'], false))).toEqual(['/usuarios']);
    expect(visibleNavigation(items, ['RECEPCION'], false)).toEqual([]);
  });

  it('shows an entry when any of the user’s roles is named (M02-T13)', () => {
    const items = [
      { path: '/usuarios', labelKey: 'x', icon: 'x', clinicRoles: ['ADMIN_CLINICA'] as const },
    ];

    expect(paths(visibleNavigation(items, ['ADMIN_CLINICA', 'ODONTOLOGO'], false))).toEqual([
      '/usuarios',
    ]);
    expect(visibleNavigation(items, ['ODONTOLOGO', 'HIGIENISTA'], false)).toEqual([]);
  });
});
