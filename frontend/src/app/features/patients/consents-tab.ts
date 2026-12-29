import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  computed,
  effect,
  inject,
  input,
  signal,
  untracked,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { listConsentTexts } from '../../api/fn/consent-texts-controller/list-consent-texts';
import { getPatientConsentHistory } from '../../api/fn/patient-consents-controller/get-patient-consent-history';
import { getPatientConsents } from '../../api/fn/patient-consents-controller/get-patient-consents';
import { grantConsent } from '../../api/fn/patient-consents-controller/grant-consent';
import { revokeConsent } from '../../api/fn/patient-consents-controller/revoke-consent';
import { ConsentGrantRequest } from '../../api/models/consent-grant-request';
import { ConsentRecordDetails } from '../../api/models/consent-record-details';
import { ConsentStatus } from '../../api/models/consent-status';
import { ConsentTextDetails } from '../../api/models/consent-text-details';
import { ActiveClinic, hasAnyRole } from '../../core/clinic/active-clinic';
import { askReason } from '../../shared/dialogs/reason-dialog';
import { FailureMessage } from '../../shared/forms/failure-message';
import { SaveFailure, toActionFailure } from '../../shared/forms/save-failure';
import { trackUnsaved } from '../../shared/forms/unsaved-changes';
import { LoadState, failedState } from '../../shared/state/load-state';
import { CONSENT_GRANTERS } from './patient-roles';
import { onReturn } from '../../shared/state/on-return';
import { TabState } from '../../shared/state/tab-state';

type ObtainedVia = ConsentGrantRequest['obtainedVia'];

const OBTAINED_VIA: readonly ObtainedVia[] = ['IN_PERSON', 'PAPER', 'PHONE', 'TABLET', 'WEB'];

/**
 * Whether the patient agrees to be contacted, for each purpose and channel. Recording a consent
 * shows the clinic's legal text for that purpose (in the patient's language when there is one) and
 * asks how it was obtained; any role may record a revocation, which counts at once. Minors under 14
 * need a guardian, which this screen cannot choose yet: the backend explains it. A purpose the
 * clinic does not offer is never granted, but a grant of it can still be revoked (ADR 0031).
 */
@Component({
  selector: 'app-consents-tab',
  imports: [DatePipe, FailureMessage, MatButtonModule, TabState, TranslocoPipe],
  templateUrl: './consents-tab.html',
  styleUrl: './consents-tab.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ConsentsTab {
  private readonly api = inject(Api);
  private readonly clinic = inject(ActiveClinic);
  private readonly dialog = inject(MatDialog);
  private readonly destroyRef = inject(DestroyRef);

  readonly patientId = input.required<string>();
  /** The patient's language, to choose the version of the legal text. */
  readonly language = input<string | undefined>(undefined);

  /** Whether its tab is the one on the screen: coming back to it reads the data again (#296). */
  readonly active = input(true);

  private readonly track = trackUnsaved();

  protected readonly canGrant = computed(() => hasAnyRole(this.clinic.roles(), CONSENT_GRANTERS));

  protected readonly state = signal<LoadState>('loading');
  protected readonly consents = signal<readonly ConsentStatus[]>([]);
  private readonly texts = signal<readonly ConsentTextDetails[]>([]);

  protected readonly busy = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  protected readonly outcome = signal<string | null>(null);

  protected readonly historyState = signal<LoadState | null>(null);
  protected readonly history = signal<readonly ConsentRecordDetails[]>([]);

  constructor() {
    effect(() => {
      this.patientId();
      untracked(() => void this.load());
    });
    onReturn(this.active, () => {
      // A change on its way reads the consents again itself.
      if (!this.busy()) {
        void this.load();
        if (this.historyState() !== null) {
          void this.loadHistory();
        }
      }
    });
  }

  protected async load(): Promise<void> {
    this.state.set('loading');
    try {
      const [consents, texts] = await Promise.all([
        this.api.invoke(getPatientConsents, { patientId: this.patientId() }),
        // Only the roles that record consents may read the legal texts.
        this.canGrant() ? this.api.invoke(listConsentTexts, {}) : Promise.resolve([]),
      ]);
      this.consents.set(consents.consents ?? []);
      this.texts.set(texts);
      this.state.set(this.consents().length > 0 ? 'ready' : 'empty');
    } catch (error) {
      this.state.set(failedState(error));
    }
  }

  /**
   * Whether the consent can be revoked: when it allows contacting the patient, and also when the
   * clinic no longer offers its purpose but the last record is a grant, which would count again if
   * the clinic offered the purpose again (ADR 0031). Withdrawing is always the patient's right.
   */
  protected canRevoke(consent: ConsentStatus): boolean {
    return (
      consent.allowed === true ||
      (consent.offered === false && consent.current?.action === 'GRANTED')
    );
  }

  /** The newest legal text of the purpose: in the patient's language, else in any. */
  protected textFor(purpose: ConsentStatus['purpose']): ConsentTextDetails | undefined {
    const ofPurpose = this.texts().filter((text) => text.purpose === purpose);
    return ofPurpose.find((text) => text.language === this.language()) ?? ofPurpose[0];
  }

  protected async grant(consent: ConsentStatus): Promise<void> {
    const text = this.textFor(consent.purpose);
    if (!text?.id || !consent.purpose || !consent.channel) {
      return;
    }
    const via = await askReason(this.dialog, {
      titleKey: 'patients.consents.grant.title',
      messageKey: 'patients.consents.grant.message',
      messageParams: { text: text.body, version: text.version },
      reasons: OBTAINED_VIA,
      reasonKeyPrefix: 'patients.consents.via.',
      labelKey: 'patients.consents.viaLabel',
      confirmKey: 'patients.consents.grant.confirm',
    });
    if (via === null) {
      return;
    }
    const { purpose, channel } = consent;
    await this.act('patients.consents.granted', () =>
      this.track(
        this.api.invoke(grantConsent, {
          patientId: this.patientId(),
          body: { purpose, channel, obtainedVia: via, consentTextId: text.id! },
        }),
      ),
    );
  }

  protected async revoke(consent: ConsentStatus): Promise<void> {
    if (!consent.purpose || !consent.channel) {
      return;
    }
    const via = await askReason(this.dialog, {
      titleKey: 'patients.consents.revoke.title',
      messageKey: 'patients.consents.revoke.message',
      reasons: OBTAINED_VIA,
      reasonKeyPrefix: 'patients.consents.via.',
      labelKey: 'patients.consents.viaLabel',
      confirmKey: 'patients.consents.revoke.confirm',
    });
    if (via === null) {
      return;
    }
    const { purpose, channel } = consent;
    await this.act('patients.consents.revoked', () =>
      this.track(
        this.api.invoke(revokeConsent, {
          patientId: this.patientId(),
          body: { purpose, channel, obtainedVia: via },
        }),
      ),
    );
  }

  protected async loadHistory(): Promise<void> {
    this.historyState.set('loading');
    try {
      const history = await this.api.invoke(getPatientConsentHistory, {
        patientId: this.patientId(),
      });
      this.history.set(history);
      this.historyState.set(history.length > 0 ? 'ready' : 'empty');
    } catch (error) {
      this.historyState.set(failedState(error));
    }
  }

  private async act(outcomeKey: string, change: () => Promise<unknown>): Promise<void> {
    this.busy.set(true);
    this.failure.set(null);
    this.outcome.set(null);
    try {
      await change();
      if (this.destroyRef.destroyed) {
        // The user has left the record: reading it again would only be one more audited read.
        return;
      }
      this.outcome.set(outcomeKey);
      const statuses = await this.api.invoke(getPatientConsents, { patientId: this.patientId() });
      this.consents.set(statuses.consents ?? []);
      if (this.historyState() !== null) {
        await this.loadHistory();
      }
    } catch (error) {
      this.failure.set(toActionFailure(error));
    } finally {
      this.busy.set(false);
    }
  }
}
