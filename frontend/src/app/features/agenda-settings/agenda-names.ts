import { Injectable, computed, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { TranslocoService } from '@jsverse/transloco';

import { LocationDetails } from '../../api/models/location-details';
import { PractitionerDetails } from '../../api/models/practitioner-details';

/**
 * The practitioners and rooms of the clinic, the inactive ones too: blocks and appointments only
 * carry their identifiers. `AgendaBlocks` provides it and fills it.
 */
@Injectable()
export class AgendaNames {
  private readonly transloco = inject(TranslocoService);
  /** The translations may arrive later: the names computed with them follow. */
  private readonly texts = toSignal(this.transloco.selectTranslation());

  readonly practitioners = signal<readonly PractitionerDetails[]>([]);
  readonly rooms = signal<readonly LocationDetails[]>([]);

  private readonly practitionerNames = computed(
    () => new Map(this.practitioners().map(({ id, displayName }) => [id, displayName])),
  );
  private readonly roomNames = computed(
    () => new Map(this.rooms().map(({ id, name }) => [id, name])),
  );

  practitioner(id: string | undefined): string {
    return this.practitionerNames().get(id) ?? this.text('agenda.unknownPractitioner');
  }

  room(id: string | null | undefined): string {
    // The backend sends null for an appointment without a room.
    return id
      ? (this.roomNames().get(id) ?? this.text('agenda.unknownRoom'))
      : this.text('agenda.noRoom');
  }

  text(key: string, params?: Record<string, unknown>): string {
    this.texts();
    return this.transloco.translate(key, params);
  }
}
