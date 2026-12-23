import { CLINIC_ROLES } from '../clinic/active-clinic';
import { NAVIGATION, visibleNavigation, visibleNavigationGroups } from './navigation';

function paths(items: { path: string }[]): string[] {
  return items.map((item) => item.path);
}

describe('visibleNavigation', () => {
  it.each(CLINIC_ROLES.filter((role) => role !== 'FACTURACION'))(
    'shows %s the home page, the agenda, the patients and the configuration',
    (role) => {
      expect(paths(visibleNavigation(NAVIGATION, [role], false))).toEqual([
        '/',
        '/agenda',
        '/pacientes',
        '/configuracion',
      ]);
    },
  );

  it('hides the agenda from FACTURACION, which the backend refuses too', () => {
    expect(paths(visibleNavigation(NAVIGATION, ['FACTURACION'], false))).toEqual([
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
      '/agenda',
      '/pacientes',
      '/configuracion',
    ]);
  });

  it('shows nothing without an active clinic or a platform role', () => {
    expect(visibleNavigation(NAVIGATION, [], false)).toEqual([]);
  });

  it('hides an entry from the roles it does not name', () => {
    const items = [
      {
        path: '/usuarios',
        labelKey: 'x',
        icon: 'x',
        group: 'administration' as const,
        clinicRoles: ['ADMIN_CLINICA'] as const,
      },
    ];

    expect(paths(visibleNavigation(items, ['ADMIN_CLINICA'], false))).toEqual(['/usuarios']);
    expect(visibleNavigation(items, ['RECEPCION'], false)).toEqual([]);
  });

  it('shows an entry when any of the user’s roles is named (M02-T13)', () => {
    const items = [
      {
        path: '/usuarios',
        labelKey: 'x',
        icon: 'x',
        group: 'administration' as const,
        clinicRoles: ['ADMIN_CLINICA'] as const,
      },
    ];

    expect(paths(visibleNavigation(items, ['ADMIN_CLINICA', 'ODONTOLOGO'], false))).toEqual([
      '/usuarios',
    ]);
    expect(visibleNavigation(items, ['ODONTOLOGO', 'HIGIENISTA'], false)).toEqual([]);
  });
});

describe('visibleNavigationGroups', () => {
  function summary(groups: ReturnType<typeof visibleNavigationGroups>) {
    return groups.map((group) => [group.id, group.items.map((item) => item.path)]);
  }

  it('groups the entries as Clínica and Administración, and leaves Gestión out while it has none', () => {
    expect(summary(visibleNavigationGroups(NAVIGATION, ['RECEPCION'], false))).toEqual([
      ['clinic', ['/', '/agenda', '/pacientes']],
      ['administration', ['/configuracion']],
    ]);
  });

  it('labels each group with its translation key', () => {
    const groups = visibleNavigationGroups(NAVIGATION, ['RECEPCION'], false);

    expect(groups.map((group) => group.labelKey)).toEqual([
      'layout.groups.clinic',
      'layout.groups.administration',
    ]);
  });

  it('hides a group whose entries the roles do not see', () => {
    // A platform administrator without a clinic sees only the configuration.
    expect(summary(visibleNavigationGroups(NAVIGATION, [], true))).toEqual([
      ['administration', ['/configuracion']],
    ]);
    expect(visibleNavigationGroups(NAVIGATION, [], false)).toEqual([]);
  });

  it('keeps the order of the groups and shows Gestión once it has an entry for the role', () => {
    const items = [
      ...NAVIGATION,
      {
        path: '/facturas',
        labelKey: 'x',
        icon: 'x',
        group: 'management' as const,
        clinicRoles: ['FACTURACION'] as const,
      },
    ];

    expect(summary(visibleNavigationGroups(items, ['FACTURACION'], false))).toEqual([
      ['clinic', ['/', '/pacientes']],
      ['management', ['/facturas']],
      ['administration', ['/configuracion']],
    ]);
    expect(summary(visibleNavigationGroups(items, ['RECEPCION'], false))).toEqual([
      ['clinic', ['/', '/agenda', '/pacientes']],
      ['administration', ['/configuracion']],
    ]);
  });
});
