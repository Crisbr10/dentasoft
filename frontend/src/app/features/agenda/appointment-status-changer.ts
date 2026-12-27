import { Injectable, inject } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';

import { Api } from '../../api/api';
import { assignAppointmentRoom } from '../../api/fn/appointments-controller/assign-appointment-room';
import { changeAppointmentStatus } from '../../api/fn/appointments-controller/change-appointment-status';
import { AppointmentDetails } from '../../api/models/appointment-details';
import { AppointmentSummary } from '../../api/models/appointment-summary';
import { LocationDetails } from '../../api/models/location-details';
import { problemType } from '../../shared/forms/save-failure';
import { AppointmentStatus } from './agenda-grid';
import { MoveResult, PRACTITIONER_BUSY, failed } from './appointment-mover';
import { askRoom } from './arrival-room-dialog';
import { askSpecialCase } from './give-dialogs';

const ROOM_BUSY = 'urn:dentasoft:problem:appointment-room-busy';

/** How an attempt to change the status of an appointment ended. */
export type StatusResult =
  | { readonly kind: 'changed'; readonly appointment: AppointmentDetails }
  | ((
      { readonly kind: 'declined' } | Extract<MoveResult, { readonly kind: 'refused' | 'stale' }>
    ) & {
      /** The appointment with its new room, if that was saved before its status was refused. */
      readonly withRoom: AppointmentDetails | null;
    });

/**
 * Changes the status of an appointment (M06-T05).
 *
 * A missed one freed its slot, so when the patient comes after all it may be taken. If the room is,
 * it asks for another one, or none; if the practitioner is, it offers the special case, with its
 * reason. The room is saved on its own, before the status: if the user stops halfway, it stays.
 */
@Injectable({ providedIn: 'root' })
export class AppointmentStatusChanger {
  private readonly api = inject(Api);
  private readonly dialog = inject(MatDialog);

  /**
   * @param rooms the rooms it may be given
   * @param open whether the screen that asks is still there: without it, no question is shown
   */
  async change(
    appointment: AppointmentSummary,
    status: AppointmentStatus,
    rooms: readonly LocationDetails[],
    open: () => boolean,
  ): Promise<StatusResult> {
    const id = appointment.id ?? '';
    let withRoom: AppointmentDetails | null = null;
    let reason: string | null = null;
    for (;;) {
      const { version = 0, locationId }: AppointmentSummary | AppointmentDetails =
        withRoom ?? appointment;
      try {
        const changed = await this.api.invoke(changeAppointmentStatus, {
          id,
          body: { status, version, ...(reason === null ? {} : { specialCase: { reason } }) },
        });
        return { kind: 'changed', appointment: changed };
      } catch (error) {
        const type = problemType(error);
        if (type === PRACTITIONER_BUSY && reason === null && open()) {
          reason = await askSpecialCase(this.dialog, 'arrive');
          if (reason === null) {
            return { kind: 'declined', withRoom };
          }
        } else if (type === ROOM_BUSY && open()) {
          const room = await askRoom(
            this.dialog,
            rooms.filter((candidate) => candidate.id !== locationId),
          );
          if (room === null) {
            return { kind: 'declined', withRoom };
          }
          try {
            withRoom = await this.api.invoke(assignAppointmentRoom, {
              id,
              body: { version, ...(room.id === null ? {} : { locationId: room.id }) },
            });
          } catch (refused) {
            return { ...failed(refused), withRoom };
          }
        } else {
          return { ...failed(error), withRoom };
        }
      }
    }
  }
}
