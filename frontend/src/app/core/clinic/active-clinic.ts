import { Injectable, computed, inject, signal } from '@angular/core';

import { Api } from '../../api/api';
import { accept } from '../../api/fn/me-controller/accept';
import { me } from '../../api/fn/me-controller/me';
import { MeResponse } from '../../api/models/me-response';
import { MyClinic } from '../../api/models/my-clinic';
import { MyInvitation } from '../../api/models/my-invitation';
import { PageExit } from '../leaving/page-exit';

/**
 * A role inside a clinic. A member has one or more in each clinic (M02-T13). PLATFORM_ADMIN is
 * not one: it is a realm role of the token.
 */
export type ClinicRole = NonNullable<MyClinic['roles']>[number];

export const CLINIC_ROLES: readonly ClinicRole[] = [
  'ADMIN_CLINICA',
  'ODONTOLOGO',
  'HIGIENISTA',
  'RECEPCION',
  'FACTURACION',
];

/** Whether `held` and `wanted` share at least one role. */
export function hasAnyRole(held: readonly ClinicRole[], wanted: readonly ClinicRole[]): boolean {
  return held.some((role) => wanted.includes(role));
}

/** Survives a page reload in the same tab; logging out clears it with the rest of sessionStorage. */
export const ACTIVE_CLINIC_KEY = 'dentasoft.activeClinicId';

/**
 * The signed-in user's clinics (GET /api/v1/me) and the one they work in. The backend checks
 * the X-Clinic-Id header against the membership on every request (ADR 0015); this store only
 * decides which clinic the app asks for.
 */
@Injectable({ providedIn: 'root' })
export class ActiveClinic {
  private readonly api = inject(Api);
  private readonly exit = inject(PageExit);
  /** The clinic of the invitation just accepted, until the page that lists the clinics goes to it. */
  readonly joined = signal<string | null>(null);
  private readonly me = signal<MeResponse | null>(null);
  private readonly selectedId = signal<string | null>(sessionStorage.getItem(ACTIVE_CLINIC_KEY));
  private loading: Promise<void> | null = null;

  readonly loaded = computed(() => this.me() !== null);
  readonly clinics = computed<readonly MyClinic[]>(() => this.me()?.clinics ?? []);
  readonly invitations = computed<readonly MyInvitation[]>(() => this.me()?.invitations ?? []);
  /** The interface language the user chose, in every clinic; null if they follow the clinic's (M02-T10). */
  readonly language = computed<MeResponse['language'] | null>(() => this.me()?.language ?? null);
  /** Suspended clinics are listed, so the user knows they exist, but cannot be chosen. */
  readonly selectable = computed(() => this.clinics().filter((clinic) => !clinic.suspended));
  readonly current = computed<MyClinic | null>(
    () => this.selectable().find((clinic) => clinic.clinicId === this.selectedId()) ?? null,
  );
  readonly id = computed(() => this.current()?.clinicId ?? null);
  /**
   * The user's roles in the active clinic, as the backend sends them: in ClinicRole order, the same as CLINIC_ROLES
   * (an EnumSet). Empty without one.
   */
  readonly roles = computed<readonly ClinicRole[]>(() => this.current()?.roles ?? []);

  /** Reads /me once; later calls wait for the same read. */
  ensureLoaded(): Promise<void> {
    this.loading ??= this.load().catch((error: unknown) => {
      this.loading = null;
      throw error;
    });
    return this.loading;
  }

  /** Reads /me again. A user with a single clinic gets it chosen without asking. */
  async load(): Promise<void> {
    this.me.set(await this.api.invoke(me));
    const selectable = this.selectable();
    if (!this.current()) {
      this.store(selectable.length === 1 ? (selectable[0].clinicId ?? null) : null);
    }
  }

  /** Works in another clinic. False, and nothing changes, unless it is one of the user's active clinics. */
  select(clinicId: string): boolean {
    if (!this.selectable().some((clinic) => clinic.clinicId === clinicId)) {
      return false;
    }
    this.store(clinicId);
    return true;
  }

  /**
   * After a 403 from the clinic API: reads /me again and says whether the active clinic is still
   * usable. False when the membership ended or the clinic was suspended: the user chooses again.
   */
  async revalidate(): Promise<boolean> {
    const before = this.id();
    await this.load();
    return before !== null && this.id() === before;
  }

  /** One of the user's clinics has a new name (M01-T10): shown at once, without reading /me again. */
  renamed(clinicId: string, name: string): void {
    this.me.update(
      (me) =>
        me && {
          ...me,
          clinics: me.clinics?.map((clinic) =>
            clinic.clinicId === clinicId ? { ...clinic, name } : clinic,
          ),
        },
    );
  }

  /** Accepts an invitation (M02-T05): the clinic is the user's from the next request. */
  async accept(invitationId: string): Promise<void> {
    const invitation = this.invitations().find(({ id }) => id === invitationId);
    await this.api.invoke(accept, { id: invitationId });
    await this.load();
    this.joined.set(invitation?.clinicId ?? null);
  }

  /** Forgets everything, as on logout: the next user of the tab starts from scratch. */
  clear(): void {
    this.joined.set(null);
    this.me.set(null);
    this.loading = null;
    this.store(null);
  }

  private store(clinicId: string | null): void {
    if (clinicId !== this.selectedId()) {
      this.exit.clinicChanged();
    }
    this.selectedId.set(clinicId);
    if (clinicId) {
      sessionStorage.setItem(ACTIVE_CLINIC_KEY, clinicId);
    } else {
      sessionStorage.removeItem(ACTIVE_CLINIC_KEY);
    }
  }
}
