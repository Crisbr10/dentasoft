import { Type, computed, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { FormControl } from '@angular/forms';

import { UnsavedChanges, unsavedChangesGuard } from '../../shared/forms/unsaved-changes';
import { ConfigurationLayout } from './configuration-layout';
import { CONFIGURATION_ROUTES } from './configuration.routes';
import { ConfigurationIndex, NoAccess } from './configuration-pages';
import { ConfigurationSections, SECTIONS, VisibleEntry } from './configuration-sections';

describe('configuration area', () => {
  let visible: ReturnType<typeof signal<readonly VisibleEntry[]>>;
  let ensureLoaded: ReturnType<typeof vi.fn>;

  beforeEach(() => {
    visible = signal<readonly VisibleEntry[]>([
      { ...SECTIONS[0], access: 'EDIT' },
      { ...SECTIONS[2], access: 'VIEW' },
    ]);
    ensureLoaded = vi.fn(() => Promise.resolve());
    TestBed.configureTestingModule({
      imports: [translocoTesting()],
      providers: [
        provideRouter([]),
        UnsavedChanges,
        {
          provide: ConfigurationSections,
          useValue: { visible: computed(() => visible()), ensureLoaded },
        },
      ],
    });
  });

  async function render<T>(component: Type<T>): Promise<ComponentFixture<T>> {
    const fixture = TestBed.createComponent(component);
    await fixture.whenStable();
    return fixture;
  }

  function root(fixture: ComponentFixture<unknown>): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  describe('ConfigurationLayout', () => {
    it('lists only the sections the user sees, marking those they only see', async () => {
      const links = [...root(await render(ConfigurationLayout)).querySelectorAll('nav a')];

      expect(links.map((link) => link.getAttribute('href'))).toEqual([
        '/clinica',
        '/profesionales',
      ]);
      expect(links[0].textContent).toContain(es.configuration.sections.CLINIC);
      expect(links[0].textContent).not.toContain(es.configuration.viewOnly);
      expect(links[1].textContent).toContain(es.configuration.sections.PRACTITIONERS);
      expect(links[1].textContent).toContain(es.configuration.viewOnly);
    });
  });

  describe('ConfigurationLayout as a settings page', () => {
    it('is a wide page with the area as its only h1, the menu on the left and the section on the right', async () => {
      const page = root(await render(ConfigurationLayout));

      expect(page.querySelector('app-page')?.getAttribute('data-width')).toBe('wide');
      const titles = page.querySelectorAll('h1');
      expect(titles).toHaveLength(1);
      expect(titles[0].closest('app-page-header')).not.toBeNull();
      expect(titles[0].textContent?.trim()).toBe(es.configuration.title);
      expect(page.querySelector('app-settings-layout .settings__menu nav')).not.toBeNull();
      expect(
        page.querySelector('app-settings-layout .settings__content router-outlet'),
      ).not.toBeNull();
    });

    it('keeps the browser from closing the page while a block has unsaved changes', async () => {
      await render(ConfigurationLayout);
      const changed = new FormControl('Clínica Norte');
      TestBed.inject(UnsavedChanges).track(changed);
      const leave = () => {
        const event = new Event('beforeunload', { cancelable: true });
        window.dispatchEvent(event);
        return event.defaultPrevented;
      };

      expect(leave()).toBe(false);
      changed.markAsDirty();
      expect(leave()).toBe(true);
    });
  });

  describe('routes', () => {
    it('ask before leaving any section with unsaved changes, sharing one record of them', () => {
      const [area] = CONFIGURATION_ROUTES;
      const sections = area.children!.filter((route) => route.data?.['section']);

      expect(area.providers).toContain(UnsavedChanges);
      expect(sections.length).toBeGreaterThan(0);
      for (const section of sections) {
        expect(section.canDeactivate).toEqual([unsavedChangesGuard]);
      }
    });
  });

  describe('NoAccess', () => {
    it('says the user may not see the section and leads back to the area', async () => {
      const page = root(await render(NoAccess));

      expect(page.textContent).toContain(es.configuration.noAccess.title);
      expect(page.textContent).toContain(es.configuration.noAccess.text);
      expect(page.querySelector('a')?.getAttribute('href')).toBe('/configuracion');
    });
  });

  describe('ConfigurationIndex', () => {
    it('says the sections could not be read and opens the first one when they can', async () => {
      const navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
      const page = root(await render(ConfigurationIndex));
      expect(page.querySelector('app-alert [role="alert"]')?.textContent).toContain(
        es.configuration.loadError,
      );

      (page.querySelector('button') as HTMLButtonElement).click();

      await vi.waitFor(() => expect(navigate).toHaveBeenCalledWith('/configuracion/clinica'));
      expect(ensureLoaded).toHaveBeenCalled();
    });

    it('sends the user to the «sin acceso» page when the retry finds no section', async () => {
      visible.set([]);
      const navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
      const page = root(await render(ConfigurationIndex));

      (page.querySelector('button') as HTMLButtonElement).click();

      await vi.waitFor(() => expect(navigate).toHaveBeenCalledWith('/configuracion/sin-acceso'));
    });

    it('keeps the message when reading them fails again', async () => {
      ensureLoaded.mockRejectedValue(new Error('offline'));
      const navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl');
      const fixture = await render(ConfigurationIndex);

      (root(fixture).querySelector('button') as HTMLButtonElement).click();
      await fixture.whenStable();

      expect(root(fixture).textContent).toContain(es.configuration.loadError);
      expect(navigate).not.toHaveBeenCalled();
    });
  });
});
