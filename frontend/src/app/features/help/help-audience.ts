import { Injectable, computed, effect, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { OidcSecurityService } from 'angular-auth-oidc-client';
import { map } from 'rxjs';

import { Session } from '../../core/auth/session';
import { ActiveClinic, CLINIC_ROLES, ClinicRole } from '../../core/clinic/active-clinic';
import { GuideSection } from './guide-model';

/** Which sections go first for each role (docs/guia/diseno.md); the rest keep the index's order. */
const FIRST: Readonly<Record<ClinicRole, readonly string[]>> = {
  ADMIN_CLINICA: ['primeros-pasos', 'configuracion'],
  ODONTOLOGO: ['agenda', 'pacientes'],
  HIGIENISTA: ['agenda', 'pacientes'],
  RECEPCION: ['agenda', 'pacientes'],
  FACTURACION: ['pacientes'],
};

/** Only this section is for someone who works in no clinic. */
export const PLATFORM_SECTION = 'plataforma';

/**
 * Whom the home of the Help is arranged for. Without a session it asks nobody anything: no request
 * to the API, no Keycloak, and the general home. With one it uses the roles of the active clinic
 * or, before choosing one, those of all of them. It hides nothing: the guide has no data.
 */
@Injectable({ providedIn: 'root' })
export class HelpAudience {
  private readonly clinic = inject(ActiveClinic);
  private readonly session = inject(Session);
  private readonly signedIn = toSignal(
    inject(OidcSecurityService).isAuthenticated$.pipe(
      map(({ isAuthenticated }) => isAuthenticated),
    ),
    { initialValue: false },
  );

  readonly isPlatformAdmin = computed(() => this.signedIn() && this.session.isPlatformAdmin());

  readonly roles = computed<readonly ClinicRole[]>(() => {
    if (!this.signedIn()) {
      return [];
    }
    const clinics = this.clinic.id() ? [this.clinic.current()] : this.clinic.selectable();
    const held = new Set(clinics.flatMap((clinic) => clinic?.roles ?? []));
    return CLINIC_ROLES.filter((role) => held.has(role));
  });

  constructor() {
    effect(() => {
      if (this.signedIn()) {
        // Without the roles the home is the general one, which is good enough: no notice.
        this.clinic.ensureLoaded().catch(() => undefined);
      }
    });
  }

  /** The sections of the home, in order. «Plataforma» is only put forward to whom it is for. */
  arrange(sections: readonly GuideSection[]): readonly GuideSection[] {
    const first = [
      ...(this.isPlatformAdmin() ? [PLATFORM_SECTION] : []),
      ...this.roles().flatMap((role) => FIRST[role]),
    ];
    const place = ({ id }: GuideSection) => (first.includes(id) ? first.indexOf(id) : first.length);
    return sections
      .filter(({ id }) => id !== PLATFORM_SECTION || this.isPlatformAdmin())
      .sort((a, b) => place(a) - place(b));
  }
}
