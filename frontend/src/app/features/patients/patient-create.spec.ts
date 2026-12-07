import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router, provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { ActiveClinic } from '../../core/clinic/active-clinic';
import { PatientCreate } from './patient-create';
import { PatientForm } from './patient-form';

describe('PatientCreate', () => {
  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [PatientCreate, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ApiConfiguration, useValue: { rootUrl: 'https://api.dentasoft.test' } },
        { provide: ActiveClinic, useValue: { roles: signal(['RECEPCION']), id: signal('c-1') } },
      ],
    });
  });

  it('opens the new patient’s record by its id, and goes back to the list on cancel', async () => {
    const router = TestBed.inject(Router);
    const navigate = vi.spyOn(router, 'navigate').mockResolvedValue(true);
    const fixture = TestBed.createComponent(PatientCreate);
    fixture.detectChanges();
    await fixture.whenStable();

    expect((fixture.nativeElement as HTMLElement).querySelector('h1')?.textContent).toContain(
      es.patients.form.createTitle,
    );
    const form = fixture.debugElement.query(By.directive(PatientForm))
      .componentInstance as PatientForm;
    form.saved.emit({ id: 'new-id', givenName: 'Lucía', familyName: 'Inventada' });
    expect(navigate).toHaveBeenCalledWith(['/pacientes', 'new-id']);

    form.cancelled.emit();
    expect(navigate).toHaveBeenLastCalledWith(['/pacientes']);
  });
});
