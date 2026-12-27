import { Injectable, inject } from '@angular/core';

import { Api } from '../../api/api';
import { listAgendaBlocks } from '../../api/fn/agenda-blocks-controller/list-agenda-blocks';
import { week } from '../../api/fn/opening-hours-controller/week';
import { listPractitionerSchedules } from '../../api/fn/practitioner-schedules-controller/list-practitioner-schedules';
import { AppointmentPlace, AppointmentWarning, warningsOf } from './appointment-warnings';

/** Reads the schedules and the blocks that say whether an appointment is at an unusual time. */
@Injectable({ providedIn: 'root' })
export class AppointmentChecks {
  private readonly api = inject(Api);

  /** Rejects if they cannot be read: then nobody knows, and nothing must be saved. */
  async warnings(place: AppointmentPlace, timeZone: string): Promise<AppointmentWarning[]> {
    const { start, end, practitionerRoleId } = place;
    const [openingHours, schedules, blocks] = await Promise.all([
      this.api.invoke(week, {}),
      this.api.invoke(listPractitionerSchedules, { practitionerRoleId }),
      this.api.invoke(listAgendaBlocks, {
        from: new Date(start).toISOString(),
        to: new Date(end).toISOString(),
      }),
    ]);
    return warningsOf(place, { timeZone, now: Date.now(), openingHours, schedules, blocks });
  }
}
