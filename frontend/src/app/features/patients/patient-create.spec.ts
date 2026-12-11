import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router, provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { ActiveClinic } from '../../core/clinic/active-clinic';
import { provideDates } from '../../shared/forms/dates';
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
        provideDates(),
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

  it('is a form page: one h1 from the page header, and the form inside the form-width page', async () => {
    const fixture = TestBed.createComponent(PatientCreate);
    fixture.detectChanges();
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;

    const headings = root.querySelectorAll('h1');
    expect(headings).toHaveLength(1);
    expect(headings[0].closest('app-page-header')).not.toBeNull();
    expect(headings[0].textContent?.trim()).toBe(es.patients.form.createTitle);

    const page = root.querySelector('app-page') as HTMLElement;
    expect(page.getAttribute('data-width')).toBe('form');
    expect(page.contains(root.querySelector('app-patient-form'))).toBe(true);
    expect(page.contains(headings[0])).toBe(true);
  });

  it('has the breadcrumbs of the header: the list, then this page', async () => {
    const fixture = TestBed.createComponent(PatientCreate);
    fixture.detectChanges();
    await fixture.whenStable();
    const root = fixture.nativeElement as HTMLElement;

    const nav = root.querySelector('app-page-header nav') as HTMLElement;
    expect(nav.getAttribute('aria-label')).toBe(es.layout.page.breadcrumbs);
    const [list, current] = [
      ...nav.querySelectorAll('ol.page-breadcrumbs a'),
    ] as HTMLAnchorElement[];
    expect(list.textContent?.trim()).toBe(es.patients.list.title);
    expect(list.getAttribute('href')).toBe('/pacientes');
    expect(current.textContent?.trim()).toBe(es.patients.form.createTitle);
    expect(current.getAttribute('aria-current')).toBe('page');
  });
});
