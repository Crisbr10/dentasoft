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
import {
  FormControl,
  FormGroup,
  ReactiveFormsModule,
  ValidatorFn,
  Validators,
} from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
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

/** As the backend's UpdateClinicSettingsRequest: from one month to a hundred years. */
export const BLOCKING_MONTHS_MIN = 1;
export const BLOCKING_MONTHS_MAX = 1200;

const VALID_MONTHS: ValidatorFn[] = [
  Validators.pattern(/^\d+$/),
  Validators.min(BLOCKING_MONTHS_MIN),
  Validators.max(BLOCKING_MONTHS_MAX),
];

/**
 * How long a patient stays blocked before an administrator may destroy them (M04-T08, ADR 0039).
 * The clinic sets it with its lawyer and Dentasoft proposes no value: while it is empty no patient
 * can be destroyed, and the screen says so. Once set it can be changed, never emptied (the API keeps
 * the stored value when none is sent), so the field is only required from then on. Shortening it is
 * confirmed first, since it makes blocked patients destroyable sooner.
 *
 * The retention block saves the same settings, each time with the version it read: a change made by
 * one is handed to the other through `saved` and `adopt`, so saving both in a row is no conflict.
 */
@Component({
  selector: 'app-erasure-blocking-period',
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
  templateUrl: './erasure-blocking-period.html',
  styleUrl: './privacy-block.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ErasureBlockingPeriod implements OnInit {
  private readonly api = inject(Api);
  private readonly dialog = inject(MatDialog);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  /** The settings as saved: the other blocks that save them need the new version. */
  readonly saved = output<SettingsDetails>();

  protected readonly min = BLOCKING_MONTHS_MIN;
  protected readonly max = BLOCKING_MONTHS_MAX;

  protected readonly state = signal<LoadState>('loading');
  protected readonly details = signal<SettingsDetails | null>(null);
  /** The clinic has set a period; until then no patient can be destroyed. */
  protected readonly isSet = computed(() => this.storedMonths() !== null);
  protected readonly saving = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  /** Someone else saved the settings since they were read: offer to read them again. */
  protected readonly conflict = signal(false);
  /** The last save went through: announced to screen readers. */
  protected readonly done = signal(false);

  protected readonly form = new FormGroup({
    // Named as the field of the request, so a refusal of the server lands on it.
    erasureBlockingMonths: new FormControl<number | null>(null, { validators: [...VALID_MONTHS] }),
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

  /** The period is out of range or not a whole number: said as such, not with the generic errors. */
  protected outOfRange(): boolean {
    const control = this.form.controls.erasureBlockingMonths;
    return control.hasError('pattern') || control.hasError('min') || control.hasError('max');
  }

  protected async save(): Promise<void> {
    const current = this.details();
    this.done.set(false);
    const months = this.form.controls.erasureBlockingMonths.value;
    // The save button is disabled while the field is invalid or unchanged; this guards the rest.
    if (!current || this.form.invalid || months === null) {
      return;
    }
    const before = this.storedMonths();
    if (
      before !== null &&
      months < before &&
      !(await confirm(this.dialog, {
        titleKey: 'privacy.blocking.confirmLower.title',
        messageKey: 'privacy.blocking.confirmLower.message',
        messageParams: { before, after: months },
        confirmKey: 'privacy.blocking.confirmLower.action',
      }))
    ) {
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    this.conflict.set(false);
    try {
      // The other settings go as they were read, with their version; the retention period is left
      // out, which keeps the stored one.
      const details = await this.api.invoke(updateSettings, {
        body: {
          defaultAppointmentMinutes: current.defaultAppointmentMinutes ?? 0,
          contactEmail: current.contactEmail ?? '',
          contactPhone: current.contactPhone ?? '',
          erasureBlockingMonths: months,
          version: current.version ?? 0,
        },
      });
      this.show(details);
      this.saved.emit(details);
      this.done.set(true);
    } catch (error) {
      this.failure.set(toSaveFailure(this.form, error));
      this.conflict.set(problemType(error) === VERSION_CONFLICT);
      focusFirstInvalid(this.form, this.host.nativeElement);
    } finally {
      this.saving.set(false);
    }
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

  private storedMonths(): number | null {
    const months = this.details()?.erasureBlockingMonths;
    return months === null || months === undefined ? null : months;
  }

  private show(details: SettingsDetails): void {
    this.details.set(details);
    this.fill(details);
  }

  private fill(details: SettingsDetails | null): void {
    const months = details?.erasureBlockingMonths ?? null;
    const control = this.form.controls.erasureBlockingMonths;
    // Empty is fine until a period is set; from then on it cannot be taken away.
    control.setValidators(
      months === null ? [...VALID_MONTHS] : [Validators.required, ...VALID_MONTHS],
    );
    loadForm(this.form, { erasureBlockingMonths: months });
  }
}
