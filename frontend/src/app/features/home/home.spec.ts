import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatIconTestingModule } from '@angular/material/icon/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { RuntimeConfigStore } from '../../core/config/runtime-config';
import { Home } from './home';

const HEALTH_URL = 'https://api.dentasoft.test/actuator/health';

describe('Home', () => {
  let fixture: ComponentFixture<Home>;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [Home, translocoTesting(), MatIconTestingModule],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        {
          provide: RuntimeConfigStore,
          useValue: {
            config: {
              apiUrl: 'https://api.dentasoft.test',
              authUrl: 'https://auth.dentasoft.test',
            },
          },
        },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(Home);
  });

  afterEach(() => http.verify());

  /** Renders while the health request is pending (the app is not stable until it ends). */
  function render(): void {
    TestBed.tick();
  }

  /** Renders once the health request has an answer. */
  async function settle(): Promise<void> {
    await fixture.whenStable();
  }

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function status(): string | null {
    return root().querySelector('[data-status]')?.getAttribute('data-status') ?? null;
  }

  /** The text of the notices of a kind that have something to say. */
  function alerts(kind: 'info' | 'success' | 'error'): string[] {
    return Array.from(root().querySelectorAll(`app-alert .alert--${kind}`))
      .map((alert) => alert.textContent?.trim() ?? '')
      .filter((text) => text !== '');
  }

  it('shows the page header and a notice while it checks the API from config.json', () => {
    render();

    expect(root().querySelector('app-page h1')?.textContent?.trim()).toBe(es.home.title);
    expect(root().querySelector('app-form-section h2')?.textContent?.trim()).toBe(
      es.home.health.title,
    );
    expect(status()).toBe('checking');
    expect(alerts('info')).toEqual([es.home.health.checking]);
    expect(alerts('error')).toEqual([]);
    expect(root().querySelector<HTMLButtonElement>('app-action-bar button')?.disabled).toBe(true);
    http.expectOne(HEALTH_URL).flush({ status: 'UP' });
  });

  it('reports a healthy server', async () => {
    render();
    http.expectOne(HEALTH_URL).flush({ status: 'UP' });
    await settle();

    expect(status()).toBe('up');
    expect(alerts('success')).toEqual([es.home.health.up]);
    expect(alerts('info')).toEqual([]);
  });

  it('reports a server that answers but is down', async () => {
    render();
    http
      .expectOne(HEALTH_URL)
      .flush({ status: 'DOWN' }, { status: 503, statusText: 'Service Unavailable' });
    await settle();

    expect(status()).toBe('down');
    // An error is announced at once (role="alert").
    expect(root().querySelector('app-alert [role="alert"]')?.textContent?.trim()).toBe(
      es.home.health.down,
    );
  });

  it('reports an unreachable server and checks again on retry', async () => {
    render();
    http.expectOne(HEALTH_URL).error(new ProgressEvent('error'));
    await settle();

    expect(status()).toBe('unreachable');
    expect(alerts('error')).toEqual([es.home.health.unreachable]);

    const retry = root().querySelector<HTMLButtonElement>('app-action-bar button');
    expect(retry?.disabled).toBe(false);
    expect(retry?.textContent).toContain(es.home.health.retry);
    retry?.click();
    render();
    http.expectOne(HEALTH_URL).flush({ status: 'UP' });
    await settle();

    expect(status()).toBe('up');
  });
});
