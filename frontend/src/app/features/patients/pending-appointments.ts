import { PatientPendingAppointments } from '../../api/models/patient-pending-appointments';
import { PendingAppointment } from '../../api/models/pending-appointment';
import { WarnedAppointment } from '../../api/models/warned-appointment';
import { ReasonNotice } from '../../shared/dialogs/reason-dialog';
import { dateIn } from '../../shared/time-grid/zoned-day';

/** The 409s of a deactivation whose appointments are not the ones the user saw (M04-T10). */
export const APPOINTMENTS_CHANGED = 'urn:dentasoft:problem:patient-appointments-changed';
export const APPOINTMENT_UNDER_WAY = 'urn:dentasoft:problem:patient-appointment-under-way';

const DEFAULT_TIME_ZONE = 'Europe/Madrid';

/** When an appointment is: for people, and its day (`yyyy-mm-dd`) for the link to the agenda. */
export interface AppointmentMoment {
  readonly text: string;
  readonly day: string;
}

/** «lunes, 4 de marzo de 2030, 11:00», on the clinic's clock and not on the browser's. */
export function momentsOf(
  appointments: readonly PendingAppointment[] | undefined,
  timeZone: string | undefined,
): AppointmentMoment[] {
  const zone = timeZone ?? DEFAULT_TIME_ZONE;
  const format = new Intl.DateTimeFormat('es-ES', {
    dateStyle: 'full',
    timeStyle: 'short',
    timeZone: zone,
  });
  return (appointments ?? []).map((appointment) => {
    const start = new Date(appointment.startsAt ?? '');
    return { text: format.format(start), day: dateIn(start.getTime(), zone) };
  });
}

/** What the confirmation of a deactivation has to say about the patient's appointments. */
export function deactivationNotices(
  pending: PatientPendingAppointments,
  changed: boolean,
): ReasonNotice[] {
  const notices: ReasonNotice[] = [];
  if (changed) {
    notices.push({ kind: 'info', messageKey: 'patients.deactivation.appointments.changed' });
  }
  const upcoming = momentsOf(pending.upcoming, pending.timeZone);
  if (upcoming.length > 0) {
    notices.push(noticeOf('patients.deactivation.appointments.upcoming', 'warning', upcoming));
  }
  const unclosed = momentsOf(pending.unclosed, pending.timeZone);
  if (unclosed.length > 0) {
    notices.push(noticeOf('patients.deactivation.appointments.unclosed', 'info', unclosed));
  }
  return notices;
}

/** The appointments the user is warned of, which the confirmation sends back. */
export function warnedOf(pending: PatientPendingAppointments): WarnedAppointment[] {
  return (pending.upcoming ?? []).map(({ id, version }) => ({
    id: id ?? '',
    version: version ?? 0,
  }));
}

function noticeOf(
  messageKey: string,
  kind: ReasonNotice['kind'],
  moments: readonly AppointmentMoment[],
): ReasonNotice {
  return {
    kind,
    messageKey,
    messageParams: { count: moments.length },
    items: moments.map(({ text }) => text),
  };
}
