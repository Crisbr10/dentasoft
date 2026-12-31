import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { provideRouter } from '@angular/router';

import { TEST_PAGES, testGuide } from '../../../testing/guide';
import { es, translocoTesting } from '../../../testing/i18n';
import { GUIDE, Guide } from './guide';
import { GuideBlock, GuidePage } from './guide-model';
import { HelpPanelContent } from './help-panel-content';

const text = (value: string) => [{ kind: 'text' as const, text: value }];
const paragraph = (value: string): GuideBlock => ({ kind: 'paragraph', content: text(value) });

const BLOCKS: readonly GuideBlock[] = [
  { kind: 'heading', level: 2, id: 'antes-de-empezar', content: text('Antes de empezar') },
  paragraph('Lo de antes.'),
  { kind: 'heading', level: 2, id: 'pasos', content: text('Pasos') },
  {
    kind: 'list',
    ordered: true,
    items: [
      [
        paragraph('Pulsa el botón.'),
        { kind: 'image', src: 'media/guia/a.png', alt: 'El botón marcado', width: 10, height: 10 },
      ],
      [
        {
          kind: 'paragraph',
          content: [{ kind: 'page', page: 'bloqueos', content: text('Mira los bloqueos') }],
        },
      ],
    ],
  },
  paragraph('Verás la cita.'),
  { kind: 'heading', level: 2, id: 'conviene-saber', content: text('Conviene saber') },
  { kind: 'notice', blocks: [paragraph('Lo de después.')] },
];

describe('HelpPanelContent', () => {
  let fixture: ComponentFixture<HelpPanelContent>;
  let page: ReturnType<typeof vi.fn<() => Promise<GuidePage>>>;

  async function render(slug: string | null, screen = '/agenda'): Promise<HTMLElement> {
    const guide = testGuide();
    const main = TEST_PAGES.find((each) => each.slug === 'dar-una-cita')!;
    page = vi.fn(() => Promise.resolve({ ...main, blocks: BLOCKS }));
    const changed: Guide = {
      ...guide,
      sections: guide.sections.map((section) => ({
        ...section,
        pages: section.pages.map((each) =>
          each.slug === 'bloqueos' ? { ...each, screens: ['/agenda'] } : each,
        ),
      })),
      pages: { ...guide.pages, 'dar-una-cita': () => page() },
    };
    TestBed.configureTestingModule({
      imports: [HelpPanelContent, translocoTesting(), MatIconTestingModule],
      providers: [provideRouter([]), { provide: GUIDE, useValue: changed }],
    });
    fixture = TestBed.createComponent(HelpPanelContent);
    fixture.componentRef.setInput('slug', slug);
    fixture.componentRef.setInput('screen', screen);
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }

  afterEach(() => vi.unstubAllGlobals());

  it('shows the steps of the guide and nothing else of it, without the captures', async () => {
    const root = await render('dar-una-cita');

    expect(root.querySelector('h3')?.textContent).toBe('Dar una cita y buscar un hueco');
    expect(root.querySelectorAll('ol > li')).toHaveLength(2);
    expect(root.textContent).toContain('Verás la cita.');
    expect(root.textContent).not.toContain('Lo de antes.');
    expect(root.textContent).not.toContain('Lo de después.');
    expect(root.querySelector('img, app-guide-capture')).toBeNull();
  });

  it('opens every link in another tab, also the ones inside a step', async () => {
    const root = await render('dar-una-cita');
    const links = [...root.querySelectorAll('a')];

    expect(links.map((link) => link.getAttribute('href'))).toEqual([
      '/ayuda/bloqueos',
      '/ayuda/dar-una-cita',
      // The other guide of the screen, and then the one of its section.
      '/ayuda/bloqueos',
      '/ayuda/cancelar',
      '/ayuda',
    ]);
    expect(links.every((link) => link.target === '_blank')).toBe(true);
  });

  it('says that a screen has no guide, and offers the whole Help', async () => {
    const root = await render(null, '/pacientes/:id');

    expect(root.textContent).toContain(es.help.panel.none);
    expect(root.textContent).not.toContain(es.help.panel.more);
    expect([...root.querySelectorAll('a')].map((link) => link.getAttribute('href'))).toEqual([
      '/ayuda',
    ]);
    expect(root.querySelector('[role=status], [role=alert]')).toBeNull();
  });

  it('changes with the screen, and drops the answer of the one before', async () => {
    const root = await render('dar-una-cita');
    let answer: (page: GuidePage) => void = () => undefined;
    page.mockReturnValue(new Promise((resolve) => (answer = resolve)));
    fixture.componentRef.setInput('slug', 'alta');
    await fixture.whenStable();
    fixture.componentRef.setInput('slug', 'dar-una-cita');
    await fixture.whenStable();
    fixture.componentRef.setInput('slug', 'alta');
    await fixture.whenStable();
    answer({ ...TEST_PAGES[0], blocks: BLOCKS });
    await fixture.whenStable();

    expect(root.querySelector('h3')?.textContent).toBe('Dar de alta un paciente');
    expect(root.textContent).not.toContain('Verás la cita.');
  });

  it('never loads the page again when the guide is gone: it explains what to do', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: true }));
    const root = await render('dar-una-cita');
    page.mockRejectedValue(new TypeError('gone'));
    fixture.componentRef.setInput('slug', 'alta');
    await fixture.whenStable();
    fixture.componentRef.setInput('slug', 'dar-una-cita');
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root.querySelector('[role=alert]')?.textContent).toContain(es.help.panel.failed);
    });

    root.querySelector<HTMLElement>('app-help-panel-notice button')?.click();
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root.querySelector('[role=alert]')?.textContent).toContain(es.help.panel.outdated);
    });
    const link = root.querySelector<HTMLAnchorElement>('[role=alert] a');
    expect(link?.getAttribute('href')).toBe('/ayuda/dar-una-cita');
    expect(link?.target).toBe('_blank');
  });
});
