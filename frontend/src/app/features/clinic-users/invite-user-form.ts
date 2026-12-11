import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  inject,
  output,
  signal,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatListModule } from '@angular/material/list';
import { TranslocoPipe } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { invite1 } from '../../api/fn/clinic-users-controller/invite-1';
import { CLINIC_ROLES, ClinicRole } from '../../core/clinic/active-clinic';
import { ControlError } from '../../shared/forms/control-error';
import { FormActions } from '../../shared/forms/form-actions';
import { focusFirstInvalid } from '../../shared/forms/form-focus';
import { SaveFailure, toSaveFailure } from '../../shared/forms/save-failure';
import { Alert } from '../../shared/layout/alert';
import { FormGrid } from '../../shared/layout/form-grid';
import { FormSection } from '../../shared/layout/form-section';
import { FormSpan } from '../../shared/layout/form-span';

/** First and last name, as long as the backend accepts them. */
const PERSON_NAME_MAX = 100;

/**
 * Invites a person to the active clinic with a role (POST /api/v1/clinic/users/invitations,
 * M02-T05). Inviting again someone whose access was deactivated gives it back. The backend
 * answers 202 with no body; a refusal (already a member, too many invitations today…) comes as
 * its ProblemDetail.
 */
@Component({
  selector: 'app-invite-user-form',
  imports: [
    Alert,
    ControlError,
    FormActions,
    FormGrid,
    FormSection,
    FormSpan,
    MatFormFieldModule,
    MatInputModule,
    MatListModule,
    ReactiveFormsModule,
    TranslocoPipe,
  ],
  template: `
    <app-form-section [level]="3" [title]="'clinicUsers.invite.title' | transloco">
      <p class="invite-user__hint">{{ 'clinicUsers.invite.intro' | transloco }}</p>
      <form [attr.aria-label]="'clinicUsers.invite.title' | transloco" [formGroup]="form">
        <app-form-grid>
          <mat-form-field span="m">
            <mat-label>{{ 'clinicUsers.invite.email' | transloco }}</mat-label>
            <input
              matInput
              type="email"
              formControlName="email"
              autocomplete="off"
              spellcheck="false"
              [attr.autocapitalize]="'none'"
              required
            />
            <mat-error><app-control-error [control]="form.controls.email" /></mat-error>
          </mat-form-field>
          <mat-form-field span="m">
            <mat-label>{{ 'clinicUsers.invite.firstName' | transloco }}</mat-label>
            <input matInput formControlName="firstName" autocomplete="off" required />
            <mat-error><app-control-error [control]="form.controls.firstName" /></mat-error>
          </mat-form-field>
          <mat-form-field span="m">
            <mat-label>{{ 'clinicUsers.invite.lastName' | transloco }}</mat-label>
            <input matInput formControlName="lastName" autocomplete="off" required />
            <mat-error><app-control-error [control]="form.controls.lastName" /></mat-error>
          </mat-form-field>
          <fieldset class="invite-user__roles" span="full">
            <legend id="invite-user-roles-legend">
              {{ 'clinicUsers.invite.roles' | transloco }}
            </legend>
            <mat-selection-list
              formControlName="roles"
              [attr.aria-labelledby]="'invite-user-roles-legend'"
              [attr.aria-describedby]="rolesInvalid() ? 'invite-user-roles-error' : null"
            >
              @for (role of roles; track role) {
                <mat-list-option [value]="role" [togglePosition]="'before'">{{
                  'roles.' + role | transloco
                }}</mat-list-option>
              }
            </mat-selection-list>
            <p id="invite-user-roles-error" class="invite-user__error">
              @if (rolesInvalid()) {
                <app-control-error [control]="form.controls.roles" />
              }
            </p>
          </fieldset>
        </app-form-grid>
        <app-form-actions
          [form]="form"
          [saving]="saving()"
          [failure]="failure()"
          [saveKey]="'clinicUsers.invite.send'"
          (save)="send()"
          (discard)="discard()"
        />
      </form>
      <app-alert kind="success">
        @if (invited(); as email) {
          {{ 'clinicUsers.invite.invited' | transloco: { email } }}
        }
      </app-alert>
    </app-form-section>
  `,
  styles: `
    // A block of the settings page (M00-T19): its width is the page's, its fields' the grid's.
    :host {
      display: block;
    }

    app-form-grid {
      margin-block-end: var(--ds-space-4);
    }

    .invite-user__hint {
      margin-block: 0 var(--ds-space-4);
      color: var(--mat-sys-on-surface-variant);
      font: var(--mat-sys-body-small);
    }

    .invite-user__roles {
      margin: 0;
      padding: 0;
      border: none;

      legend {
        font: var(--mat-sys-body-large);
        padding: 0;
      }
    }

    .invite-user__error {
      margin: 0;
      color: var(--mat-sys-error);
      font: var(--mat-sys-body-small);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class InviteUserForm {
  private readonly api = inject(Api);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  /** An invitation was sent: the list may have a new row. */
  readonly sent = output<void>();

  protected readonly roles = CLINIC_ROLES;
  protected readonly form = new FormGroup({
    email: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.email],
    }),
    firstName: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(PERSON_NAME_MAX)],
    }),
    lastName: new FormControl('', {
      nonNullable: true,
      validators: [Validators.required, Validators.maxLength(PERSON_NAME_MAX)],
    }),
    // One or more: Validators.required refuses an empty list.
    roles: new FormControl<ClinicRole[]>([], {
      nonNullable: true,
      validators: [Validators.required],
    }),
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  /** The email of the last invitation sent, for the notice. */
  protected readonly invited = signal<string | null>(null);
  /**
   * The list of roles has no `<mat-error>` of its own: its message shows once the last role is
   * unchecked, or after a refusal of the server.
   */
  protected readonly rolesInvalid = signal(false);

  constructor() {
    this.form.controls.roles.valueChanges.subscribe(() =>
      this.rolesInvalid.set(this.form.controls.roles.invalid),
    );
  }

  protected async send(): Promise<void> {
    this.invited.set(null);
    this.form.markAllAsTouched();
    this.rolesInvalid.set(this.form.controls.roles.invalid);
    const { email, firstName, lastName, roles } = this.form.getRawValue();
    if (this.form.invalid || roles.length === 0) {
      this.failure.set({ kind: 'validation' });
      focusFirstInvalid(this.form, this.host.nativeElement);
      return;
    }
    this.saving.set(true);
    this.failure.set(null);
    try {
      await this.api.invoke(invite1, { body: { email, firstName, lastName, roles } });
      this.form.reset();
      this.rolesInvalid.set(false);
      this.invited.set(email);
      this.sent.emit();
    } catch (error) {
      this.failure.set(toSaveFailure(this.form, error));
      this.rolesInvalid.set(this.form.controls.roles.invalid);
      focusFirstInvalid(this.form, this.host.nativeElement);
    } finally {
      this.saving.set(false);
    }
  }

  protected discard(): void {
    this.form.reset();
    this.failure.set(null);
    this.rolesInvalid.set(false);
  }
}
