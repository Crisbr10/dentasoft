import { Injectable, inject } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';

import { Api } from '../../api/api';
import { moveAppointment } from '../../api/fn/appointments-controller/move-appointment';
import { AppointmentDetails } from '../../api/models/appointment-details';
import { AppointmentSummary } from '../../api/models/appointment-summary';
import { VERSION_CONFLICT, problemType, toActionFailure } from '../../shared/forms/save-failure';
import { AppointmentChecks } from './appointment-checks';
import { AppointmentPlace, AppointmentWarning } from './appointment-warnings';
import { askSpecialCase, confirmWarnings } from './give-dialogs';

export const PRACTITIONER_BUSY = 'urn:dentasoft:problem:appointment-practitioner-busy';
const NOT_FOUND = 404;

/** How an attempt to move an appointment ended. */
export type MoveResult =
  | { readonly kind: 'moved'; readonly appointment: AppointmentDetails }
  /** The user did not go on after the warnings. */
  | { readonly kind: 'declined' }
  /** The schedules could not be read, so nothing was sent. */
  | { readonly kind: 'unchecked' }
  /** The backend refused that place: another one may do. */
  | { readonly kind: 'refused'; readonly error: unknown }
  /** The appointment is no longer as it was read, or nobody knows: it has to be read again. */
  | { readonly kind: 'stale'; readonly reason: 'changed' | 'unsure' | 'fixed'; error: unknown };

/** Where an appointment is. */
export function placeOf(
  appointment: Pick<
    AppointmentSummary,
    'startsAt' | 'endsAt' | 'practitionerRoleId' | 'locationId'
  >,
): AppointmentPlace {
  return {
    start: Date.parse(appointment.startsAt ?? ''),
    end: Date.parse(appointment.endsAt ?? ''),
    practitionerRoleId: appointment.practitionerRoleId ?? '',
    // The backend sends null, whatever the generated type says.
    locationId: appointment.locationId ?? null,
  };
}

export function samePlace(a: AppointmentPlace, b: AppointmentPlace): boolean {
  return (
    a.start === b.start &&
    a.end === b.end &&
    a.practitionerRoleId === b.practitionerRoleId &&
    a.locationId === b.locationId
  );
}

/**
 * Moves an appointment to another time, practitioner or room, however the user asked for it: with
 * the mouse, a finger, the keyboard or the form (M06-T05).
 *
 * - It asks first if the new place is in the past, outside the schedules or on a block, which the
 *   backend does not look at (ADR 0040).
 * - If the practitioner is busy, it offers to move it as a special case, with a reason. A busy room
 *   has no way round.
 * - It carries the version that was read, so a request that is repeated never moves it twice.
 */
@Injectable({ providedIn: 'root' })
export class AppointmentMover {
  private readonly api = inject(Api);
  private readonly checks = inject(AppointmentChecks);
  private readonly dialog = inject(MatDialog);

  /** @param open whether the screen that asks is still there: without it, no question is shown */
  async move(
    appointment: AppointmentSummary,
    place: AppointmentPlace,
    timeZone: string,
    open: () => boolean,
  ): Promise<MoveResult> {
    let warnings: readonly AppointmentWarning[];
    try {
      warnings = await this.checks.warnings(place, timeZone);
    } catch {
      return { kind: 'unchecked' };
    }
    if (
      warnings.length > 0 &&
      !(open() && (await confirmWarnings(this.dialog, 'move', warnings)))
    ) {
      return { kind: 'declined' };
    }
    const result = await this.send(appointment, place, null);
    if (result.kind !== 'refused' || problemType(result.error) !== PRACTITIONER_BUSY || !open()) {
      return result;
    }
    const reason = await askSpecialCase(this.dialog, 'move');
    return reason === null ? result : this.send(appointment, place, reason);
  }

  private async send(
    { id, version }: AppointmentSummary,
    place: AppointmentPlace,
    specialReason: string | null,
  ): Promise<MoveResult> {
    try {
      const appointment = await this.api.invoke(moveAppointment, {
        id: id ?? '',
        // Every value, also the ones that do not change: without a room, it is left without one.
        body: {
          practitionerRoleId: place.practitionerRoleId,
          ...(place.locationId === null ? {} : { locationId: place.locationId }),
          startsAt: new Date(place.start).toISOString(),
          endsAt: new Date(place.end).toISOString(),
          version: version ?? 0,
          ...(specialReason === null ? {} : { specialCase: { reason: specialReason } }),
        },
      });
      return { kind: 'moved', appointment };
    } catch (error) {
      return failed(error);
    }
  }
}

/** What a change that failed means for whoever asked for it. */
export function failed(
  error: unknown,
): Extract<MoveResult, { readonly kind: 'refused' | 'stale' }> {
  if (toActionFailure(error).kind === 'unexpected') {
    return { kind: 'stale', reason: 'unsure', error };
  }
  switch (problemType(error)) {
    case VERSION_CONFLICT:
      return { kind: 'stale', reason: 'changed', error };
    case 'urn:dentasoft:problem:appointment-not-movable':
      return { kind: 'stale', reason: 'fixed', error };
    default:
      return (error as { status?: number }).status === NOT_FOUND
        ? { kind: 'stale', reason: 'changed', error }
        : { kind: 'refused', error };
  }
}
