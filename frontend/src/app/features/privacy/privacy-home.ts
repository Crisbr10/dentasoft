import { ChangeDetectionStrategy, Component } from '@angular/core';
import { TranslocoPipe } from '@jsverse/transloco';

import { ConsentPurposes } from './consent-purposes';
import { LegalTexts } from './legal-texts';
import { PatientExport } from './patient-export';
import { RetentionPeriod } from './retention-period';

/**
 * «Privacidad y RGPD» of the configuration area (M04-T07): the clinic's legal texts for each
 * consent purpose, the purposes it offers, its retention period and the export of a patient's
 * data. Only ADMIN_CLINICA sees it (docs/plan/configuracion.md); every endpoint behind it checks
 * the role itself. Each block reads and saves its own data, so one that fails leaves the others
 * usable.
 */
@Component({
  selector: 'app-privacy-home',
  imports: [ConsentPurposes, LegalTexts, PatientExport, RetentionPeriod, TranslocoPipe],
  template: `
    <h2>{{ 'privacy.title' | transloco }}</h2>
    <p>{{ 'privacy.intro' | transloco }}</p>

    <div class="privacy-home__blocks">
      <app-legal-texts />
      <app-consent-purposes />
      <app-retention-period />
      <app-patient-export />
    </div>
  `,
  styles: `
    // The blocks are sections of the page, 32 px apart (DESIGN.md «Layout»).
    .privacy-home__blocks {
      display: grid;
      grid-template-columns: minmax(0, 1fr);
      gap: var(--ds-space-8);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PrivacyHome {}
