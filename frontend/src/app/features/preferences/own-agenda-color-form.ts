import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { TranslocoPipe } from '@jsverse/transloco';
import { map } from 'rxjs';

import { Api } from '../../api/api';
import { changeOwnAgendaColor } from '../../api/fn/practitioner-roles-controller/change-own-agenda-color';
import { ownAgendaColor } from '../../api/fn/practitioner-roles-controller/own-agenda-color';
import { OwnAgendaColor } from '../../api/models/own-agenda-color';
import { ControlError } from '../../shared/forms/control-error';
import { FormActions } from '../../shared/forms/form-actions';
import { loadForm } from '../../shared/forms/load-form';
import { Alert } from '../../shared/layout/alert';
import { FormSection } from '../../shared/layout/form-section';
import { SaveFailure, toSaveFailure } from '../../shared/forms/save-failure';
import { agendaColor } from '../practitioners/practitioner-rules';

const DEFAULT_COLOR = '#1E88E5';

/**
 * The colour of the signed-in dentist's or hygienist's own record in the agenda (GET and PUT
 * /api/v1/clinic/practitioner-roles/me/agenda-color, M02-T10): only that, and only theirs. The
 * rest of the record is the administrator's (Configuración › Profesionales).
 */
@Component({
  selector: 'app-own-agenda-color-form',
  imports: [
    Alert,
    ControlError,
    FormActions,
    FormSection,
    MatButtonModule,
    MatIconModule,
    ReactiveFormsModule,
    TranslocoPipe,
  ],
  template: `
    <app-form-section [title]="'preferences.ownColor.title' | transloco" [level]="3">
      @if (loading()) {
        <app-alert>{{ 'preferences.ownColor.loading' | transloco }}</app-alert>
      } @else if (noRecord()) {
        <app-alert>{{ 'preferences.ownColor.noRecord' | transloco }}</app-alert>
      } @else if (loadFailed()) {
        <app-alert kind="error">{{ 'preferences.ownColor.loadError' | transloco }}</app-alert>
        <button mat-stroked-button type="button" (click)="load()">
          <mat-icon svgIcon="refresh" />
          {{ 'preferences.retry' | transloco }}
        </button>
      } @else {
        <form [formGroup]="form">
          <div class="own-color__field">
            <label for="own-agenda-color">{{ 'preferences.ownColor.color' | transloco }}</label>
            <input
              id="own-agenda-color"
              type="color"
              formControlName="agendaColor"
              [attr.aria-describedby]="'own-agenda-color-value own-agenda-color-error'"
            />
            <span id="own-agenda-color-value" class="own-color__value">{{ color() }}</span>
            <span id="own-agenda-color-error" class="own-color__error"
              ><app-control-error [control]="form.controls.agendaColor"
            /></span>
          </div>
          <app-form-actions
            [form]="form"
            [saving]="saving()"
            [failure]="failure()"
            (save)="save()"
            (discard)="discard()"
          />
          <app-alert kind="success">
            @if (saved() && form.pristine) {
              {{ 'preferences.ownColor.saved' | transloco }}
            }
          </app-alert>
        </form>
      }
    </app-form-section>
  `,
  styles: `
    :host {
      display: block;
    }

    .own-color__field {
      display: flex;
      align-items: center;
      gap: var(--ds-space-3);
      margin-block-end: var(--ds-space-4);

      input {
        // Sized by its height, so the swatch sets no width of its own.
        block-size: var(--ds-space-8);
        aspect-ratio: 3 / 2;
        padding: calc(var(--ds-space-1) / 2);
        border: var(--ds-border-width) solid var(--mat-sys-outline);
        border-radius: var(--ds-radius-sm);
        background: var(--mat-sys-surface);
        // The swatch is the information: forced colours must not repaint it.
        forced-color-adjust: none;
      }
    }

    .own-color__error {
      color: var(--mat-sys-error);
      font: var(--mat-sys-body-small);
    }

    .own-color__value {
      font-family: monospace;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class OwnAgendaColorForm implements OnInit {
  private readonly api = inject(Api);

  protected readonly details = signal<OwnAgendaColor | null>(null);
  protected readonly loading = signal(true);
  protected readonly loadFailed = signal(false);
  /** They have no active record of their own in this clinic: there is no colour to change. */
  protected readonly noRecord = signal(false);
  protected readonly saving = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  protected readonly saved = signal(false);

  protected readonly form = new FormGroup({
    agendaColor: new FormControl(DEFAULT_COLOR, {
      nonNullable: true,
      validators: [Validators.required, agendaColor],
    }),
  });

  protected readonly color = toSignal(
    this.form.controls.agendaColor.valueChanges.pipe(map((value) => value.toUpperCase())),
    { initialValue: DEFAULT_COLOR },
  );

  ngOnInit(): void {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.loading.set(true);
    this.loadFailed.set(false);
    this.noRecord.set(false);
    try {
      this.show(await this.api.invoke(ownAgendaColor));
    } catch (error) {
      if (error instanceof HttpErrorResponse && error.status === 404) {
        this.noRecord.set(true);
      } else {
        this.loadFailed.set(true);
      }
    } finally {
      this.loading.set(false);
    }
  }

  protected async save(): Promise<void> {
    this.saved.set(false);
    this.saving.set(true);
    this.failure.set(null);
    try {
      this.show(
        await this.api.invoke(changeOwnAgendaColor, {
          body: {
            agendaColor: this.form.getRawValue().agendaColor.toUpperCase(),
            version: this.details()?.version ?? 0,
          },
        }),
      );
      this.saved.set(true);
    } catch (error) {
      this.failure.set(toSaveFailure(this.form, error));
    } finally {
      this.saving.set(false);
    }
  }

  protected discard(): void {
    this.fill(this.details());
    this.failure.set(null);
    this.saved.set(false);
  }

  private show(details: OwnAgendaColor): void {
    this.details.set(details);
    this.fill(details);
  }

  private fill(details: OwnAgendaColor | null): void {
    // The colour input works in lower case; the backend stores it in upper case.
    loadForm(this.form, { agendaColor: (details?.agendaColor ?? DEFAULT_COLOR).toLowerCase() });
  }
}
