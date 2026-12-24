import { AbstractControl, ValidationErrors } from '@angular/forms';

import { ScheduleSlot } from '../../api/models/schedule-slot';
import { Slot } from '../../api/models/slot';
import { ClinicRole, hasAnyRole } from '../../core/clinic/active-clinic';
import { DayOfWeek, wallClock } from '../clinic/clinic-rules';

/** Who may have a practitioner record of their own, and with it a schedule to manage. */
export const CLINICAL_ROLES: readonly ClinicRole[] = ['ODONTOLOGO', 'HIGIENISTA'];

/**
 * Whether the user changes a practitioner's weekly schedule, as the backend decides it
 * (`PractitionerSchedules`, ADR 0040): ADMIN_CLINICA everyone's, and a dentist or hygienist their
 * own. Reception manages the blocks, not the schedules. Only for what the screen shows.
 */
export function managesSchedule(
  roles: readonly ClinicRole[],
  ownId: string | null,
  practitionerId: string | null,
): boolean {
  return (
    practitionerId !== null &&
    (hasAnyRole(roles, ['ADMIN_CLINICA']) ||
      (hasAnyRole(roles, CLINICAL_ROLES) && ownId === practitionerId))
  );
}

/** A slot that ends after it starts; both `HH:mm`, which sort as text. */
export function scheduleTimes(slot: AbstractControl): ValidationErrors | null {
  const start = wallClock(slot.get('startTime')?.value as string | null);
  const end = wallClock(slot.get('endTime')?.value as string | null);
  return start === '' || end === '' || start < end ? null : { endsBeforeStart: true };
}

/** Whether its last day is before `today`, both `yyyy-mm-dd` days of the clinic. */
export function expired(slot: ScheduleSlot, today: string): boolean {
  return !!slot.validTo && slot.validTo < today;
}

/** The clinic's opening hours on a day, in the order it opens; none if it is closed. */
export function openingOn(
  hours: readonly Slot[],
  day: DayOfWeek,
): readonly { readonly opening: string; readonly closing: string }[] {
  return hours
    .filter((slot) => slot.dayOfWeek === day)
    .map((slot) => ({
      opening: wallClock(slot.openingTime),
      closing: wallClock(slot.closingTime),
    }))
    .sort((a, b) => a.opening.localeCompare(b.opening));
}
