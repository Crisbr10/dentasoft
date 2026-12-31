import { TestBed } from '@angular/core/testing';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { Title } from '@angular/platform-browser';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';

import { TEST_PAGES, testGuide } from '../../../testing/guide';
import { es, translocoTesting } from '../../../testing/i18n';
import { GUIDE, Guide } from './guide';
import { GuidePage } from './guide-model';
import { HelpDownload } from './help-download';
import { HELP_ROUTES } from './help.routes';

describe('HelpPage', () => {
  let harness: RouterTestingHarness;
  const again = vi.fn();
  const scrollIntoView = vi.fn();

  beforeEach(() => {
    again.mockReset().mockImplementation((download: () => Promise<unknown>) => download());
    // jsdom does not lay anything out.
    Element.prototype.scrollIntoView = scrollIntoView.mockReset();
    vi.spyOn(window, 'scrollTo').mockImplementation(() => undefined);
  });

  async function open(address: string, guide: Guide = testGuide()): Promise<HTMLElement> {
    TestBed.configureTestingModule({
      imports: [MatIconTestingModule, translocoTesting()],
      providers: [
        provideRouter([{ path: 'ayuda', children: HELP_ROUTES }]),
        { provide: GUIDE, useValue: guide },
        { provide: HelpDownload, useValue: { again } },
      ],
    });
    harness = await RouterTestingHarness.create();
    document.body.append(harness.fixture.nativeElement as HTMLElement);
    return go(address);
  }

  async function go(address: string): Promise<HTMLElement> {
    await harness.navigateByUrl(address);
    await harness.fixture.whenStable();
    return harness.fixture.nativeElement as HTMLElement;
  }

  afterEach(() => (harness.fixture.nativeElement as HTMLElement).remove());

  it('shows the guide, what is on it and the ones around it', async () => {
    const root = await open('/ayuda/bloqueos');

    expect(root.querySelector('h1')?.textContent).toBe('Horarios, festivos y bloqueos');
    expect(root.querySelector('.help-page__who')?.textContent?.trim()).toBe(
      'Quién puede hacerlo: Recepción.',
    );
    expect(
      [...root.querySelectorAll('.help-page__headings a')].map((a) => a.getAttribute('href')),
    ).toEqual(['/ayuda/bloqueos#pasos', '/ayuda/bloqueos#si-algo-no-sale']);
    expect(root.querySelector('.help-page__updated')?.textContent).toContain('31/12/2026');
    expect(
      [...root.querySelectorAll('.help-page__other')].map((a) => a.getAttribute('href')),
    ).toEqual(['/ayuda/usuarios', '/ayuda/buscar-paciente']);
    expect(root.querySelector('app-help-menu [aria-current=page]')?.textContent).toContain(
      'bloqueos',
    );
    expect(TestBed.inject(Title).getTitle()).toBe(
      'Horarios, festivos y bloqueos · Ayuda · Dentasoft',
    );
  });

  it('goes to the heading of the address, also once the guide is open', async () => {
    const root = await open('/ayuda/bloqueos#si-algo-no-sale');
    expect(document.activeElement?.id).toBe('si-algo-no-sale');

    await go('/ayuda/bloqueos#pasos');
    expect(document.activeElement?.id).toBe('pasos');
    expect(scrollIntoView).toHaveBeenCalledTimes(2);
    expect(root.querySelector('h1')?.textContent).toContain('bloqueos');
  });

  it('starts another guide from the top, with the focus in it', async () => {
    const root = await open('/ayuda/bloqueos');
    expect(window.scrollTo).not.toHaveBeenCalled();

    await go('/ayuda/alta');
    expect(root.querySelector('h1')?.textContent).toBe('Dar de alta un paciente');
    expect(window.scrollTo).toHaveBeenCalledWith(0, 0);
    expect(document.activeElement).toBe(root.querySelector('main'));
  });

  it('says that there is no such guide, with the search and the menu', async () => {
    const root = await open('/ayuda/constructor');
    expect(root.querySelector('[role=status]')?.textContent).toBe(es.help.page.notFound);
    expect(root.querySelector('app-help-search')).not.toBeNull();
    expect(root.querySelectorAll('app-help-menu a')).toHaveLength(TEST_PAGES.length);
  });

  it('says that a guide was not downloaded, and shows it on trying again', async () => {
    const guide = testGuide();
    const alta = vi
      .fn()
      .mockRejectedValueOnce(new Error('offline'))
      .mockImplementation(guide.pages['alta']);
    const root = await open('/ayuda/alta', { ...guide, pages: { ...guide.pages, alta } });

    expect(root.querySelector('h1')?.textContent).toBe('Dar de alta un paciente');
    expect(root.querySelector('[role=alert]')?.textContent).toContain(es.states.failed);

    root.querySelector<HTMLElement>('[role=alert] button')?.click();
    await harness.fixture.whenStable();
    expect(again).toHaveBeenCalledTimes(1);
    expect(root.querySelector('ol')).not.toBeNull();
  });

  it('drops the answer of a guide that is no longer the open one', async () => {
    const guide = testGuide();
    let answer: (page: GuidePage) => void = () => undefined;
    const alta = () => new Promise<GuidePage>((resolve) => (answer = resolve));
    const root = await open('/ayuda/alta', { ...guide, pages: { ...guide.pages, alta } });
    await go('/ayuda/baja');
    answer(TEST_PAGES[4]);
    await harness.fixture.whenStable();

    expect(root.querySelector('.help-page__intro')?.textContent).toContain('dar de baja');
  });

  it('unfolds everything on paper, and leaves it as it was', async () => {
    const root = await open('/ayuda/alta');
    const folded = () => [...root.querySelectorAll('details')].map(({ open: isOpen }) => isOpen);
    expect(folded()).toEqual([true, false]);

    window.dispatchEvent(new Event('beforeprint'));
    expect(folded()).toEqual([true, true]);
    window.dispatchEvent(new Event('afterprint'));
    expect(folded()).toEqual([true, false]);
  });

  it('opens every guide in a dialog where its column does not fit', async () => {
    const root = await open('/ayuda/alta');
    root.querySelector<HTMLElement>('app-help-layout button[helpMenuButton]')?.click();
    await harness.fixture.whenStable();

    const dialog = document.querySelector('mat-dialog-container');
    expect(dialog?.querySelector('h2')?.textContent).toBe(es.help.menu.open);
    dialog?.querySelector<HTMLElement>('a[href="/ayuda/baja"]')?.click();
    await harness.fixture.whenStable();

    await vi.waitFor(() => expect(document.querySelector('mat-dialog-container')).toBeNull());
    expect(root.querySelector('h1')?.textContent).toBe('Dar de baja y reactivar');
  });
});
