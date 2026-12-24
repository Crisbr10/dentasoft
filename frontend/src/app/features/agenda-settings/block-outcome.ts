import { Injectable, inject, signal } from '@angular/core';

import { BlockedAppointment } from '../../api/models/blocked-appointment';
import { ActiveClinic } from '../../core/clinic/active-clinic';

/**
 * The appointments the last saved block overlaps. The backend only says them when it is saved, so
 * they are kept, in memory only, while the user goes to the agenda to see to them and comes back.
 * They carry no patient, and belong to the clinic they were read in.
 */
@Injectable({ providedIn: 'root' })
export class BlockOutcome {
  private readonly clinic = inject(ActiveClinic);
  private readonly saved = signal<{
    readonly clinicId: string | null;
    readonly appointments: readonly BlockedAppointment[];
  } | null>(null);

  appointments(): readonly BlockedAppointment[] {
    const saved = this.saved();
    return saved !== null && saved.clinicId === this.clinic.id() ? saved.appointments : [];
  }

  keep(appointments: readonly BlockedAppointment[]): void {
    this.saved.set({ clinicId: this.clinic.id(), appointments });
  }

  clear(): void {
    this.saved.set(null);
  }
}
