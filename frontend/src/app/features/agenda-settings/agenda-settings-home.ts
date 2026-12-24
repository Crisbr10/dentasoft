import { ChangeDetectionStrategy, Component } from '@angular/core';
import { TranslocoPipe } from '@jsverse/transloco';

import { WeeklySchedule } from './weekly-schedule';

/**
 * «Agenda» of the configuration area (M06-T07): the practitioners' weekly schedules. Every role
 * that works with the agenda opens it, and each block shows what the user may change in it.
 */
@Component({
  selector: 'app-agenda-settings-home',
  imports: [TranslocoPipe, WeeklySchedule],
  template: `
    <h2>{{ 'agendaSettings.title' | transloco }}</h2>
    <p>{{ 'agendaSettings.intro' | transloco }}</p>
    <app-weekly-schedule />
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class AgendaSettingsHome {}
