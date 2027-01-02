import { HttpClient, HttpHeaders } from '@angular/common/http';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  OnInit,
  computed,
  inject,
  input,
  signal,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { TranslocoPipe } from '@jsverse/transloco';
import { firstValueFrom } from 'rxjs';

import { Api } from '../../api/api';
import { ApiConfiguration } from '../../api/api-configuration';
import { getClinicLogo } from '../../api/fn/clinic-logo-controller/get-clinic-logo';
import { issueClinicLogoDownloadUrl } from '../../api/fn/clinic-logo-controller/issue-clinic-logo-download-url';
import { removeClinicLogo } from '../../api/fn/clinic-logo-controller/remove-clinic-logo';
import { uploadClinicLogo } from '../../api/fn/clinic-logo-controller/upload-clinic-logo';
import { ClinicLogoState } from '../../api/models/clinic-logo-state';
import { RuntimeConfigStore } from '../../core/config/runtime-config';
import { confirm } from '../../shared/dialogs/confirm-dialog';
import { FailureMessage } from '../../shared/forms/failure-message';
import { SaveFailure, toActionFailure } from '../../shared/forms/save-failure';
import { Alert } from '../../shared/layout/alert';
import { FormSection } from '../../shared/layout/form-section';
import { nextScanCheck } from '../documents/scan-watch';

/** The types the backend accepts for a logo, by their content: never an SVG. */
export const LOGO_TYPES = 'image/png,image/jpeg';

const REFUSALS = ['INFECTED', 'SCAN_FAILED', 'INVALID_IMAGE'] as const;

/** Why the newest upload is not in use: the antivirus refused it, or it is not a usable image. */
export type LogoRefusal = (typeof REFUSALS)[number];

/**
 * The clinic's logo (M05-T06, ADR 0036), for the documents the clinic generates. Every member sees
 * it; ADMIN_CLINICA (access EDIT) uploads, replaces and removes it, which the backend also allows
 * to that role alone.
 *
 * The logo in use is shown through a signed URL to its clean copy, asked for when the block loads
 * and never kept. A new upload is checked by the antivirus and encoded again before it replaces the
 * logo in use, which stays meanwhile: the block asks again after a growing wait until the check
 * ends, and then shows the new logo or why it was refused.
 */
@Component({
  selector: 'app-clinic-logo',
  imports: [
    Alert,
    FailureMessage,
    FormSection,
    MatButtonModule,
    MatIconModule,
    MatProgressBarModule,
    TranslocoPipe,
  ],
  template: `
    <app-form-section [title]="'clinic.logo.title' | transloco" [level]="3">
      <p class="clinic-block__hint">
        {{ (canEdit() ? 'clinic.logo.intro' : 'clinic.logo.introViewOnly') | transloco }}
      </p>

      <app-alert kind="error">
        @if (loadFailed()) {
          <p class="clinic-block__alert-text">{{ 'clinic.logo.loadError' | transloco }}</p>
          <button mat-stroked-button type="button" (click)="load()">
            <mat-icon svgIcon="refresh" />
            {{ 'clinic.retry' | transloco }}
          </button>
        }
      </app-alert>

      @if (state(); as state) {
        @if (state.active; as active) {
          <figure class="clinic-logo__figure">
            @if (url(); as url) {
              <img
                class="clinic-logo__image"
                data-logo-image
                [src]="url"
                [attr.width]="active.width"
                [attr.height]="active.height"
                [alt]="'clinic.logo.alt' | transloco"
                (error)="imageFailed.set(true)"
              />
            }
          </figure>
          @if (imageFailed()) {
            <app-alert kind="error">
              <p class="clinic-block__alert-text">{{ 'clinic.logo.imageError' | transloco }}</p>
              <button mat-stroked-button type="button" (click)="showActive()">
                <mat-icon svgIcon="refresh" />
                {{ 'clinic.retry' | transloco }}
              </button>
            </app-alert>
          }
        } @else if (!pending()) {
          <p class="clinic-logo__none" data-no-logo>{{ 'clinic.logo.none' | transloco }}</p>
        }

        @if (pending()) {
          <div class="clinic-logo__pending" data-logo-pending>
            <p>
              {{
                (state.active ? 'clinic.logo.pendingReplace' : 'clinic.logo.pending') | transloco
              }}
            </p>
            <mat-progress-bar
              [mode]="'indeterminate'"
              [attr.aria-label]="'clinic.logo.pendingLabel' | transloco"
            />
          </div>
          @if (watchStopped()) {
            <app-alert kind="info">
              <p class="clinic-block__alert-text">{{ 'clinic.logo.stillPending' | transloco }}</p>
              <button mat-stroked-button type="button" (click)="load()">
                <mat-icon svgIcon="refresh" />
                {{ 'clinic.logo.check' | transloco }}
              </button>
            </app-alert>
          }
        }
        <app-alert kind="warning">
          @if (refusal(); as refusal) {
            <p class="clinic-block__alert-text" data-logo-refusal>
              {{ 'clinic.logo.refused.' + refusal | transloco }}
            </p>
          }
        </app-alert>
      }

      <app-failure-message [failure]="failure()" />

      @if (canEdit() && state()) {
        <div class="clinic-logo__actions">
          <button
            mat-flat-button
            type="button"
            disabledInteractive
            [disabled]="busy() || pending()"
            [attr.aria-describedby]="pending() ? 'clinic-logo-wait' : null"
            (click)="choose(picker)"
          >
            {{ (state()?.active ? 'clinic.logo.replace' : 'clinic.logo.upload') | transloco }}
          </button>
          @if (pending()) {
            <span class="clinic-logo__wait" id="clinic-logo-wait">
              {{ 'clinic.logo.wait' | transloco }}
            </span>
          }
          @if (state()?.active || refusal()) {
            <button mat-stroked-button type="button" [disabled]="busy()" (click)="remove()">
              {{ 'clinic.logo.remove' | transloco }}
            </button>
          }
          <input
            #picker
            hidden
            type="file"
            data-logo-picker
            [accept]="types"
            (change)="onPick(picker)"
          />
        </div>
        <p class="clinic-block__hint">{{ 'clinic.logo.limits' | transloco }}</p>
      }
    </app-form-section>
  `,
  styleUrl: './clinic-block.scss',
  styles: `
    .clinic-logo__figure {
      margin: 0 0 var(--ds-space-4);
    }

    // The logo keeps its proportions, never wider than the block nor taller than a header.
    .clinic-logo__image {
      display: block;
      inline-size: auto;
      max-inline-size: 100%;
      block-size: auto;
      max-block-size: calc(var(--ds-space-8) * 3);
      padding: var(--ds-space-2);
      border: var(--ds-border-width) solid var(--ds-color-border-subtle);
      border-radius: var(--ds-radius-sm);
      // Transparent logos read on any background.
      background: var(--ds-color-surface);
    }

    .clinic-logo__none {
      color: var(--ds-color-text-secondary);
    }

    .clinic-logo__pending {
      margin-block-end: var(--ds-space-4);
    }

    .clinic-logo__wait {
      color: var(--ds-color-text-secondary);
      font: var(--ds-font-body-small);
    }

    .clinic-logo__actions {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--ds-space-2);
      margin-block-start: var(--ds-space-4);
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ClinicLogo implements OnInit {
  private readonly api = inject(Api);
  private readonly http = inject(HttpClient);
  private readonly apiConfig = inject(ApiConfiguration);
  private readonly runtimeConfig = inject(RuntimeConfigStore);
  private readonly dialog = inject(MatDialog);

  readonly canEdit = input(false);

  protected readonly types = LOGO_TYPES;
  protected readonly state = signal<ClinicLogoState | null>(null);
  protected readonly url = signal<string | null>(null);
  protected readonly loadFailed = signal(false);
  protected readonly imageFailed = signal(false);
  protected readonly busy = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  protected readonly watchStopped = signal(false);

  protected readonly pending = computed(() => this.state()?.attempt === 'PENDING_SCAN');
  protected readonly refusal = computed((): LogoRefusal | null => {
    const attempt = this.state()?.attempt;
    return REFUSALS.find((refusal) => refusal === attempt) ?? null;
  });

  private timer: ReturnType<typeof setTimeout> | undefined;
  /** Changes on every upload or removal, so a check that was asking before it is ignored. */
  private generation = 0;
  private watchAttempt = 0;
  private watchElapsed = 0;

  constructor() {
    inject(DestroyRef).onDestroy(() => clearTimeout(this.timer));
  }

  ngOnInit(): void {
    void this.load();
  }

  /** Reads the logo's state and, if there is one in use, shows it; a pending upload is watched. */
  protected async load(): Promise<void> {
    this.loadFailed.set(false);
    this.watchStopped.set(false);
    try {
      this.apply(await this.api.invoke(getClinicLogo, {}));
    } catch {
      this.loadFailed.set(true);
    }
  }

  protected choose(picker: HTMLInputElement): void {
    if (!this.busy() && !this.pending()) {
      picker.click();
    }
  }

  protected onPick(picker: HTMLInputElement): void {
    const file = picker.files?.[0];
    // The same file can be chosen again after a refusal.
    picker.value = '';
    if (file) {
      void this.upload(file);
    }
  }

  protected async remove(): Promise<void> {
    const confirmed = await confirm(this.dialog, {
      titleKey: 'clinic.logo.removeConfirm.title',
      messageKey: 'clinic.logo.removeConfirm.message',
      confirmKey: 'clinic.logo.removeConfirm.confirm',
    });
    if (!confirmed) {
      return;
    }
    this.busy.set(true);
    this.failure.set(null);
    try {
      await this.api.invoke(removeClinicLogo, {});
      this.discardChecks();
      this.apply({});
    } catch (error) {
      this.failure.set(toActionFailure(error));
    } finally {
      this.busy.set(false);
    }
  }

  /** Asks for a new signed URL of the logo in use: one that expired, or the first. */
  protected async showActive(): Promise<void> {
    this.imageFailed.set(false);
    this.url.set(null);
    try {
      const response = await this.api.invoke(issueClinicLogoDownloadUrl, {});
      const url = response.url ?? '';
      const storage = new URL(this.runtimeConfig.config.storageUrl).origin;
      // The page never shows anything but the storage, whatever the API answers.
      if (!URL.canParse(url) || new URL(url).origin !== storage) {
        throw new Error('The logo URL does not point to the storage');
      }
      this.url.set(url);
    } catch {
      this.imageFailed.set(true);
    }
  }

  /**
   * Uploads the file as the raw body, as the backend expects it. The generated client sends no
   * body for this operation, so the request is built here, on its path.
   */
  private async upload(file: File): Promise<void> {
    this.busy.set(true);
    this.failure.set(null);
    try {
      const state = await firstValueFrom(
        this.http.put<ClinicLogoState>(this.apiConfig.rootUrl + uploadClinicLogo.PATH, file, {
          headers: new HttpHeaders({ 'Content-Type': 'application/octet-stream' }),
        }),
      );
      this.discardChecks();
      this.apply(state);
    } catch (error) {
      this.failure.set(toActionFailure(error));
    } finally {
      this.busy.set(false);
    }
  }

  private apply(state: ClinicLogoState): void {
    const before = this.state()?.active?.id;
    this.state.set(state);
    if (state.active?.id !== before || (state.active && !this.url())) {
      if (state.active) {
        void this.showActive();
      } else {
        this.url.set(null);
      }
    }
    if (state.attempt === 'PENDING_SCAN') {
      this.watch();
    } else {
      this.watchAttempt = 0;
      this.watchElapsed = 0;
    }
  }

  /**
   * Cancels the next check and ignores the answer of one already asking: unlike the clearTimeout
   * in watch(), which only reschedules, this is for a change the user made (an upload, a removal).
   */
  private discardChecks(): void {
    clearTimeout(this.timer);
    this.generation++;
  }

  /** Asks again after a wait that grows, and stops after a few minutes (see scan-watch). */
  private watch(): void {
    clearTimeout(this.timer);
    const delay = nextScanCheck(this.watchAttempt, this.watchElapsed);
    if (delay === null) {
      this.watchStopped.set(true);
      this.watchAttempt = 0;
      this.watchElapsed = 0;
      return;
    }
    const generation = this.generation;
    this.timer = setTimeout(async () => {
      this.watchAttempt++;
      this.watchElapsed += delay;
      try {
        const state = await this.api.invoke(getClinicLogo, {});
        if (generation === this.generation) {
          this.apply(state);
        }
      } catch {
        // A failed check is just one more wait.
        if (generation === this.generation) {
          this.watch();
        }
      }
    }, delay);
  }
}
