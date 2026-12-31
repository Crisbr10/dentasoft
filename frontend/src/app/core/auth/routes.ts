/** Pages the session and the guards send the user to. */
export const CLINIC_SELECTOR_ROUTE = '/clinica';

/** The configuration area (M02-T09) and its sections; the platform is one of them. */
export const CONFIGURATION_ROUTE = '/configuracion';

export const PLATFORM_ROUTE = '/configuracion/plataforma';

export const NO_ACCESS_ROUTE = '/configuracion/sin-acceso';

/** The Help (M00-T25): it opens without a session, so nothing takes its reader away from it. */
export const HELP_ROUTE = '/ayuda';

/** Whether an address of the app is one of the Help. */
export function isHelp(path: string): boolean {
  return path === HELP_ROUTE || ['/', '?', '#'].some((next) => path.startsWith(HELP_ROUTE + next));
}
