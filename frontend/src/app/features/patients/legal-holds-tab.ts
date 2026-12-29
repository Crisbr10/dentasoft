import { DatePipe, formatDate } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  LOCALE_ID,
  effect,
  inject,
  input,
  signal,
  untracked,
} from '@angular/core';
import {
  AbstractControl,
  FormControl,
  FormGroup,
  ReactiveFormsModule,
  ValidationErrors,
  Validators,
} from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatRadioModule } from '@angular/material/radio';
import { TranslocoPipe, TranslocoService } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { listLegalHolds } from '../../api/fn/patient-legal-holds-controller/list-legal-holds';
import { placeLegalHold } from '../../api/fn/patient-legal-holds-controller/place-legal-hold';
import { releaseLegalHold } from '../../api/fn/patient-legal-holds-controller/release-legal-hold';
import { LegalHoldDetails } from '../../api/models/legal-hold-details';
import { confirm } from '../../shared/dialogs/confirm-dialog';
import { ControlError } from '../../shared/forms/control-error';
import { FormActions } from '../../shared/forms/form-actions';
import { SaveFailure, toActionFailure, toSaveFailure } from '../../shared/forms/save-failure';
import { trackUnsaved } from '../../shared/forms/unsaved-changes';
import { FormGrid } from '../../shared/layout/form-grid';
import { FormSpan } from '../../shared/layout/form-span';
import { LoadState, failedState } from '../../shared/state/load-state';
import { onReturn } from '../../shared/state/on-return';
import { TabState } from '../../shared/state/tab-state';
import {
  LEGAL_HOLD_NOTE_MAX,
  LEGAL_HOLD_REASONS,
  LEGAL_HOLD_REASON_KEY,
  LegalHoldReason,
} from './legal-holds-reasons';

/** A note of only spaces is no note (the backend refuses it too). */
function notBlank(control: AbstractControl<string>): ValidationErrors | null {
  return control.value.trim() === '' ? { required: true } : null;
}

/**
 * The legal holds of a patient (M04-T08, ADR 0039): a claim, a judicial proceeding or a request of
 * an authority, with its note, that keep the patient from being blocked or destroyed while it is
 * active. Only ADMIN_CLINICA reaches it (the patient record hides the tab from every other role,
 * and the backend refuses them anyway). Placing one needs a reason and a note; releasing one is
 * confirmed first. The notes are the clinic's own text and may name health data: they are shown
 * as plain text, never as HTML.
 */
@Component({
  selector: 'app-legal-holds-tab',
  imports: [
    ControlError,
    DatePipe,
    FormActions,
    FormGrid,
    FormSpan,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    MatRadioModule,
    ReactiveFormsModule,
    TabState,
    TranslocoPipe,
  ],
  templateUrl: './legal-holds-tab.html',
  styleUrl: './legal-holds-tab.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class LegalHoldsTab {
  private readonly api = inject(Api);
  private readonly dialog = inject(MatDialog);
  private readonly destroyRef = inject(DestroyRef);
  private readonly transloco = inject(TranslocoService);
  private readonly locale = inject(LOCALE_ID);

  readonly patientId = input.required<string>();
  /** The record's tab shows the title; the dialog of a blocked patient has its own. */
  readonly showTitle = input(true);

  /** Whether its tab is the one on the screen: coming back to it reads the data again (#296). */
  readonly active = input(true);

  protected readonly reasons = LEGAL_HOLD_REASONS;
  protected readonly reasonKey = LEGAL_HOLD_REASON_KEY;
  protected readonly noteMax = LEGAL_HOLD_NOTE_MAX;

  protected readonly state = signal<LoadState>('loading');
  protected readonly holds = signal<readonly LegalHoldDetails[]>([]);
  /** A hold is being placed or released. */
  protected readonly busy = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  protected readonly outcome = signal<string | null>(null);

  protected readonly form = new FormGroup({
    reason: new FormControl<LegalHoldReason | null>(null, [Validators.required]),
    note: new FormControl('', {
      nonNullable: true,
      validators: [notBlank, Validators.maxLength(LEGAL_HOLD_NOTE_MAX)],
    }),
  });

  private readonly track = trackUnsaved(this.form);

  /** Counts the changes sent: a list read before one of them does not have it. */
  private writes = 0;
  /** A list was not read, or not used, because of a change: it is read once that ends. */
  private outdated = false;

  constructor() {
    effect(() => {
      this.patientId();
      untracked(() => void this.load());
    });
    onReturn(this.active, () => {
      void this.reread();
    });
  }

  protected async load(): Promise<void> {
    this.state.set('loading');
    this.failure.set(null);
    this.outcome.set(null);
    try {
      const holds = await this.api.invoke(listLegalHolds, { patientId: this.patientId() });
      this.holds.set(holds);
      this.state.set(holds.length > 0 ? 'ready' : 'empty');
    } catch (error) {
      this.state.set(failedState(error));
    }
  }

  protected isActive(hold: LegalHoldDetails): boolean {
    return !hold.releasedAt;
  }

  protected async place(): Promise<void> {
    const { reason, note } = this.form.getRawValue();
    this.outcome.set(null);
    if (this.form.invalid || reason === null) {
      return;
    }
    this.startWrite();
    this.failure.set(null);
    try {
      const placed = await this.track(
        this.api.invoke(placeLegalHold, {
          patientId: this.patientId(),
          body: { reason, note: note.trim() },
        }),
        this.form,
      );
      this.holds.update((holds) => [...holds, placed]);
      this.state.set('ready');
      this.form.reset();
      this.outcome.set('patients.legalHolds.place.placed');
    } catch (error) {
      this.failure.set(toSaveFailure(this.form, error));
    } finally {
      this.endWrite();
    }
  }

  protected async release(hold: LegalHoldDetails): Promise<void> {
    if (!hold.id || !hold.reason) {
      return;
    }
    const confirmed = await confirm(this.dialog, {
      titleKey: 'patients.legalHolds.release.confirm.title',
      messageKey: 'patients.legalHolds.release.confirm.message',
      messageParams: {
        reason: this.transloco.translate(LEGAL_HOLD_REASON_KEY + hold.reason),
        date: this.day(hold.createdAt),
      },
      confirmKey: 'patients.legalHolds.release.confirm.action',
    });
    if (!confirmed) {
      return;
    }
    this.startWrite();
    this.failure.set(null);
    this.outcome.set(null);
    try {
      const released = await this.track(
        this.api.invoke(releaseLegalHold, {
          patientId: this.patientId(),
          holdId: hold.id,
        }),
      );
      this.holds.update((holds) => holds.map((held) => (held.id === hold.id ? released : held)));
      this.outcome.set('patients.legalHolds.released');
    } catch (error) {
      this.failure.set(toActionFailure(error));
      if (this.destroyRef.destroyed) {
        return;
      }
      // Someone else released it, or it is gone: read the list again, without hiding the reason.
      if (error instanceof HttpErrorResponse && (error.status === 404 || error.status === 409)) {
        await this.refresh();
      }
    } finally {
      this.endWrite();
    }
  }

  protected discard(): void {
    // Empties the form (no values): the form never held anything the server sent.
    this.form.reset();
    this.failure.set(null);
  }

  /** The day as the screen writes it, for a message that names the hold. */
  private day(instant: string | undefined): string {
    return instant ? formatDate(instant, 'dd/MM/yyyy', this.locale) : '';
  }

  private startWrite(): void {
    this.writes++;
    this.busy.set(true);
  }

  private endWrite(): void {
    this.busy.set(false);
    if (this.outdated && !this.destroyRef.destroyed) {
      void this.reread();
    }
  }

  /**
   * Back in the tab with a note half written: the list is read again and the note stays. A list
   * read while a hold is placed or lifted could undo it on the screen, so it waits for that.
   */
  private async reread(): Promise<void> {
    this.outdated = this.busy();
    if (this.outdated) {
      return;
    }
    const { writes } = this;
    try {
      const holds = await this.api.invoke(listLegalHolds, { patientId: this.patientId() });
      if (writes !== this.writes) {
        void this.reread();
        return;
      }
      this.holds.set(holds);
      this.state.set(holds.length > 0 ? 'ready' : 'empty');
    } catch (error) {
      if (writes !== this.writes) {
        void this.reread();
        return;
      }
      // Never an old list as if it were current; the note is still there after trying again.
      this.state.set(failedState(error));
    }
  }

  private async refresh(): Promise<void> {
    try {
      const holds = await this.api.invoke(listLegalHolds, { patientId: this.patientId() });
      this.holds.set(holds);
      this.state.set(holds.length > 0 ? 'ready' : 'empty');
    } catch {
      // The failure already shown stays; the list keeps what it had.
    }
  }
}
