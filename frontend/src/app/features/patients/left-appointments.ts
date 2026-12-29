import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  OnInit,
  computed,
  inject,
  input,
  model,
  output,
  signal,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { RouterLink } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { cancelDeactivatedPatientAppointments } from '../../api/fn/deactivated-patients-controller/cancel-deactivated-patient-appointments';
import { getPatientPendingAppointments } from '../../api/fn/patients-controller/get-patient-pending-appointments';
import { PatientPendingAppointments } from '../../api/models/patient-pending-appointments';
import { confirm } from '../../shared/dialogs/confirm-dialog';
import { SaveFailure, problemType, toActionFailure } from '../../shared/forms/save-failure';
import { UnsavedChanges } from '../../shared/forms/unsaved-changes';
import { FailureMessage } from '../../shared/forms/failure-message';
import { Alert } from '../../shared/layout/alert';
import { APPOINTMENTS_CHANGED, momentsOf, warnedOf } from './pending-appointments';

/**
 * The appointments to come that a deactivated patient still has (M04-T10), in their record and for
 * an administrator only: when they are, and cancelling them all. The other way out is reactivating
 * the patient, whose button is in the header. The record draws one for each patient, so nothing of
 * another one arrives here.
 */
@Component({
  selector: 'app-left-appointments',
  imports: [Alert, FailureMessage, MatButtonModule, RouterLink, TranslocoPipe],
  template: `
    @if (changed() && pending()) {
      <app-alert kind="info">{{
        (moments().length > 0 ? 'patients.left.record.changed' : 'patients.left.record.noneLeft')
          | transloco
      }}</app-alert>
    }
    @if (moments().length > 0) {
      <app-alert kind="warning" class="left-appointments">
        {{ 'patients.left.record.message' | transloco: { count: moments().length } }}
        <ul>
          @for (appointment of moments(); track $index) {
            <li>
              <a routerLink="/agenda" [queryParams]="{ dia: appointment.day }">{{
                appointment.text
              }}</a>
            </li>
          }
        </ul>
      </app-alert>
      <button
        mat-stroked-button
        type="button"
        class="left-appointments__cancel"
        [disabled]="busy()"
        disabledInteractive
        (click)="cancel()"
      >
        {{ 'patients.left.record.cancel' | transloco }}
      </button>
    }
    @if (unread()) {
      <app-alert kind="info">{{ 'patients.left.record.unread' | transloco }}</app-alert>
      <button mat-stroked-button type="button" (click)="load()">
        {{ 'patients.list.retry' | transloco }}
      </button>
    }
    <app-failure-message [failure]="failure()" />
  `,
  styles: `
    :host {
      display: block;
    }

    ul {
      margin: var(--ds-space-1) 0 0;
      padding-inline-start: var(--ds-space-4);
    }

    button {
      margin-block-end: var(--ds-space-4);
    }
  `,
  // Takes the focus when the button that had it goes away.
  host: { tabindex: '-1' },
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class LeftAppointments implements OnInit {
  private readonly api = inject(Api);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly dialog = inject(MatDialog);
  private readonly unsaved = inject(UnsavedChanges, { optional: true });

  readonly patientId = input.required<string>();
  /** Shared with the record: neither changes the patient while the other is doing it. */
  readonly busy = model(false);
  /** They are cancelled: the record says so. */
  readonly cancelled = output();

  protected readonly pending = signal<PatientPendingAppointments | null>(null);
  protected readonly moments = computed(() =>
    momentsOf(this.pending()?.upcoming, this.pending()?.timeZone),
  );
  protected readonly changed = signal(false);
  protected readonly unread = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  private gone = false;

  constructor() {
    inject(DestroyRef).onDestroy(() => (this.gone = true));
  }

  ngOnInit(): void {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.unread.set(false);
    try {
      this.pending.set(
        await this.api.invoke(getPatientPendingAppointments, { id: this.patientId() }),
      );
    } catch {
      this.pending.set(null);
      this.unread.set(true);
    }
  }

  /** Cancels the ones on screen. If they are no longer those, the server cancels none. */
  protected async cancel(): Promise<void> {
    const pending = this.pending();
    // While busy the button keeps the focus, so it can still be pressed.
    if (!pending || this.busy()) {
      return;
    }
    this.failure.set(null);
    const confirmed = await confirm(this.dialog, {
      titleKey: 'patients.left.record.title',
      messageKey: 'patients.left.record.question',
      messageParams: { count: this.moments().length },
      confirmKey: 'patients.left.record.confirm',
      backKey: 'patients.left.record.back',
    });
    if (!confirmed || this.gone || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.changed.set(false);
    try {
      const write = this.api.invoke(cancelDeactivatedPatientAppointments, {
        id: this.patientId(),
        body: { appointments: warnedOf(pending) },
      });
      await (this.unsaved?.save(write) ?? write);
      if (!this.gone) {
        this.pending.set(null);
        this.cancelled.emit();
      }
    } catch (error) {
      if (this.gone) {
        return;
      }
      if (problemType(error) === APPOINTMENTS_CHANGED) {
        await this.load();
        // None left may be an earlier try of this same screen, whose answer was lost.
        this.changed.set(true);
        if (this.moments().length === 0 && !this.gone) {
          this.host.nativeElement.focus();
        }
      } else {
        this.failure.set(toActionFailure(error));
      }
    } finally {
      if (!this.gone) {
        this.busy.set(false);
      }
    }
  }
}
