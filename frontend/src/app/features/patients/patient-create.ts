import { ChangeDetectionStrategy, Component, DestroyRef, inject } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { PatientDetails } from '../../api/models/patient-details';
import { UnsavedChanges } from '../../shared/forms/unsaved-changes';
import { Page } from '../../shared/layout/page';
import { PageHeader } from '../../shared/layout/page-header';
import { PatientForm } from './patient-form';

/** «Nuevo paciente»: a form page (DESIGN.md «Maquetación»), and then the new patient's record. */
@Component({
  selector: 'app-patient-create',
  imports: [Page, PageHeader, PatientForm, RouterLink, TranslocoPipe],
  template: `
    <app-page width="form">
      <app-page-header [title]="'patients.form.createTitle' | transloco">
        <ol pageBreadcrumbs class="page-breadcrumbs">
          <li>
            <a routerLink="/pacientes">{{ 'patients.list.title' | transloco }}</a>
          </li>
          <li>
            <a routerLink="." [attr.aria-current]="'page'">{{
              'patients.form.createTitle' | transloco
            }}</a>
          </li>
        </ol>
      </app-page-header>
      <app-patient-form (saved)="created($event)" (cancelled)="back()" />
    </app-page>
  `,
  host: { '(window:beforeunload)': 'unsaved?.warnBeforeUnload($event)' },
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PatientCreate {
  private readonly router = inject(Router);
  protected readonly unsaved = inject(UnsavedChanges, { optional: true });

  constructor() {
    const { unsaved } = this;
    if (unsaved) {
      unsaved.page = { subject: 'create', link: null };
      inject(DestroyRef).onDestroy(() => unsaved.abandon());
    }
  }

  protected async created(patient: PatientDetails): Promise<void> {
    // On their way to another page, waiting for this: they go on to where they were going.
    if (this.unsaved?.leaving()) {
      return;
    }
    await this.router.navigate(['/pacientes', patient.id]);
  }

  protected back(): Promise<boolean> {
    return this.router.navigate(['/pacientes']);
  }
}
