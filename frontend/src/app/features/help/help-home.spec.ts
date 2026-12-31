import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { provideRouter } from '@angular/router';

import { SECTIONS } from '../../../../generated/guide/catalogue';
import { testGuide } from '../../../testing/guide';
import { es, translocoTesting } from '../../../testing/i18n';
import { GUIDE, Guide } from './guide';
import { GuideSection } from './guide-model';
import { HelpAudience } from './help-audience';
import { HelpHome, USUAL_GUIDES } from './help-home';

describe('HelpHome', () => {
  let fixture: ComponentFixture<HelpHome>;

  async function open(guide: Guide = testGuide()): Promise<HTMLElement> {
    TestBed.configureTestingModule({
      imports: [HelpHome, MatIconTestingModule, translocoTesting()],
      providers: [
        provideRouter([]),
        { provide: GUIDE, useValue: guide },
        {
          provide: HelpAudience,
          useValue: { arrange: (sections: readonly GuideSection[]) => [...sections].reverse() },
        },
      ],
    });
    fixture = TestBed.createComponent(HelpHome);
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }
  const titles = (root: HTMLElement) =>
    [...root.querySelectorAll('h3')].map((title) => title.textContent);

  it('has the search first, and the sections in the order of its reader', async () => {
    const root = await open();
    expect(root.querySelector('h1')?.textContent).toBe(es.help.home.title);
    expect(root.querySelectorAll('app-help-search')).toHaveLength(1);
    expect(titles(root)).toEqual([
      'Plataforma',
      'Agenda',
      'Pacientes',
      'Configuración',
      'Primeros pasos',
    ]);
    expect(root.querySelector('#pacientes p')?.textContent).toBe(es.help.sections.pacientes);
  });

  it('shows some guides of a long section, and all of them on asking', async () => {
    const root = await open();
    const links = () => root.querySelectorAll('#pacientes a');
    expect(links()).toHaveLength(3);
    expect(root.querySelectorAll('#agenda button')).toHaveLength(0);

    const button = root.querySelector<HTMLElement>('#pacientes button');
    expect(button?.textContent?.trim()).toBe('Ver las 5 guías de Pacientes');
    button?.click();
    await fixture.whenStable();

    expect(links()).toHaveLength(5);
    expect(root.querySelector('#pacientes button')).toBeNull();
  });

  it('offers the tour and the usual guides only if they are written', async () => {
    const root = await open();
    expect(root.querySelector('.help-home__tour a')?.getAttribute('href')).toBe(
      '/ayuda/poner-en-marcha',
    );
    expect(root.querySelector('.help-home__usual a')?.getAttribute('href')).toBe(
      '/ayuda/dar-una-cita',
    );

    TestBed.resetTestingModule();
    const empty = await open(testGuide({ sections: [] }));
    expect(empty.querySelector('.help-home__tour, .help-home__usual')).toBeNull();
  });

  it('names the usual guides as they are in docs/guia/', () => {
    const written = SECTIONS.flatMap(({ pages }) => pages.map(({ slug }) => slug));
    expect(USUAL_GUIDES.filter((slug) => !written.includes(slug))).toEqual([]);
  });
});
