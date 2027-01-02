import { ChangeDetectionStrategy, Component } from '@angular/core';
import { TranslocoPipe } from '@jsverse/transloco';

import { BlockedPatients } from './blocked-patients';
import { ConsentPurposes } from './consent-purposes';
import { ErasureBlockingPeriod } from './erasure-blocking-period';
import { ErasureCandidates } from './erasure-candidates';
import { LegalTexts } from './legal-texts';
import { PatientExport } from './patient-export';
import { RetentionPeriod } from './retention-period';

/**
 * «Privacidad y RGPD» of the configuration area (M04-T07, M04-T08): the clinic's legal texts for
 * each consent purpose, the purposes it offers, its retention period, the erasure of the patients
 * whose period has expired (the blocking period, who may be blocked and who is blocked) and the
 * export of a patient's data. Only ADMIN_CLINICA sees it (docs/plan/configuracion.md); every
 * endpoint behind it checks the role itself. Each block reads and saves its own data, so one that
 * fails leaves the others usable. The few that depend on another are told by it: the two that save
 * the clinic's settings hand each other the version they saved, blocking patients and setting the
 * blocking period refresh the list of blocked ones, and that list leads to the blocking period while it is not set.
 */
@Component({
  selector: 'app-privacy-home',
  imports: [
    BlockedPatients,
    ConsentPurposes,
    ErasureBlockingPeriod,
    ErasureCandidates,
    LegalTexts,
    PatientExport,
    RetentionPeriod,
    TranslocoPipe,
  ],
  template: `
    <h2>{{ 'privacy.title' | transloco }}</h2>
    <p>{{ 'privacy.intro' | transloco }}</p>

    <div class="privacy-home__blocks">
      <app-legal-texts />
      <app-consent-purposes />
      <app-retention-period #retention (saved)="blocking.adopt($event)" />
      <app-erasure-blocking-period
        #blocking
        (saved)="retention.adopt($event); blockedPatients.reload()"
      />
      <app-erasure-candidates (blocked)="blockedPatients.reload()" />
      <app-blocked-patients #blockedPatients (periodWanted)="blocking.goTo()" />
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
