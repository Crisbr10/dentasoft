import { BreakpointObserver, Breakpoints } from '@angular/cdk/layout';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { ChangeDetectionStrategy, Component, input, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { MatTooltip } from '@angular/material/tooltip';
import { By } from '@angular/platform-browser';
import { Router, provideRouter } from '@angular/router';
import { BehaviorSubject, map } from 'rxjs';

import { stubDialog } from '../../../testing/dialog';
import { es, translocoTesting } from '../../../testing/i18n';
import { ApiConfiguration } from '../../api/api-configuration';
import { Session } from '../auth/session';
import { ActiveClinic, ClinicRole } from '../clinic/active-clinic';
import { HELP_PANEL_CONTENT } from './help-panel';
import { Shell } from './shell';
import { SIDEBAR_COLLAPSED_KEY } from './sidebar-state';

let created = 0;

/** A page that counts how many times it is created. */
@Component({
  selector: 'app-counting-page',
  template: '<input />',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class CountingPage {
  constructor() {
    created++;
  }
}

@Component({
  selector: 'app-panel-content',
  template: '{{ screen() }}',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class PanelContent {
  readonly slug = input.required<string | null>();
  readonly screen = input.required<string>();
}

describe('Shell', () => {
  let clinic: {
    id: ReturnType<typeof signal<string | null>>;
    roles: ReturnType<typeof signal<readonly ClinicRole[]>>;
    current: ReturnType<typeof signal<{ clinicId: string; name: string } | null>>;
    clinics: ReturnType<typeof signal<unknown[]>>;
    selectable: ReturnType<typeof signal<unknown[]>>;
    invitations: ReturnType<typeof signal<unknown[]>>;
    select: ReturnType<typeof vi.fn>;
  };
  let session: {
    isPlatformAdmin: ReturnType<typeof signal<boolean>>;
    userName: ReturnType<typeof signal<string | null>>;
    logout: ReturnType<typeof vi.fn>;
  };

  /** The width of the window, which a test may change with the shell on the screen. */
  let width: BehaviorSubject<number>;

  function matches(query: string | string[], pixels: number): boolean {
    return query === Breakpoints.Handset
      ? pixels < 600
      : pixels >= Number(/^\(min-width: (\d+)px\)$/.exec(String(query))?.[1]);
  }

  function configure(pixels = 1440): void {
    width = new BehaviorSubject(pixels);
    TestBed.configureTestingModule({
      imports: [Shell, translocoTesting(), MatIconTestingModule],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([
          { path: '', component: CountingPage },
          { path: 'pacientes', children: [{ path: ':id', component: CountingPage }] },
        ]),
        { provide: HELP_PANEL_CONTENT, useValue: () => Promise.resolve(PanelContent) },
        { provide: ApiConfiguration, useValue: { rootUrl: 'https://api.dentasoft.test' } },
        { provide: ActiveClinic, useValue: clinic },
        { provide: Session, useValue: session },
        {
          provide: BreakpointObserver,
          useValue: {
            observe: (query: string | string[]) =>
              width.pipe(map((pixels) => ({ matches: matches(query, pixels), breakpoints: {} }))),
          },
        },
      ],
    });
  }

  beforeEach(() => {
    created = 0;
    localStorage.clear();
    const clinics = [
      { clinicId: 'a', name: 'Clínica Norte' },
      { clinicId: 'b', name: 'Clínica Sur' },
    ];
    clinic = {
      id: signal<string | null>('a'),
      roles: signal<readonly ClinicRole[]>(['RECEPCION']),
      current: signal<{ clinicId: string; name: string } | null>(clinics[0]),
      clinics: signal<unknown[]>(clinics),
      selectable: signal<unknown[]>(clinics),
      invitations: signal<unknown[]>([]),
      select: vi.fn(() => true),
    };
    session = {
      isPlatformAdmin: signal(false),
      userName: signal<string | null>('Ana Prueba'),
      logout: vi.fn(),
    };
  });

  afterEach(() => localStorage.clear());

  async function render(): Promise<ComponentFixture<Shell>> {
    const fixture = TestBed.createComponent(Shell);
    await TestBed.inject(Router).navigateByUrl('/');
    await fixture.whenStable();
    return fixture;
  }

  function el(fixture: ComponentFixture<Shell>): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function toggle(root: HTMLElement): HTMLButtonElement {
    return root.querySelector<HTMLButtonElement>(`[aria-label="${es.layout.toggleMenu}"]`)!;
  }

  function sidenav(root: HTMLElement): HTMLElement {
    return root.querySelector<HTMLElement>('mat-sidenav')!;
  }

  function links(root: HTMLElement): string[] {
    return [...root.querySelectorAll('nav a')].map((link) => link.textContent?.trim() ?? '');
  }

  /** The tooltips of the entries of the side menu. */
  function navTooltips(fixture: ComponentFixture<Shell>): MatTooltip[] {
    return fixture.debugElement
      .queryAll(By.css('nav a'))
      .map((debug) => debug.injector.get(MatTooltip));
  }

  function groups(root: HTMLElement): [string, string[]][] {
    return [...root.querySelectorAll('nav [role=group]')].map((group) => [
      group.querySelector('.shell__group-title')?.textContent?.trim() ?? '',
      [...group.querySelectorAll('a')].map((link) => link.textContent?.trim() ?? ''),
    ]);
  }

  describe('frame', () => {
    beforeEach(() => configure());

    it('renders the top bar as the banner, the named navigation and the main content', async () => {
      const root = el(await render());

      const header = root.querySelector('header');
      expect(header?.textContent).toContain(es.app.name);
      expect(header?.closest('main, nav, aside, section')).toBeNull();
      expect(root.querySelector('nav')?.getAttribute('aria-label')).toBe(es.layout.mainNavigation);
      expect(root.querySelector('main router-outlet')).not.toBeNull();
      expect(root.querySelectorAll('main')).toHaveLength(1);
    });

    it('creates the page again when the active clinic changes, so it reads the new clinic’s data', async () => {
      const fixture = await render();
      expect(created).toBe(1);

      clinic.id.set('b');
      await fixture.whenStable();

      expect(created).toBe(2);
    });
  });

  describe('side menu', () => {
    beforeEach(() => configure());

    it('groups the entries under Clínica and Administración, and shows no empty Gestión', async () => {
      expect(groups(el(await render()))).toEqual([
        [
          es.layout.groups.clinic,
          [es.layout.nav.home, es.layout.nav.agenda, es.layout.nav.patients],
        ],
        [es.layout.groups.administration, [es.layout.nav.configuration]],
      ]);
    });

    it('names each group for assistive technology', async () => {
      const root = el(await render());

      for (const group of root.querySelectorAll('nav [role=group]')) {
        const title = group.querySelector('.shell__group-title');
        expect(title?.id).toBeTruthy();
        expect(group.getAttribute('aria-labelledby')).toBe(title?.id);
      }
    });

    it('shows a platform administrator without a clinic only Administración', async () => {
      clinic.roles.set([]);
      session.isPlatformAdmin.set(true);

      expect(groups(el(await render()))).toEqual([
        [es.layout.groups.administration, [es.layout.nav.configuration]],
      ]);
    });

    it('shows the configuration once to a platform administrator who works in a clinic', async () => {
      session.isPlatformAdmin.set(true);

      expect(links(el(await render()))).toEqual([
        es.layout.nav.home,
        es.layout.nav.agenda,
        es.layout.nav.patients,
        es.layout.nav.configuration,
      ]);
    });

    it('shows no group to someone without a role or the platform role', async () => {
      clinic.roles.set([]);

      expect(groups(el(await render()))).toEqual([]);
    });

    it('marks the current page for assistive technology', async () => {
      const root = el(await render());

      expect(root.querySelector('nav a')?.getAttribute('aria-current')).toBe('page');
      expect(root.querySelectorAll('nav a[aria-current=page]')).toHaveLength(1);
    });

    it('is open, with the names of the entries as text, until the user folds it', async () => {
      const fixture = await render();
      const root = el(fixture);

      expect(sidenav(root).classList).not.toContain('shell__sidenav--collapsed');
      expect(toggle(root).getAttribute('aria-expanded')).toBe('true');
      expect(root.querySelector('nav a')?.getAttribute('aria-label')).toBeNull();
      const tooltips = navTooltips(fixture);
      expect(tooltips).toHaveLength(4);
      expect(tooltips.every((tooltip) => tooltip.disabled)).toBe(true);
    });

    it('folds into the bar of icons, with each name in its aria-label and its tooltip', async () => {
      const fixture = await render();
      const root = el(fixture);

      toggle(root).click();
      await fixture.whenStable();

      expect(sidenav(root).classList).toContain('shell__sidenav--collapsed');
      expect(toggle(root).getAttribute('aria-expanded')).toBe('false');
      expect([...root.querySelectorAll('nav a')].map((a) => a.getAttribute('aria-label'))).toEqual([
        es.layout.nav.home,
        es.layout.nav.agenda,
        es.layout.nav.patients,
        es.layout.nav.configuration,
      ]);
      const tooltips = navTooltips(fixture);
      expect(tooltips.map((tooltip) => tooltip.message)).toEqual([
        es.layout.nav.home,
        es.layout.nav.agenda,
        es.layout.nav.patients,
        es.layout.nav.configuration,
      ]);
      expect(tooltips.every((tooltip) => !tooltip.disabled)).toBe(true);
    });

    it('unfolds again and remembers the choice on this device', async () => {
      const fixture = await render();
      const root = el(fixture);

      toggle(root).click();
      await fixture.whenStable();
      expect(localStorage.getItem(SIDEBAR_COLLAPSED_KEY)).toBe('true');
      toggle(root).click();
      await fixture.whenStable();

      expect(sidenav(root).classList).not.toContain('shell__sidenav--collapsed');
      expect(toggle(root).getAttribute('aria-expanded')).toBe('true');
      expect(localStorage.getItem(SIDEBAR_COLLAPSED_KEY)).toBe('false');
    });

    it('starts folded when it was left folded', async () => {
      localStorage.setItem(SIDEBAR_COLLAPSED_KEY, 'true');
      const root = el(await render());

      expect(sidenav(root).classList).toContain('shell__sidenav--collapsed');
      expect(toggle(root).getAttribute('aria-expanded')).toBe('false');
    });
  });

  describe('on a narrow screen', () => {
    beforeEach(() => configure(390));

    it('hides the side menu over the content until the menu button opens it', async () => {
      const fixture = await render();
      const root = el(fixture);

      expect(sidenav(root).classList).toContain('mat-drawer-over');
      expect(toggle(root).getAttribute('aria-expanded')).toBe('false');

      toggle(root).click();
      await fixture.whenStable();

      expect(toggle(root).getAttribute('aria-expanded')).toBe('true');
      // The bar of icons is for wide screens: the narrow menu always shows the names.
      expect(sidenav(root).classList).not.toContain('shell__sidenav--collapsed');
      expect(root.querySelector('nav a')?.getAttribute('aria-label')).toBeNull();
    });

    it('closes the menu after choosing an entry', async () => {
      const fixture = await render();
      const root = el(fixture);
      toggle(root).click();
      await fixture.whenStable();

      root.querySelector<HTMLAnchorElement>('nav a')?.click();
      await fixture.whenStable();

      expect(toggle(root).getAttribute('aria-expanded')).toBe('false');
    });
  });

  describe('the Help', () => {
    beforeEach(stubDialog);

    const help = (root: HTMLElement) =>
      root.querySelector<HTMLButtonElement>(`header [aria-label="${es.help.title}"]`)!;
    const panel = (root: HTMLElement) => root.querySelector('dialog')!;
    const folded = (root: HTMLElement) =>
      sidenav(root).classList.contains('shell__sidenav--collapsed');

    async function press(fixture: ComponentFixture<Shell>, button: HTMLElement): Promise<void> {
      button.click();
      await fixture.whenStable();
    }

    it('opens and closes with its button, which gets the focus back', async () => {
      configure();
      const fixture = await render();
      const root = el(fixture);
      document.body.append(root);

      expect(help(root).getAttribute('aria-expanded')).toBe('false');
      await press(fixture, help(root));
      expect(help(root).getAttribute('aria-expanded')).toBe('true');
      expect(help(root).getAttribute('aria-controls')).toBe(panel(root).id);
      expect(panel(root).dataset['way']).toBe('beside');
      expect(panel(root).contains(document.activeElement)).toBe(true);

      await press(fixture, help(root));
      expect(panel(root).open).toBe(false);
      expect(document.activeElement).toBe(help(root));
      root.remove();
    });

    it('knows the screen by its route, never by what is in the address', async () => {
      configure();
      const fixture = await render();
      const root = el(fixture);
      await press(fixture, help(root));
      expect(root.querySelector('app-panel-content')?.textContent).toBe('/');

      await TestBed.inject(Router).navigateByUrl('/pacientes/123?x=1');
      await fixture.whenStable();
      expect(root.querySelector('app-panel-content')?.textContent).toBe('/pacientes/:id');
    });

    it('keeps the same screen, with what is written, on opening, turning the tablet and closing', async () => {
      configure(1024);
      const fixture = await render();
      const root = el(fixture);
      const field = root.querySelector<HTMLInputElement>('main input')!;
      field.value = 'a medias';

      await press(fixture, help(root));
      for (const [pixels, way] of [
        [768, 'over'],
        [1024, 'beside'],
        [390, 'over'],
        [1440, 'beside'],
      ] as const) {
        width.next(pixels);
        await fixture.whenStable();
        expect(panel(root).dataset['way']).toBe(way);
      }
      await press(fixture, help(root));

      expect(created).toBe(1);
      expect(root.querySelector('main input')).toBe(field);
      expect(field.value).toBe('a medias');
    });

    it('folds the menu while they do not both fit, without changing what the user chose', async () => {
      configure(1024);
      const fixture = await render();
      const root = el(fixture);
      expect(folded(root)).toBe(false);

      await press(fixture, help(root));
      expect(folded(root)).toBe(true);
      // They may still unfold it.
      await press(fixture, toggle(root));
      expect(folded(root)).toBe(false);
      await press(fixture, toggle(root));
      expect(folded(root)).toBe(true);
      expect(localStorage.getItem(SIDEBAR_COLLAPSED_KEY)).toBeNull();

      await press(fixture, help(root));
      expect(folded(root)).toBe(false);
    });

    it('leaves the menu as it is when both fit', async () => {
      configure(1280);
      const fixture = await render();
      const root = el(fixture);
      await press(fixture, help(root));
      expect(folded(root)).toBe(false);
    });
  });
});
