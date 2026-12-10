import { ComponentFixture, TestBed } from '@angular/core/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { PatientClinicalDetails } from '../../api/models/patient-clinical-details';
import { AllergyAlert } from './allergy-alert';
import { LoadState } from '../../shared/state/load-state';

// Invented data only.
const WITH_ALLERGIES: PatientClinicalDetails = {
  allergyStatus: 'ALLERGIES',
  allergies: [
    { id: 'a1', substance: 'Penicilina', severity: 'SEVERE' },
    { id: 'a2', substance: 'Látex', severity: 'UNKNOWN' },
    { id: 'a3', substance: 'Polen', severity: 'MILD' },
  ],
};

describe('AllergyAlert', () => {
  let fixture: ComponentFixture<AllergyAlert>;

  beforeEach(() => {
    TestBed.configureTestingModule({ imports: [AllergyAlert, translocoTesting()] });
  });

  async function render(
    state: LoadState,
    clinical: PatientClinicalDetails | null = null,
  ): Promise<HTMLElement> {
    fixture = TestBed.createComponent(AllergyAlert);
    fixture.componentRef.setInput('state', state);
    fixture.componentRef.setInput('clinical', clinical);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('shows severe allergies as an error and those of unknown severity as a warning', async () => {
    const root = await render('ready', WITH_ALLERGIES);

    const error = root.querySelector('.alert--error') as HTMLElement;
    expect(error.textContent).toContain(es.patients.alert.severe);
    expect(error.textContent).toContain('Penicilina');
    expect(error.textContent).not.toContain('Látex');

    const warning = root.querySelector('.alert--warning') as HTMLElement;
    expect(warning.textContent).toContain(es.patients.alert.unknownSeverity);
    expect(warning.textContent).toContain('Látex');

    expect(root.textContent).toContain(`${es.patients.alert.others} Polen`);
    expect(root.textContent).not.toContain(es.patients.alert.unknown);
  });

  it('warns that nobody has recorded whether the patient has allergies', async () => {
    const root = await render('ready', { allergyStatus: 'UNKNOWN', allergies: [] });

    const warning = root.querySelector('.alert--warning') as HTMLElement;
    expect(warning.textContent).toContain(es.patients.alert.unknown);
    expect(warning.textContent).toContain(es.patients.alert.unknownDetail);
    expect(root.querySelector('.alert--error')).toBeNull();
  });

  it('says plainly that the patient has no known allergies', async () => {
    const root = await render('ready', { allergyStatus: 'NO_KNOWN_ALLERGIES', allergies: [] });

    expect(root.querySelector('.alert')).toBeNull();
    expect(root.textContent).toContain(es.patients.alert.none);
  });

  it('never leaves the header empty when the allergies could not be loaded', async () => {
    const root = await render('failed');
    const retried = vi.fn();
    fixture.componentInstance.retry.subscribe(retried);

    const warning = root.querySelector('[role="alert"]') as HTMLElement;
    expect(warning.classList.contains('alert--error')).toBe(true);
    expect(warning.textContent).toContain(es.patients.alert.failed);
    warning.querySelector('button')!.click();
    expect(retried).toHaveBeenCalled();
  });

  it('explains a refusal without offering to try again', async () => {
    const root = await render('forbidden');

    expect(root.querySelector('[role="alert"]')?.textContent).toContain(es.patients.alert.failed);
    expect(root.querySelector('button')).toBeNull();
  });

  it('shows each warning as a notice of the layout system, never with a box of its own', async () => {
    const root = await render('ready', WITH_ALLERGIES);

    const boxes = [...root.querySelectorAll('app-alert .alert')];
    expect(boxes.map((box) => box.className)).toEqual([
      'alert alert--error',
      'alert alert--warning',
    ]);
    // Warnings are statuses and errors alerts, as app-alert does for every screen.
    expect(boxes.map((box) => box.getAttribute('role'))).toEqual(['alert', 'status']);
    expect(root.querySelector('[class*="allergy-alert__box"]')).toBeNull();
  });

  it('keeps the lines of the allergies that need no notice as plain text, not as a box', async () => {
    const root = await render('ready', {
      allergyStatus: 'ALLERGIES',
      allergies: [{ id: 'a3', substance: 'Polen', severity: 'MILD' }],
    });

    expect(root.querySelector('app-alert')).toBeNull();
    expect(root.querySelector('.allergy-alert__quiet')?.textContent).toContain('Polen');
  });

  it('announces that the allergies are loading as a status, without a box', async () => {
    const root = await render('loading');

    expect(root.querySelector('app-alert')).toBeNull();
    expect(root.querySelector('[role="status"]')?.textContent).toContain(es.patients.alert.loading);
  });

  it('keeps the named region «Aviso de alergias», for screen readers and the end-to-end tests', async () => {
    const root = await render('ready', WITH_ALLERGIES);

    expect(root.querySelector('section')?.getAttribute('aria-label')).toBe(es.patients.alert.label);
  });
});
