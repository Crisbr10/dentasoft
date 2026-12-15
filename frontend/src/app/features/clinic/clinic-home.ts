import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { TranslocoPipe } from '@jsverse/transloco';

import { ConfigurationSections } from '../configuration/configuration-sections';
import { ClinicDataForm } from './clinic-data-form';
import { ClinicLocations } from './clinic-locations';
import { ClinicLogo } from './clinic-logo';
import { ClinicSettingsForm } from './clinic-settings-form';
import { OpeningHoursForm } from './opening-hours-form';

/**
 * «Clínica» of the configuration area (M01-T06, M01-T10): the active clinic's data and time zone,
 * its logo (M05-T06), its settings, its opening hours and its treatment rooms. Each block reads and saves its own
 * data, so one that fails leaves the others usable. ADMIN_CLINICA (access EDIT) edits them; the
 * other roles (access VIEW) see them, which the backend also allows them and nothing more.
 */
@Component({
  selector: 'app-clinic-home',
  imports: [
    ClinicDataForm,
    ClinicLocations,
    ClinicLogo,
    ClinicSettingsForm,
    OpeningHoursForm,
    TranslocoPipe,
  ],
  template: `
    <h2>{{ 'clinic.title' | transloco }}</h2>
    <p>{{ (canEdit() ? 'clinic.intro' : 'clinic.introViewOnly') | transloco }}</p>

    <app-clinic-data-form [canEdit]="canEdit()" />
    <app-clinic-logo [canEdit]="canEdit()" />
    <app-clinic-settings-form [canEdit]="canEdit()" />
    <app-opening-hours-form [canEdit]="canEdit()" />
    <app-clinic-locations [canEdit]="canEdit()" />
  `,
  styles: `
    // Each block is a section with its own title: 32 px apart (DESIGN.md «Layout»).
    app-clinic-data-form,
    app-clinic-logo,
    app-clinic-settings-form,
    app-opening-hours-form {
      display: block;
      margin-block-end: var(--ds-space-8);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ClinicHome {
  private readonly sections = inject(ConfigurationSections);

  protected readonly canEdit = computed(() => this.sections.accessTo('CLINIC') === 'EDIT');
}
