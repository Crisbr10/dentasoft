import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  OnInit,
  computed,
  inject,
  output,
  signal,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { resetRetention } from '../../api/fn/clinic-configuration-controller/reset-retention';
import { settings } from '../../api/fn/clinic-configuration-controller/settings';
import { updateSettings } from '../../api/fn/clinic-configuration-controller/update-settings';
import { SettingsDetails } from '../../api/models/settings-details';
import { confirm } from '../../shared/dialogs/confirm-dialog';
import { ControlError } from '../../shared/forms/control-error';
import { FormActions } from '../../shared/forms/form-actions';
import { focusFirstInvalid } from '../../shared/forms/form-focus';
import { loadForm } from '../../shared/forms/load-form';
import {
  SaveFailure,
  VERSION_CONFLICT,
  problemType,
  toActionFailure,
  toSaveFailure,
} from '../../shared/forms/save-failure';
import { ActionBar } from '../../shared/layout/action-bar';
import { Alert } from '../../shared/layout/alert';
import { DetailGrid } from '../../shared/layout/detail-grid';
import { DetailItem } from '../../shared/layout/detail-item';
import { FormGrid } from '../../shared/layout/form-grid';
import { FormSection } from '../../shared/layout/form-section';
import { FormSpan } from '../../shared/layout/form-span';
import { LoadState, failedState } from '../../shared/state/load-state';
import { TabState } from '../../shared/state/tab-state';

/** As the backend's UpdateClinicSettingsRequest: no period is longer. */
export const RETENTION_YEARS_MAX = 100;

/**
 * How long the clinic keeps a patient's records after their last care (M04-T05, M04-T07, ADR
 * 0029). Never below the platform's minimum, which the backend also refuses. The rules of the
 * autonomous community are always in sight, above the field. Lowering the period is confirmed
 * first; going back to the minimum is its own action (POST /settings/retention-reset), also
 * confirmed. The other settings are sent as they were read, with their version.
 */
@Component({
  selector: 'app-retention-period',
  imports: [
    ActionBar,
    Alert,
    ControlError,
    DetailGrid,
    DetailItem,
    FormActions,
    FormGrid,
    FormSection,
    FormSpan,
    MatButtonModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    ReactiveFormsModule,
    TabState,
    TranslocoPipe,
  ],
  templateUrl: './retention-period.html',
  styleUrl: './privacy-block.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class RetentionPeriod implements OnInit {
  private readonly api = inject(Api);
  private readonly dialog = inject(MatDialog);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  /** The settings as saved: the other blocks that save them need the new version. */
  readonly saved = output<SettingsDetails>();

  protected readonly max = RETENTION_YEARS_MAX;

  protected readonly state = signal<LoadState>('loading');
  protected readonly details = signal<SettingsDetails | null>(null);
  /** The clinic has a period of its own; otherwise it keeps the platform's minimum. */
  protected readonly ownPeriod = computed(() => {
    const years = this.details()?.retentionYears;
    return years !== null && years !== undefined;
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  /** Someone else saved the settings since they were read: offer to read them again. */
  protected readonly conflict = signal(false);
  protected readonly outcome = signal<{ key: string; years: number } | null>(null);

  protected readonly form = new FormGroup({
    years: new FormControl<number | null>(null, {
      validators: [Validators.required, Validators.pattern(/^\d+$/)],
    }),
  });

  ngOnInit(): void {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.state.set('loading');
    this.conflict.set(false);
    this.failure.set(null);
    try {
      this.show(await this.api.invoke(settings, {}));
      this.state.set('ready');
    } catch (error) {
      this.state.set(failedState(error));
    }
  }

  /** The platform's minimum, in years: the field refuses less, and so does the backend. */
  protected minimum(): number {
    return this.details()?.minimumRetentionYears ?? 0;
  }

  /** The period is out of range: shown as such rather than with the generic errors. */
  protected outOfRange(): boolean {
    const years = this.form.controls.years.value;
    return years !== null && (years < this.minimum() || years > RETENTION_YEARS_MAX);
  }

  protected async save(): Promise<void> {
    const current = this.details();
    this.outcome.set(null);
    // The save button is disabled while the period is invalid (out of range included, the field's
    // min and max are validators), so this only guards what the button cannot.
    if (!current || this.form.invalid) {
      return;
    }
    const years = this.form.controls.years.value!;
    const before = current.effectiveRetentionYears ?? this.minimum();
    if (
      years < before &&
      !(await confirm(this.dialog, {
        titleKey: 'privacy.retention.confirmLower.title',
        messageKey: 'privacy.retention.confirmLower.message',
        messageParams: { before, after: years },
        confirmKey: 'privacy.retention.confirmLower.action',
      }))
    ) {
      return;
    }
    await this.change(
      () =>
        this.api.invoke(updateSettings, {
          body: {
            defaultAppointmentMinutes: current.defaultAppointmentMinutes ?? 0,
            contactEmail: current.contactEmail ?? '',
            contactPhone: current.contactPhone ?? '',
            retentionYears: years,
            version: current.version ?? 0,
          },
        }),
      'privacy.retention.saved',
      (error) => toSaveFailure(this.form, error),
    );
    if (this.failure()) {
      focusFirstInvalid(this.form, this.host.nativeElement);
    }
  }

  /** Goes back to the platform's minimum: the clinic no longer has a period of its own. */
  protected async reset(): Promise<void> {
    const current = this.details();
    if (!current) {
      return;
    }
    this.outcome.set(null);
    const confirmed = await confirm(this.dialog, {
      titleKey: 'privacy.retention.confirmReset.title',
      messageKey: 'privacy.retention.confirmReset.message',
      messageParams: {
        before: current.effectiveRetentionYears,
        minimum: this.minimum(),
      },
      confirmKey: 'privacy.retention.confirmReset.action',
    });
    if (!confirmed) {
      return;
    }
    await this.change(
      () => this.api.invoke(resetRetention, { body: { version: current.version ?? 0 } }),
      'privacy.retention.resetDone',
      toActionFailure,
    );
  }

  /**
   * Takes the settings another block of the page saved, so that the next save sends their version
   * and not a stale one. What is being typed here is left alone.
   */
  adopt(details: SettingsDetails): void {
    this.details.set(details);
    if (this.form.pristine) {
      this.fill(details);
    }
  }

  protected discard(): void {
    this.fill(this.details());
    this.failure.set(null);
  }

  private async change(
    send: () => Promise<SettingsDetails>,
    outcomeKey: string,
    failureOf: (error: unknown) => SaveFailure,
  ): Promise<void> {
    this.saving.set(true);
    this.failure.set(null);
    this.conflict.set(false);
    try {
      const details = await send();
      this.show(details);
      this.saved.emit(details);
      this.outcome.set({ key: outcomeKey, years: details.effectiveRetentionYears ?? 0 });
    } catch (error) {
      this.failure.set(failureOf(error));
      this.conflict.set(problemType(error) === VERSION_CONFLICT);
    } finally {
      this.saving.set(false);
    }
  }

  private show(details: SettingsDetails): void {
    this.details.set(details);
    this.fill(details);
  }

  private fill(details: SettingsDetails | null): void {
    loadForm(this.form, { years: details?.effectiveRetentionYears ?? null });
  }
}
