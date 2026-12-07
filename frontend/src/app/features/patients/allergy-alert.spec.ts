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

    const error = root.querySelector('.allergy-alert__box--error') as HTMLElement;
    expect(error.textContent).toContain(es.patients.alert.severe);
    expect(error.textContent).toContain('Penicilina');
    expect(error.textContent).not.toContain('Látex');

    const warning = root.querySelector('.allergy-alert__box--warning') as HTMLElement;
    expect(warning.textContent).toContain(es.patients.alert.unknownSeverity);
    expect(warning.textContent).toContain('Látex');

    expect(root.textContent).toContain(`${es.patients.alert.others} Polen`);
    expect(root.textContent).not.toContain(es.patients.alert.unknown);
  });

  it('warns that nobody has recorded whether the patient has allergies', async () => {
    const root = await render('ready', { allergyStatus: 'UNKNOWN', allergies: [] });

    const warning = root.querySelector('.allergy-alert__box--warning') as HTMLElement;
    expect(warning.textContent).toContain(es.patients.alert.unknown);
    expect(warning.textContent).toContain(es.patients.alert.unknownDetail);
    expect(root.querySelector('.allergy-alert__box--error')).toBeNull();
  });

  it('says plainly that the patient has no known allergies', async () => {
    const root = await render('ready', { allergyStatus: 'NO_KNOWN_ALLERGIES', allergies: [] });

    expect(root.querySelector('.allergy-alert__box')).toBeNull();
    expect(root.textContent).toContain(es.patients.alert.none);
  });

  it('never leaves the header empty when the allergies could not be loaded', async () => {
    const root = await render('failed');
    const retried = vi.fn();
    fixture.componentInstance.retry.subscribe(retried);

    const warning = root.querySelector('[role="alert"]') as HTMLElement;
    expect(warning.textContent).toContain(es.patients.alert.failed);
    warning.querySelector('button')!.click();
    expect(retried).toHaveBeenCalled();
  });

  it('explains a refusal without offering to try again', async () => {
    const root = await render('forbidden');

    expect(root.querySelector('[role="alert"]')?.textContent).toContain(es.patients.alert.failed);
    expect(root.querySelector('button')).toBeNull();
  });
});
