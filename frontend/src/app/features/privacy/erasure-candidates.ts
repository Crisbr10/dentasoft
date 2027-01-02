import { HttpErrorResponse } from '@angular/common/http';
import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  OnInit,
  computed,
  inject,
  output,
  signal,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatDialog } from '@angular/material/dialog';
import { TranslocoPipe, TranslocoService } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { blockPatients } from '../../api/fn/patient-erasures-controller/block-patients';
import { listErasureCandidates } from '../../api/fn/patient-erasures-controller/list-erasure-candidates';
import { ErasureCandidate } from '../../api/models/erasure-candidate';
import { confirm } from '../../shared/dialogs/confirm-dialog';
import { FailureMessage } from '../../shared/forms/failure-message';
import { SaveFailure, toActionFailure } from '../../shared/forms/save-failure';
import { Alert } from '../../shared/layout/alert';
import { FormSection } from '../../shared/layout/form-section';
import { LoadState, failedState } from '../../shared/state/load-state';
import { TabState } from '../../shared/state/tab-state';

/**
 * The patients whose retention period has expired and who may be blocked (M04-T08, S5, S8): the
 * first of the two steps of an erasure. An administrator picks some and confirms; nothing is ever
 * blocked by itself. Blocking cannot be undone from the application: the patient disappears for the
 * whole clinic and, if still active, is deactivated, so the confirmation says so. The server blocks
 * all or none: a patient who stopped being eligible (a new appointment, a legal hold) makes it
 * answer 409, which is shown as it explains it, and the list is read again. With nobody ticked,
 * blocking only says so: it ticks nobody, asks nothing and leaves the focus on the button (M00-T30).
 */
@Component({
  selector: 'app-erasure-candidates',
  imports: [
    Alert,
    DatePipe,
    FailureMessage,
    FormSection,
    MatButtonModule,
    MatCheckboxModule,
    TabState,
    TranslocoPipe,
  ],
  templateUrl: './erasure-candidates.html',
  styleUrl: './privacy-block.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ErasureCandidates implements OnInit {
  private readonly api = inject(Api);
  private readonly dialog = inject(MatDialog);
  private readonly transloco = inject(TranslocoService);

  /** Some patients were blocked: the list of blocked patients has changed. */
  readonly blocked = output<void>();

  protected readonly state = signal<LoadState>('loading');
  protected readonly candidates = signal<readonly ErasureCandidate[]>([]);
  /** The ids of the patients ticked. */
  protected readonly selected = signal<ReadonlySet<string>>(new Set());
  protected readonly working = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  /** Blocking was pressed with nobody ticked; until somebody is. */
  private readonly nobodyChosen = signal(false);
  protected readonly shownFailure = computed<SaveFailure | null>(() =>
    this.nobodyChosen()
      ? {
          kind: 'problem',
          title: null,
          detail: this.transloco.translate('privacy.candidates.chooseOne'),
        }
      : this.failure(),
  );
  protected readonly done = signal<number | null>(null);

  protected readonly allSelected = computed(
    () => this.candidates().length > 0 && this.selected().size === this.candidates().length,
  );
  protected readonly someSelected = computed(() => this.selected().size > 0 && !this.allSelected());

  ngOnInit(): void {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.state.set('loading');
    this.failure.set(null);
    try {
      this.show(await this.api.invoke(listErasureCandidates, {}));
    } catch (error) {
      this.state.set(failedState(error));
    }
  }

  protected name(candidate: ErasureCandidate): { family?: string; given?: string } {
    return { family: candidate.familyName, given: candidate.givenName };
  }

  protected isSelected(candidate: ErasureCandidate): boolean {
    return this.selected().has(candidate.patientId ?? '');
  }

  protected toggle(candidate: ErasureCandidate, checked: boolean): void {
    const id = candidate.patientId;
    if (!id) {
      return;
    }
    this.nobodyChosen.set(false);
    this.selected.update((current) => {
      const next = new Set(current);
      if (checked) {
        next.add(id);
      } else {
        next.delete(id);
      }
      return next;
    });
  }

  protected toggleAll(checked: boolean): void {
    this.nobodyChosen.set(false);
    this.selected.set(
      checked
        ? new Set(this.candidates().flatMap((candidate) => candidate.patientId ?? []))
        : new Set(),
    );
  }

  protected async block(): Promise<void> {
    if (this.working()) {
      return;
    }
    const chosen = this.candidates().filter((candidate) => this.isSelected(candidate));
    if (chosen.length === 0) {
      this.failure.set(null);
      this.done.set(null);
      this.nobodyChosen.set(true);
      return;
    }
    const one = chosen.length === 1 ? chosen[0] : null;
    const confirmed = await confirm(this.dialog, {
      titleKey: 'privacy.candidates.confirm.title',
      messageKey: one
        ? 'privacy.candidates.confirm.messageOne'
        : 'privacy.candidates.confirm.messageMany',
      messageParams: one
        ? {
            name: [one.givenName, one.familyName].filter(Boolean).join(' '),
            record: one.recordNumber,
          }
        : { count: chosen.length },
      confirmKey: 'privacy.candidates.confirm.action',
    });
    if (!confirmed) {
      return;
    }
    this.working.set(true);
    this.failure.set(null);
    this.done.set(null);
    try {
      const records = await this.api.invoke(blockPatients, {
        body: { patientIds: chosen.flatMap((candidate) => candidate.patientId ?? []) },
      });
      this.done.set(records.length);
      this.blocked.emit();
      await this.refresh();
    } catch (error) {
      this.failure.set(toActionFailure(error));
      // Someone is no longer eligible (409) or gone (404): the list on screen is out of date.
      if (error instanceof HttpErrorResponse && (error.status === 404 || error.status === 409)) {
        await this.refresh();
      }
    } finally {
      this.working.set(false);
    }
  }

  /** Reads the list again after a change, without going through «loading» or hiding the outcome. */
  private async refresh(): Promise<void> {
    try {
      this.show(await this.api.invoke(listErasureCandidates, {}));
    } catch {
      // What is shown stays; the outcome of the action is already said.
    }
  }

  private show(candidates: ErasureCandidate[]): void {
    this.nobodyChosen.set(false);
    this.candidates.set(candidates);
    // Only what is still in the list stays ticked.
    const present = new Set(candidates.flatMap((candidate) => candidate.patientId ?? []));
    this.selected.update((current) => new Set([...current].filter((id) => present.has(id))));
    this.state.set(candidates.length > 0 ? 'ready' : 'empty');
  }
}
