import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  OnInit,
  computed,
  inject,
  signal,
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
import { TranslocoPipe, TranslocoService } from '@jsverse/transloco';

import { Api } from '../../api/api';
import { listConsentTexts } from '../../api/fn/consent-texts-controller/list-consent-texts';
import { publishConsentText } from '../../api/fn/consent-texts-controller/publish-consent-text';
import { ConsentTextDetails } from '../../api/models/consent-text-details';
import { confirm } from '../../shared/dialogs/confirm-dialog';
import { ControlError } from '../../shared/forms/control-error';
import { FailureMessage } from '../../shared/forms/failure-message';
import { FormActions } from '../../shared/forms/form-actions';
import { loadForm } from '../../shared/forms/load-form';
import { SaveFailure, toSaveFailure } from '../../shared/forms/save-failure';
import { UnsavedChanges } from '../../shared/forms/unsaved-changes';
import { ActionBar } from '../../shared/layout/action-bar';
import { Alert } from '../../shared/layout/alert';
import { FormGrid } from '../../shared/layout/form-grid';
import { FormSection } from '../../shared/layout/form-section';
import { FormSpan } from '../../shared/layout/form-span';
import { LoadState, failedState } from '../../shared/state/load-state';
import { TabState } from '../../shared/state/tab-state';
import { CONSENT_PURPOSES, ConsentPurpose } from './consent-purpose';

/** As the backend's ConsentTextRequest and the database's consent_text_body_check (V020). */
export const LEGAL_TEXT_MAX = 20000;

/** The language the clinic writes its texts in: the only one of the application for now. */
const LANGUAGE = 'es';

/** The versions of one purpose's text: the current one (the highest) and the earlier ones. */
interface PurposeTexts {
  readonly purpose: ConsentPurpose;
  readonly current: ConsentTextDetails | null;
  readonly previous: readonly ConsentTextDetails[];
}

/** Blank text is not a text: the backend strips it and refuses it. */
function notBlank(control: AbstractControl<string>): ValidationErrors | null {
  return control.value.trim() ? null : { required: true };
}

/**
 * The clinic's legal texts, one per consent purpose (M04-T07, ADR 0028). A published version never
 * changes: correcting a text publishes the next version, after a preview and a confirmation. The
 * current version is the highest one; every consent keeps the version the patient accepted.
 *
 * The texts are shown as plain text, only through interpolation: what an administrator writes is
 * never read as HTML, so it cannot add markup or scripts to the page.
 */
@Component({
  selector: 'app-legal-texts',
  imports: [
    ActionBar,
    Alert,
    ControlError,
    DatePipe,
    FailureMessage,
    FormActions,
    FormGrid,
    FormSection,
    FormSpan,
    MatButtonModule,
    MatFormFieldModule,
    MatInputModule,
    ReactiveFormsModule,
    TabState,
    TranslocoPipe,
  ],
  templateUrl: './legal-texts.html',
  styleUrl: './privacy-block.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class LegalTexts implements OnInit {
  private readonly api = inject(Api);
  private readonly dialog = inject(MatDialog);
  private readonly transloco = inject(TranslocoService);

  protected readonly maxLength = LEGAL_TEXT_MAX;

  protected readonly state = signal<LoadState>('loading');
  private readonly texts = signal<readonly ConsentTextDetails[]>([]);

  protected readonly groups = computed<readonly PurposeTexts[]>(() =>
    CONSENT_PURPOSES.map((purpose) => {
      const versions = this.texts()
        .filter((text) => text.purpose === purpose && text.language === LANGUAGE)
        .sort((a, b) => (b.version ?? 0) - (a.version ?? 0));
      return { purpose, current: versions[0] ?? null, previous: versions.slice(1) };
    }),
  );

  /** The purpose whose next version is being written, if any. */
  protected readonly editing = signal<ConsentPurpose | null>(null);
  protected readonly step = signal<'edit' | 'preview'>('edit');
  protected readonly publishing = signal(false);
  protected readonly failure = signal<SaveFailure | null>(null);
  /** The version just published, for the notice. */
  protected readonly published = signal<{ purpose: ConsentPurpose; version: number } | null>(null);

  protected readonly form = new FormGroup({
    body: new FormControl('', {
      nonNullable: true,
      validators: [notBlank, Validators.maxLength(LEGAL_TEXT_MAX)],
    }),
  });

  constructor() {
    // Text being written is a change not saved yet: leaving the page asks, until it is published
    // or cancelled (both leave the form pristine). Tracked here too because `app-form-actions`,
    // which also does, is not there during the preview.
    const release = inject(UnsavedChanges, { optional: true })?.track(this.form);
    if (release) {
      inject(DestroyRef).onDestroy(release);
    }
  }

  ngOnInit(): void {
    void this.load();
  }

  protected async load(): Promise<void> {
    this.state.set('loading');
    try {
      await this.read();
      this.state.set('ready');
    } catch (error) {
      this.state.set(failedState(error));
    }
  }

  /** The number the next version of the purpose's text will have. */
  protected nextVersion(group: PurposeTexts): number {
    return (group.current?.version ?? 0) + 1;
  }

  /** What the preview shows: the text as it will be stored, without surrounding blanks. */
  protected previewText(): string {
    return this.form.controls.body.value.trim();
  }

  /** Starts writing the next version, from the current text when there is one. */
  protected startEditing(group: PurposeTexts): void {
    if (this.editing() !== null) {
      return;
    }
    this.discard(group);
    this.editing.set(group.purpose);
    this.step.set('edit');
    this.published.set(null);
  }

  /** Puts back the current text, or none when it is the first one. */
  protected discard(group: PurposeTexts): void {
    loadForm(this.form, { body: group.current?.body ?? '' });
    this.failure.set(null);
  }

  protected cancel(): void {
    this.close();
    this.failure.set(null);
  }

  /** Only a text that changed and is not blank gets here: `app-form-actions` says why otherwise. */
  protected showPreview(): void {
    this.failure.set(null);
    this.step.set('preview');
  }

  protected backToEditing(): void {
    this.step.set('edit');
  }

  protected async publish(group: PurposeTexts): Promise<void> {
    const confirmed = await confirm(this.dialog, {
      titleKey: 'privacy.texts.confirm.title',
      messageKey: 'privacy.texts.confirm.message',
      messageParams: {
        purpose: this.transloco.translate(`privacy.purposes.${group.purpose}`),
        version: this.nextVersion(group),
      },
      confirmKey: 'privacy.texts.confirm.action',
    });
    if (!confirmed) {
      return;
    }
    this.publishing.set(true);
    this.failure.set(null);
    try {
      const created = await this.api.invoke(publishConsentText, {
        body: { purpose: group.purpose, language: LANGUAGE, body: this.form.controls.body.value },
      });
      this.close();
      this.published.set({ purpose: group.purpose, version: created.version ?? 0 });
      await this.read().catch((error: unknown) => this.state.set(failedState(error)));
    } catch (error) {
      const failure = toSaveFailure(this.form, error);
      this.failure.set(failure);
      if (failure.kind === 'validation') {
        this.step.set('edit');
      }
    } finally {
      this.publishing.set(false);
    }
  }

  /** Closes the editor and drops what was written: nothing is left pending. */
  private close(): void {
    this.editing.set(null);
    this.form.reset();
  }

  private async read(): Promise<void> {
    this.texts.set(await this.api.invoke(listConsentTexts, {}));
  }
}
