import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { PatientDetails } from '../../api/models/patient-details';
import { PatientForm } from './patient-form';

/** «Nuevo paciente»: the form, and then the new patient's record. */
@Component({
  selector: 'app-patient-create',
  imports: [PatientForm, RouterLink, TranslocoPipe],
  template: `
    <nav class="patient-create__back" [attr.aria-label]="'patients.record.breadcrumb' | transloco">
      <a routerLink="/pacientes">{{ 'patients.record.back' | transloco }}</a>
    </nav>
    <h1>{{ 'patients.form.createTitle' | transloco }}</h1>
    <app-patient-form (saved)="created($event)" (cancelled)="back()" />
  `,
  styles: `
    .patient-create__back {
      margin-block-end: var(--ds-space-2);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PatientCreate {
  private readonly router = inject(Router);

  protected created(patient: PatientDetails): Promise<boolean> {
    return this.router.navigate(['/pacientes', patient.id]);
  }

  protected back(): Promise<boolean> {
    return this.router.navigate(['/pacientes']);
  }
}
