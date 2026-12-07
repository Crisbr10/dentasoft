import { ChangeDetectionStrategy, Component } from '@angular/core';
import { TranslocoPipe } from '@jsverse/transloco';

import { ConsentPurposes } from './consent-purposes';
import { LegalTexts } from './legal-texts';

/**
 * «Privacidad y RGPD» of the configuration area (M04-T07): the clinic's legal texts for each
 * consent purpose, the purposes it offers, its retention period and the export of a patient's
 * data. Only ADMIN_CLINICA sees it (docs/plan/configuracion.md); every endpoint behind it checks
 * the role itself. Each block reads and saves its own data, so one that fails leaves the others
 * usable.
 */
@Component({
  selector: 'app-privacy-home',
  imports: [ConsentPurposes, LegalTexts, TranslocoPipe],
  template: `
    <h2>{{ 'privacy.title' | transloco }}</h2>
    <p>{{ 'privacy.intro' | transloco }}</p>

    <section class="privacy-home__block" [attr.aria-labelledby]="'privacy-texts-title'">
      <app-legal-texts />
    </section>
    <section class="privacy-home__block" [attr.aria-labelledby]="'privacy-purposes-title'">
      <app-consent-purposes />
    </section>
  `,
  styles: `
    .privacy-home__block + .privacy-home__block {
      margin-block-start: var(--ds-space-8);
      padding-block-start: var(--ds-space-4);
      border-block-start: var(--ds-border-width) solid var(--mat-sys-outline-variant);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PrivacyHome {}
