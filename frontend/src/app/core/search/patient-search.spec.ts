import { ENTER, ESCAPE } from '@angular/cdk/keycodes';
import { OverlayContainer } from '@angular/cdk/overlay';
import { Location } from '@angular/common';
import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatAutocompleteTrigger } from '@angular/material/autocomplete';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { By } from '@angular/platform-browser';
import { Router, provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { PatientSummary } from '../../api/models/patient-summary';
import { ActiveClinic } from '../clinic/active-clinic';
import { PatientSearch } from './patient-search';
import { isApplePlatform } from './search-shortcut';

const API = 'https://api.dentasoft.test';
const SEARCH = `${API}/api/v1/clinic/patients/search`;

// Invented patients: never real data, not even in tests (AGENTS.md).
const ANA: PatientSummary = {
  id: '0190a1b2-0000-7000-8000-000000000001',
  recordNumber: 12,
  givenName: 'Ana',
  familyName: 'Prueba Ejemplo',
  birthDate: '1980-03-04',
  phone: '+34 600 000 001',
};
const LUIS: PatientSummary = {
  id: '0190a1b2-0000-7000-8000-000000000002',
  recordNumber: 13,
  givenName: 'Luis',
  familyName: 'Inventado',
};

function page(content: PatientSummary[], totalElements = content.length) {
  return { content, page: { number: 0, size: 8, totalElements, totalPages: 1 } };
}

describe('PatientSearch', () => {
  let fixture: ComponentFixture<PatientSearch>;
  let http: HttpTestingController;
  let clinicId: ReturnType<typeof signal<string | null>>;

  beforeEach(async () => {
    // What the wait of the search uses (rxjs timer), and the frames, so no test depends on a real
    // one. Angular's own scheduler keeps its real setTimeout, so a bare whenStable ends.
    vi.useFakeTimers({
      toFake: ['setInterval', 'clearInterval', 'requestAnimationFrame', 'cancelAnimationFrame'],
    });
    clinicId = signal<string | null>('a');
    TestBed.configureTestingModule({
      imports: [PatientSearch, translocoTesting(), MatIconTestingModule],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        { provide: ActiveClinic, useValue: { id: clinicId } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(PatientSearch);
    await fixture.whenStable();
  });

  afterEach(() => {
    http.verify();
    vi.useRealTimers();
    vi.restoreAllMocks();
  });

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function input(): HTMLInputElement {
    return root().querySelector('input')!;
  }

  /** The list of results floats in the overlay container, outside the component. */
  function panel(): HTMLElement {
    return TestBed.inject(OverlayContainer).getContainerElement();
  }

  function options(): string[] {
    return [...panel().querySelectorAll('mat-option')].map(
      (option) => option.textContent?.replace(/\s+/g, ' ').trim() ?? '',
    );
  }

  function trigger(): MatAutocompleteTrigger {
    return fixture.debugElement
      .query(By.directive(MatAutocompleteTrigger))
      .injector.get(MatAutocompleteTrigger);
  }

  /** Types as a person does: with the field focused, and the browser telling the app about it. */
  async function type(text: string): Promise<void> {
    input().focus();
    input().value = text;
    input().dispatchEvent(new Event('input', { bubbles: true }));
    await fixture.whenStable();
  }

  /** A key pressed in the field, the way Angular Material reads it (key code and key). */
  function pressKey(keyCode: number, key: string): void {
    input().dispatchEvent(
      new KeyboardEvent('keydown', { keyCode, key, bubbles: true, cancelable: true }),
    );
  }

  async function wait(ms: number): Promise<void> {
    await vi.advanceTimersByTimeAsync(ms);
    await fixture.whenStable();
  }

  function searches(): TestRequest[] {
    return http.match((request) => request.url === SEARCH);
  }

  async function searchFor(text: string, found: PatientSummary[], total = found.length) {
    await type(text);
    await wait(300);
    const [request] = searches();
    request.flush(page(found, total));
    await fixture.whenStable();
    // Angular Material activates the first option a tick after the options change.
    await wait(0);
    return request;
  }

  it('is a named search region with a labelled field that announces its shortcut', async () => {
    const region = root().querySelector('search');
    expect(region?.getAttribute('aria-label')).toBe(es.layout.search.region);
    expect(input().getAttribute('aria-label')).toBe(es.layout.search.label);
    expect(input().getAttribute('placeholder')).toBe(es.layout.search.placeholder);
    expect(input().getAttribute('aria-keyshortcuts')).toBe('Control+K Meta+K');
    expect(input().getAttribute('role')).toBe('combobox');
    expect(root().querySelector('kbd')?.textContent?.trim()).toBe(es.layout.search.shortcutCtrl);
    const hint = root().querySelector(`#${input().getAttribute('aria-describedby')}`);
    expect(hint?.textContent).toContain(es.layout.search.shortcutCtrl);
  });

  it('shows ⌘K as the shortcut on a Mac', async () => {
    vi.spyOn(navigator, 'platform', 'get').mockReturnValue('MacIntel');
    fixture = TestBed.createComponent(PatientSearch);
    await fixture.whenStable();

    expect(isApplePlatform()).toBe(true);
    expect(root().querySelector('kbd')?.textContent?.trim()).toBe(es.layout.search.shortcutMeta);
  });

  describe('when to search', () => {
    it('does not search with fewer than 3 characters, and says how many are needed', async () => {
      await type('an');
      await wait(1000);

      expect(searches()).toHaveLength(0);
      expect(options()).toEqual([es.layout.search.tooShort]);
    });

    it('does not count spaces around the text', async () => {
      await type('  a  ');
      await wait(1000);

      expect(searches()).toHaveLength(0);
    });

    it('searches 300 ms after the last key, not before', async () => {
      await type('ana');
      await wait(299);
      expect(searches()).toHaveLength(0);

      await wait(1);

      expect(searches()).toHaveLength(1);
    });

    it('asks once for the text typed in quick succession', async () => {
      await type('ana');
      await wait(200);
      await type('anab');
      await wait(200);
      await type('anabe');
      await wait(299);
      expect(searches()).toHaveLength(0);

      await wait(1);

      const found = searches();
      expect(found).toHaveLength(1);
      expect(found[0].request.body).toEqual({ name: 'anabe' });
    });

    it('does not ask again for the same text', async () => {
      await searchFor('ana', [ANA]);

      await type('ana ');
      await wait(1000);

      expect(searches()).toHaveLength(0);
    });

    it('cancels the previous request when the text changes', async () => {
      await type('ana');
      await wait(300);
      const [first] = searches();
      expect(first.cancelled).toBe(false);

      await type('anab');

      expect(first.cancelled).toBe(true);
      await wait(300);
      expect(searches()).toHaveLength(1);
    });

    it('cancels the request in flight when the text becomes too short', async () => {
      await type('ana');
      await wait(300);
      const [request] = searches();

      await type('a');

      expect(request.cancelled).toBe(true);
      await wait(1000);
      expect(searches()).toHaveLength(0);
    });

    it('asks for the first few patients by name only, as a POST body', async () => {
      await type('  Prueba ');
      await wait(300);

      const [request] = searches();
      expect(request.request.method).toBe('POST');
      expect(request.request.body).toEqual({ name: 'Prueba' });
      expect(request.request.params.get('page')).toBe('0');
      expect(request.request.params.get('size')).toBe('8');
      expect(request.request.urlWithParams).not.toContain('Prueba');
      request.flush(page([]));
    });
  });

  describe('the text of the search', () => {
    it('never reaches the address of the screen', async () => {
      const router = TestBed.inject(Router);
      const navigate = vi.spyOn(router, 'navigate');
      const navigateByUrl = vi.spyOn(router, 'navigateByUrl');
      await searchFor('Prueba', [ANA]);

      expect(router.url).toBe('/');
      expect(TestBed.inject(Location).path()).toBe('');
      expect(navigate).not.toHaveBeenCalled();
      expect(navigateByUrl).not.toHaveBeenCalled();
    });

    it('is never written to the console', async () => {
      const logs = (['log', 'info', 'warn', 'error', 'debug'] as const).map((method) =>
        vi.spyOn(console, method).mockImplementation(() => undefined),
      );
      await type('Prueba');
      await wait(300);
      searches()[0].flush('nope', { status: 500, statusText: 'Server Error' });
      await fixture.whenStable();

      for (const log of logs) {
        expect(log).not.toHaveBeenCalled();
      }
    });

    it('is not sent while no clinic is active', async () => {
      clinicId.set(null);
      await fixture.whenStable();

      await type('ana');
      await wait(300);

      expect(searches()).toEqual([]);
    });

    it('is forgotten when the active clinic changes', async () => {
      await searchFor('ana', [ANA]);
      expect(options()).toHaveLength(1);

      clinicId.set('b');
      await fixture.whenStable();

      expect(input().value).toBe('');
      expect(options()).toEqual([]);
    });
  });

  describe('results', () => {
    it('shows each patient’s name and record number, and nothing else', async () => {
      await searchFor('ana', [ANA, LUIS]);

      expect(options()).toEqual([
        'Prueba Ejemplo, Ana Historia n.º 12',
        'Inventado, Luis Historia n.º 13',
      ]);
      expect(panel().textContent).not.toContain('600 000 001');
      expect(panel().textContent).not.toContain('1980');
    });

    it('opens the patient by its id only when an option is clicked, and leaves the field empty', async () => {
      const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
      await searchFor('ana', [ANA, LUIS]);

      panel().querySelectorAll<HTMLElement>('mat-option')[1].click();
      await fixture.whenStable();

      expect(navigate).toHaveBeenCalledTimes(1);
      expect(navigate).toHaveBeenCalledWith(['/pacientes', LUIS.id]);
      expect(input().value).toBe('');
      expect(trigger().panelOpen).toBe(false);
      expect(searches()).toHaveLength(0);
    });

    it('opens the first patient with Enter', async () => {
      const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
      await searchFor('ana', [ANA, LUIS]);

      pressKey(ENTER, 'Enter');
      await fixture.whenStable();

      expect(navigate).toHaveBeenCalledWith(['/pacientes', ANA.id]);
    });

    it('closes the list with Escape', async () => {
      await searchFor('ana', [ANA]);
      expect(trigger().panelOpen).toBe(true);

      pressKey(ESCAPE, 'Escape');
      await fixture.whenStable();

      expect(trigger().panelOpen).toBe(false);
    });

    it('says when nothing matches', async () => {
      await searchFor('zzz', []);

      expect(options()).toEqual([es.layout.search.empty]);
    });

    it('says when there are more patients than the list shows', async () => {
      await searchFor('ana', [ANA, LUIS], 20);

      expect(options()).toEqual([
        'Prueba Ejemplo, Ana Historia n.º 12',
        'Inventado, Luis Historia n.º 13',
        es.layout.search.more,
      ]);
    });

    it('says it is searching while it waits', async () => {
      await type('ana');
      await wait(300);

      expect(options()).toEqual([es.layout.search.loading]);
      searches()[0].flush(page([]));
    });

    it('says the search failed, and searches again when the text changes', async () => {
      await type('ana');
      await wait(300);
      searches()[0].flush('nope', { status: 500, statusText: 'Server Error' });
      await fixture.whenStable();
      expect(options()).toEqual([es.layout.search.error]);

      await searchFor('anab', [ANA]);

      expect(options()).toHaveLength(1);
    });

    it('searches the same text again after a failure, so «Inténtalo de nuevo» is possible', async () => {
      await type('ana');
      await wait(300);
      searches()[0].flush('nope', { status: 500, statusText: 'Server Error' });
      await fixture.whenStable();

      await type('ana ');
      await wait(300);

      const retried = searches();
      expect(retried).toHaveLength(1);
      retried[0].flush(page([ANA]));
    });

    it('does not offer the disabled lines as choices', async () => {
      await searchFor('zzz', []);

      panel().querySelector<HTMLElement>('mat-option')?.click();
      await fixture.whenStable();

      expect(input().value).toBe('zzz');
    });
  });

  describe('shortcut', () => {
    function press(init: KeyboardEventInit): KeyboardEvent {
      const event = new KeyboardEvent('keydown', { bubbles: true, cancelable: true, ...init });
      document.dispatchEvent(event);
      return event;
    }

    it('focuses the field with Ctrl+K and keeps the browser from using it', async () => {
      await fixture.whenStable();
      expect(document.activeElement).not.toBe(input());

      const event = press({ key: 'k', ctrlKey: true });

      expect(document.activeElement).toBe(input());
      expect(event.defaultPrevented).toBe(true);
    });

    it('focuses the field with ⌘K', async () => {
      await fixture.whenStable();

      press({ key: 'K', metaKey: true });

      expect(document.activeElement).toBe(input());
    });

    it('ignores K alone and the combinations that are other shortcuts', async () => {
      await fixture.whenStable();

      for (const init of [
        { key: 'k' },
        { key: 'k', ctrlKey: true, shiftKey: true },
        { key: 'k', ctrlKey: true, altKey: true },
        { key: 'j', ctrlKey: true },
      ]) {
        const event = press(init);
        expect(event.defaultPrevented).toBe(false);
      }
      expect(document.activeElement).not.toBe(input());
    });
  });
});
