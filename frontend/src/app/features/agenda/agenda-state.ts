import { Injectable, inject } from '@angular/core';

import { ActiveClinic } from '../../core/clinic/active-clinic';
import { AgendaView } from '../../core/preferences/agenda-options';

/** What the user is looking at in the agenda. */
export interface AgendaChoices {
  readonly view: AgendaView;
  /** `yyyy-mm-dd`, a day of the clinic. */
  readonly date: string;
  readonly practitionerId: string | null;
  readonly roomId: string | null;
  readonly showCancelled: boolean;
}

/**
 * Where the user left the agenda, so going back from a patient's record shows the same day. In
 * memory only, as the last patient search: a reload opens it again with the user's preferences. It
 * belongs to the clinic it was chosen in.
 */
@Injectable({ providedIn: 'root' })
export class AgendaState {
  private readonly clinic = inject(ActiveClinic);
  private saved: { clinicId: string; choices: AgendaChoices } | null = null;

  restore(): AgendaChoices | null {
    return this.saved !== null && this.saved.clinicId === this.clinic.id()
      ? this.saved.choices
      : null;
  }

  save(choices: AgendaChoices): void {
    const clinicId = this.clinic.id();
    this.saved = clinicId === null ? null : { clinicId, choices };
  }
}
