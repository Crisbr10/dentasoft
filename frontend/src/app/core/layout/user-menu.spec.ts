import { OverlayContainer } from '@angular/cdk/overlay';
import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { Session } from '../auth/session';
import { ActiveClinic, ClinicRole } from '../clinic/active-clinic';
import { PageExit } from '../leaving/page-exit';
import { PREFERENCES_ROUTE, UserMenu } from './user-menu';

describe('UserMenu', () => {
  let userName: ReturnType<typeof signal<string | null>>;
  let roles: ReturnType<typeof signal<readonly ClinicRole[]>>;
  let logout: ReturnType<typeof vi.fn>;
  let fixture: ComponentFixture<UserMenu>;

  beforeEach(() => {
    userName = signal<string | null>('Ana Prueba');
    roles = signal<readonly ClinicRole[]>(['RECEPCION']);
    logout = vi.fn();
    TestBed.configureTestingModule({
      imports: [UserMenu, translocoTesting(), MatIconTestingModule],
      providers: [
        provideRouter([]),
        { provide: Session, useValue: { userName, logout } },
        { provide: ActiveClinic, useValue: { roles } },
      ],
    });
  });

  async function render(): Promise<HTMLElement> {
    fixture = TestBed.createComponent(UserMenu);
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }

  async function open(root: HTMLElement): Promise<HTMLElement[]> {
    root.querySelector('button')?.click();
    await fixture.whenStable();
    return [
      ...TestBed.inject(OverlayContainer)
        .getContainerElement()
        .querySelectorAll<HTMLElement>('[role=menuitem]'),
    ];
  }

  it('is a button with the name of the user that opens a menu', async () => {
    const button = (await render()).querySelector('button');

    expect(button?.textContent).toContain('Ana Prueba');
    expect(button?.getAttribute('aria-label')).toBe(
      es.layout.user.menu.replace('{{ name }}', 'Ana Prueba'),
    );
    expect(button?.getAttribute('aria-haspopup')).toBe('menu');
  });

  it('says «Mi cuenta» when the token has no name', async () => {
    userName.set(null);
    const button = (await render()).querySelector('button');

    expect(button?.textContent).toContain(es.layout.user.account);
  });

  it('shows the whole name in the menu, which the button may shorten or hide', async () => {
    await open(await render());

    const name = document.querySelector('.user-menu__full-name');
    expect(name?.textContent?.trim()).toBe('Ana Prueba');
    // The aria-label of the button already says it, and a menu only holds entries.
    expect(name?.getAttribute('aria-hidden')).toBe('true');
  });

  it('offers the preferences and the way out', async () => {
    const items = await open(await render());

    expect(items.map((item) => item.textContent?.trim())).toEqual([
      es.layout.user.preferences,
      es.layout.logout,
    ]);
    expect(items[0].getAttribute('href')).toBe('/configuracion/preferencias');
    expect(PREFERENCES_ROUTE).toBe('/configuracion/preferencias');
  });

  it('logs out', async () => {
    const items = await open(await render());

    items[1].click();
    await fixture.whenStable();

    expect(logout).toHaveBeenCalledTimes(1);
  });

  it('logs out only if the user agrees to lose what is unsaved', async () => {
    const mayLeave = vi.spyOn(TestBed.inject(PageExit), 'mayLeave').mockResolvedValue(false);
    const items = await open(await render());

    items[1].click();
    await fixture.whenStable();

    expect(mayLeave).toHaveBeenCalledExactlyOnceWith({ loggingOut: true });
    expect(logout).not.toHaveBeenCalled();
  });

  it('hides the preferences from a user without a clinic, such as a platform administrator', async () => {
    roles.set([]);
    const items = await open(await render());

    expect(items.map((item) => item.textContent?.trim())).toEqual([es.layout.logout]);
  });
});
