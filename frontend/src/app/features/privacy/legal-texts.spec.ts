import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';

import { expectCorrected, expectRefused, expectUnchanged } from '../../../testing/form-actions';
import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { ConsentTextDetails } from '../../api/models/consent-text-details';
import { UnsavedChanges } from '../../shared/forms/unsaved-changes';
import { LegalTexts } from './legal-texts';

const API = 'https://api.dentasoft.test';
const TEXTS = `${API}/api/v1/clinic/consent-texts`;

/** Markup an administrator could type: it must stay text. */
const MARKUP = '<b>Negrita</b><script>window.hacked = true</script><img src="x" onerror="1">';

// Invented texts: two versions for reminders, one for marketing that holds markup, none for
// service notices.
const LEGAL_TEXTS: ConsentTextDetails[] = [
  {
    id: 'r2',
    purpose: 'APPOINTMENT_REMINDERS',
    language: 'es',
    version: 2,
    body: 'Recordatorios, versión corregida.\nSegunda línea.',
    publishedAt: '2026-11-20T09:00:00Z',
  },
  {
    id: 'r1',
    purpose: 'APPOINTMENT_REMINDERS',
    language: 'es',
    version: 1,
    body: 'Recordatorios, primera versión.',
    publishedAt: '2026-10-01T09:00:00Z',
  },
  {
    id: 'm1',
    purpose: 'MARKETING',
    language: 'es',
    version: 1,
    body: MARKUP,
    publishedAt: '2026-10-02T09:00:00Z',
  },
];

describe('LegalTexts', () => {
  let fixture: ComponentFixture<LegalTexts>;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [LegalTexts, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        UnsavedChanges,
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    TestBed.inject(MatDialog).closeAll();
    http.verify();
  });

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  async function settle(): Promise<void> {
    await fixture.whenStable();
    fixture.detectChanges();
    await fixture.whenStable();
  }

  async function expectRequest(method: string, url: string): Promise<TestRequest> {
    let found: TestRequest[] = [];
    await vi.waitFor(async () => {
      await fixture.whenStable();
      found = http.match((req) => req.method === method && req.url === url);
      expect(found.length).toBe(1);
    });
    return found[0];
  }

  async function shows(text: string): Promise<void> {
    await vi.waitFor(async () => {
      await settle();
      expect(root().textContent).toContain(text);
    });
  }

  async function render(texts: ConsentTextDetails[] = LEGAL_TEXTS): Promise<void> {
    fixture = TestBed.createComponent(LegalTexts);
    fixture.detectChanges();
    (await expectRequest('GET', TEXTS)).flush(texts);
    await shows(es.privacy.texts.title);
    await settle();
  }

  function purpose(id: string): HTMLElement {
    return root().querySelector(`[aria-labelledby="legal-text-${id}"]`) as HTMLElement;
  }

  function button(scope: HTMLElement, text: string): HTMLButtonElement | undefined {
    return [...scope.querySelectorAll<HTMLButtonElement>('button')].find((b) =>
      b.textContent?.trim().startsWith(text),
    );
  }

  async function dialogButton(selector: string): Promise<HTMLButtonElement> {
    let found: HTMLButtonElement | undefined;
    await vi.waitFor(() => {
      found = [...document.querySelectorAll<HTMLButtonElement>(selector)].at(-1);
      expect(found?.textContent?.trim()).toBeTruthy();
    });
    return found!;
  }

  async function type(text: string): Promise<void> {
    const area = root().querySelector('textarea') as HTMLTextAreaElement;
    area.value = text;
    area.dispatchEvent(new Event('input'));
    area.dispatchEvent(new Event('blur'));
    await settle();
  }

  function previewButton(): HTMLButtonElement {
    return button(root(), es.privacy.texts.preview)!;
  }

  async function openPreviewOfReminders(text: string): Promise<void> {
    button(purpose('APPOINTMENT_REMINDERS'), 'Corregir')!.click();
    await settle();
    await type(text);
    button(root(), es.privacy.texts.preview)!.click();
    await settle();
  }

  it('is a block titled by its own heading, with an article named by each purpose', async () => {
    await render();

    const section = root().querySelector('section[aria-labelledby]') as HTMLElement;
    const heading = section.querySelector('h3') as HTMLElement;
    expect(heading.id).toBe(section.getAttribute('aria-labelledby'));
    expect(heading.textContent?.trim()).toBe(es.privacy.texts.title);
    const articles = [...root().querySelectorAll('article')];
    expect(articles.map((a) => a.querySelector('h4')?.textContent?.trim())).toEqual([
      es.privacy.purposes.APPOINTMENT_REMINDERS,
      es.privacy.purposes.SERVICE_NOTICES,
      es.privacy.purposes.MARKETING,
    ]);
    for (const article of articles) {
      expect(article.getAttribute('aria-labelledby')).toBe(article.querySelector('h4')?.id);
    }
  });

  it('marks the current version of each purpose and keeps the earlier ones apart', async () => {
    await render();

    const reminders = purpose('APPOINTMENT_REMINDERS');
    expect(reminders.querySelector('.privacy-badge')?.textContent).toContain('Vigente · versión 2');
    expect(reminders.querySelector('.legal-text__body')?.textContent).toBe(
      'Recordatorios, versión corregida.\nSegunda línea.',
    );
    const history = reminders.querySelector('details')!;
    expect(history.querySelector('summary')?.textContent).toContain('Versiones anteriores (1)');
    expect(history.textContent).toContain('Recordatorios, primera versión.');
    expect(purpose('SERVICE_NOTICES').textContent).toContain(es.privacy.texts.none);
    expect(purpose('SERVICE_NOTICES').querySelector('.privacy-badge')).toBeNull();
    expect(button(purpose('SERVICE_NOTICES'), es.privacy.texts.write)).toBeDefined();
  });

  it('shows a text as plain text, never as HTML', async () => {
    await render();

    const body = purpose('MARKETING').querySelector('.legal-text__body')!;
    expect(body.textContent).toBe(MARKUP);
    expect(body.querySelector('b, script, img')).toBeNull();
    expect((window as { hacked?: boolean }).hacked).toBeUndefined();
  });

  it('publishes the next version only after a preview and a confirmation', async () => {
    await render();

    await openPreviewOfReminders('Recordatorios, tercera versión.');
    expect(root().textContent).toContain('Vista previa de la versión 3');
    expect(root().querySelector('.legal-text__body--preview')?.textContent).toBe(
      'Recordatorios, tercera versión.',
    );
    expect(root().textContent).toContain(es.privacy.texts.previewNotice);
    expect(http.match((req) => req.method === 'POST')).toEqual([]);

    button(root(), 'Publicar la versión 3')!.click();
    await dialogButton('.confirm-dialog__confirm');
    expect(document.querySelector('mat-dialog-content')?.textContent).toContain(
      'Vas a publicar la versión 3 del texto de «Recordatorios de citas»',
    );
    (await dialogButton('.confirm-dialog__confirm')).click();

    const publish = await expectRequest('POST', TEXTS);
    expect(publish.request.body).toEqual({
      purpose: 'APPOINTMENT_REMINDERS',
      language: 'es',
      body: 'Recordatorios, tercera versión.',
    });
    const created = {
      ...LEGAL_TEXTS[0],
      id: 'r3',
      version: 3,
      body: 'Recordatorios, tercera versión.',
    };
    publish.flush(created);
    (await expectRequest('GET', TEXTS)).flush([created, ...LEGAL_TEXTS]);
    await shows('Publicada la versión 3 del texto de Recordatorios de citas.');
    expect(root().querySelector('[role="status"]')?.textContent).toContain(
      'Publicada la versión 3 del texto de Recordatorios de citas.',
    );
    // The list is read again once published: the new version is the current one.
    await vi.waitFor(async () => {
      await settle();
      expect(
        purpose('APPOINTMENT_REMINDERS').querySelector('.privacy-badge')?.textContent,
      ).toContain('Vigente · versión 3');
    });
    expect(root().querySelector('textarea')).toBeNull();
  });

  it('publishes nothing when the confirmation is cancelled', async () => {
    await render();

    await openPreviewOfReminders('Recordatorios, tercera versión.');
    button(root(), 'Publicar la versión 3')!.click();
    (await dialogButton('.confirm-dialog__cancel')).click();
    await settle();

    expect(http.match((req) => req.method === 'POST')).toEqual([]);
    expect(root().querySelector('.legal-text__body--preview')).not.toBeNull();
  });

  it('goes back from the preview to the text being written', async () => {
    await render();

    await openPreviewOfReminders('Recordatorios, tercera versión.');
    button(root(), es.privacy.texts.backToEditing)!.click();
    await settle();

    expect((root().querySelector('textarea') as HTMLTextAreaElement).value).toBe(
      'Recordatorios, tercera versión.',
    );
  });

  it('starts the first text of a purpose empty and refuses a blank one', async () => {
    await render();

    button(purpose('SERVICE_NOTICES'), es.privacy.texts.write)!.click();
    await settle();
    expect((root().querySelector('textarea') as HTMLTextAreaElement).value).toBe('');
    await type('   ');

    await expectRefused(purpose('SERVICE_NOTICES'), settle);
    expect(root().querySelector('.legal-text__body--preview')).toBeNull();
    expect(root().querySelector('mat-error')?.textContent).toContain(es.forms.errors.required);
  });

  it('previews a text only once it has changed and is not blank', async () => {
    await render();

    button(purpose('APPOINTMENT_REMINDERS'), 'Corregir')!.click();
    await settle();
    await expectUnchanged(purpose('APPOINTMENT_REMINDERS'), settle);
    expect(root().querySelector('.legal-text__body--preview')).toBeNull();

    await type('');
    await expectRefused(purpose('APPOINTMENT_REMINDERS'), settle);
    expect(root().querySelector('.legal-text__body--preview')).toBeNull();
    await type('Recordatorios, tercera versión.');
    expectCorrected(purpose('APPOINTMENT_REMINDERS'));
    previewButton().click();
    await settle();
    expect(root().querySelector('.legal-text__body--preview')?.textContent).toBe(
      'Recordatorios, tercera versión.',
    );
  });

  it('discards what was written and keeps the editor open', async () => {
    await render();

    button(purpose('APPOINTMENT_REMINDERS'), 'Corregir')!.click();
    await settle();
    await type('Recordatorios, tercera versión.');
    button(root(), es.forms.discard)!.click();
    await settle();

    expect((root().querySelector('textarea') as HTMLTextAreaElement).value).toBe(
      'Recordatorios, versión corregida.\nSegunda línea.',
    );
  });

  it('says why no other text can be written until this one is done (M00-T30)', async () => {
    await render();

    button(purpose('APPOINTMENT_REMINDERS'), 'Corregir')!.click();
    await settle();
    const others = [
      button(purpose('SERVICE_NOTICES'), es.privacy.texts.write)!,
      button(purpose('MARKETING'), 'Corregir')!,
    ];
    for (const other of others) {
      expect(other.getAttribute('aria-disabled')).toBe('true');
      // Still reached with the keyboard, to hear why.
      expect(other.disabled).toBe(false);
      const reason = root().querySelector(`[id="${other.getAttribute('aria-describedby')}"]`);
      expect(reason?.textContent?.trim()).toBe(es.privacy.texts.otherOpen);
      other.click();
      await settle();
    }
    expect(root().querySelectorAll('textarea').length).toBe(1);
    expect(purpose('APPOINTMENT_REMINDERS').querySelector('textarea')).not.toBeNull();

    button(root(), es.privacy.texts.cancel)!.click();
    await settle();
    for (const name of ['SERVICE_NOTICES', 'MARKETING'] as const) {
      const other = purpose(name).querySelector('button')!;
      expect(other.getAttribute('aria-disabled')).not.toBe('true');
      expect(other.getAttribute('aria-describedby')).toBeNull();
    }
    expect(root().textContent).not.toContain(es.privacy.texts.otherOpen);
  });

  it('blocks going back and publishing while the version is being published', async () => {
    await render();

    await openPreviewOfReminders('Recordatorios, tercera versión.');
    button(root(), 'Publicar la versión 3')!.click();
    (await dialogButton('.confirm-dialog__confirm')).click();
    await expectRequest('POST', TEXTS);
    await settle();

    expect(button(root(), es.privacy.texts.backToEditing)!.disabled).toBe(true);
    expect(button(root(), es.privacy.texts.publishing)!.disabled).toBe(true);
  });

  it('asks before leaving with a text being written, and not once it is cancelled', async () => {
    const changes = TestBed.inject(UnsavedChanges);
    await render();
    expect(changes.pending()).toBe(false);

    button(purpose('APPOINTMENT_REMINDERS'), 'Corregir')!.click();
    await settle();
    expect(changes.pending()).toBe(false);
    await type('Recordatorios, tercera versión.');
    expect(changes.pending()).toBe(true);

    button(root(), es.privacy.texts.cancel)!.click();
    await settle();
    expect(root().querySelector('textarea')).toBeNull();
    expect(changes.pending()).toBe(false);

    // Writing another purpose's text starts clean, not from what was cancelled.
    button(purpose('SERVICE_NOTICES'), es.privacy.texts.write)!.click();
    await settle();
    expect((root().querySelector('textarea') as HTMLTextAreaElement).value).toBe('');
  });

  it('keeps asking while the preview waits, and stops asking once published', async () => {
    const changes = TestBed.inject(UnsavedChanges);
    await render();

    await openPreviewOfReminders('Recordatorios, tercera versión.');
    expect(changes.pending()).toBe(true);
    button(root(), 'Publicar la versión 3')!.click();
    (await dialogButton('.confirm-dialog__confirm')).click();
    const publish = await expectRequest('POST', TEXTS);
    expect(changes.pending()).toBe(true);
    publish.flush({
      ...LEGAL_TEXTS[0],
      id: 'r3',
      version: 3,
      body: 'Recordatorios, tercera versión.',
    });
    (await expectRequest('GET', TEXTS)).flush(LEGAL_TEXTS);
    await shows('Publicada la versión 3 del texto de Recordatorios de citas.');

    expect(changes.pending()).toBe(false);
  });

  it('keeps asking when publishing failed', async () => {
    const changes = TestBed.inject(UnsavedChanges);
    await render();

    await openPreviewOfReminders('Recordatorios, tercera versión.');
    button(root(), 'Publicar la versión 3')!.click();
    (await dialogButton('.confirm-dialog__confirm')).click();
    (await expectRequest('POST', TEXTS)).flush(null, { status: 500, statusText: 'Error' });
    await shows(es.forms.unexpected);

    expect(changes.pending()).toBe(true);
  });

  it('stops tracking its text when the block goes away', async () => {
    const changes = TestBed.inject(UnsavedChanges);
    await render();

    button(purpose('APPOINTMENT_REMINDERS'), 'Corregir')!.click();
    await settle();
    await type('Recordatorios, tercera versión.');
    expect(changes.pending()).toBe(true);

    fixture.destroy();

    expect(changes.pending()).toBe(false);
  });

  it('explains a version published at the same time and stays on the preview', async () => {
    await render();

    await openPreviewOfReminders('Recordatorios, tercera versión.');
    button(root(), 'Publicar la versión 3')!.click();
    (await dialogButton('.confirm-dialog__confirm')).click();
    (await expectRequest('POST', TEXTS)).flush(
      {
        type: 'urn:dentasoft:problem:consent-text-version-conflict',
        title: 'Versión publicada a la vez',
        detail:
          'Se ha publicado otra versión del mismo texto al mismo tiempo. Vuelve a publicarlo.',
      },
      { status: 409, statusText: 'Conflict' },
    );

    await shows('Se ha publicado otra versión del mismo texto al mismo tiempo.');
    expect(root().querySelector('.legal-text__body--preview')).not.toBeNull();
  });

  it('offers to try again when the texts cannot be read', async () => {
    fixture = TestBed.createComponent(LegalTexts);
    fixture.detectChanges();
    (await expectRequest('GET', TEXTS)).flush(null, { status: 500, statusText: 'Error' });
    await shows(es.states.failed);

    button(root(), es.states.retry)!.click();
    (await expectRequest('GET', TEXTS)).flush(LEGAL_TEXTS);
    await shows('Vigente · versión 2');
  });

  it('says so when the role may not read the texts', async () => {
    fixture = TestBed.createComponent(LegalTexts);
    fixture.detectChanges();
    (await expectRequest('GET', TEXTS)).flush(null, { status: 403, statusText: 'Forbidden' });

    await shows(es.states.forbidden);
    expect(button(root(), es.states.retry)).toBeUndefined();
  });
});
