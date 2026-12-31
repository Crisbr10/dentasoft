import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { GuideBlocks } from './guide-blocks';
import { GuideBlock, GuideInline } from './guide-model';
import { HelpDownload } from './help-download';

const text = (value: string): GuideInline => ({ kind: 'text', text: value });
const CAPTURE: GuideBlock = {
  kind: 'image',
  src: 'media/guia/dar-abc.png',
  alt: 'El botón «Dar cita» marcado',
  width: 400,
  height: 120,
};

describe('GuideBlocks', () => {
  let fixture: ComponentFixture<GuideBlocks>;
  const again = vi.fn();

  async function draw(...blocks: GuideBlock[]): Promise<HTMLElement> {
    again.mockReset();
    TestBed.configureTestingModule({
      imports: [GuideBlocks, MatIconTestingModule, translocoTesting()],
      providers: [provideRouter([]), { provide: HelpDownload, useValue: { again } }],
    });
    fixture = TestBed.createComponent(GuideBlocks);
    fixture.componentRef.setInput('blocks', blocks);
    await fixture.whenStable();
    return fixture.nativeElement as HTMLElement;
  }

  it('keeps the spaces of a text as they are written', async () => {
    const root = await draw({
      kind: 'paragraph',
      content: [
        text('Pulsa '),
        { kind: 'strong', content: [text('Dar cita')] },
        text(', el '),
        { kind: 'em', content: [text('día')] },
        text('.'),
      ],
    });
    expect(root.querySelector('p')?.textContent).toBe('Pulsa Dar cita, el día.');
    expect(root.querySelector('strong')?.textContent).toBe('Dar cita');
  });

  it('shows what looks like HTML as text', async () => {
    const root = await draw({ kind: 'paragraph', content: [text('<img src=x onerror=alert(1)>')] });
    expect(root.querySelector('img')).toBeNull();
    expect(root.querySelector('p')?.textContent).toBe('<img src=x onerror=alert(1)>');
  });

  it('links to a guide, to a heading and to another site', async () => {
    const root = await draw({
      kind: 'paragraph',
      content: [
        { kind: 'page', page: 'alta', content: [text('uno')] },
        { kind: 'page', page: 'alta', anchor: 'pasos', content: [text('dos')] },
        { kind: 'site', url: 'https://aepd.test/x', content: [text('tres')] },
      ],
    });
    const links = [...root.querySelectorAll('a')];
    expect(links.map((link) => link.getAttribute('href'))).toEqual([
      '/ayuda/alta',
      '/ayuda/alta#pasos',
      'https://aepd.test/x',
    ]);
    expect(links[2].rel).toBe('noreferrer');
  });

  it('draws the steps, and what goes wrong folded except the first', async () => {
    const paragraph: GuideBlock = { kind: 'paragraph', content: [text('Uno')] };
    const root = await draw(
      { kind: 'list', ordered: true, items: [[paragraph, CAPTURE], [paragraph]] },
      {
        kind: 'trouble',
        items: [
          { seen: [text('«A»')], answer: [text('Haz A')] },
          { seen: [text('«B»')], answer: [text('Haz B')] },
        ],
      },
    );
    expect(root.querySelectorAll('ol > li')).toHaveLength(2);
    expect(root.querySelector('ol > li img')).not.toBeNull();
    expect([...root.querySelectorAll('details')].map(({ open }) => open)).toEqual([true, false]);
  });

  it('does not announce «Conviene saber» as if it had just happened', async () => {
    const root = await draw({
      kind: 'notice',
      blocks: [{ kind: 'paragraph', content: [text('Uno')] }],
    });
    expect(root.querySelector('.alert')?.textContent).toContain('Uno');
    // It informs. Orange is for what may cause a problem.
    expect(root.querySelector('.alert')?.classList).toContain('alert--info');
    expect(root.querySelector('[role=status], [role=alert]')).toBeNull();
  });

  describe('a capture', () => {
    it('keeps its place while it is downloaded, when it is about to be seen', async () => {
      const image = (await draw(CAPTURE)).querySelector('img');
      expect(image?.getAttribute('loading')).toBe('lazy');
      expect([image?.getAttribute('width'), image?.getAttribute('height')]).toEqual(['400', '120']);
      expect(image?.alt).toBe('El botón «Dar cita» marcado');
    });

    it('says in words what it shows if it is not downloaded, and comes back on trying again', async () => {
      const root = await draw(CAPTURE);
      root.querySelector('img')?.dispatchEvent(new Event('error'));
      await fixture.whenStable();

      expect(root.querySelector('img')).toBeNull();
      const notice = root.querySelector('[role=status]');
      expect(notice?.textContent).toContain(es.help.page.captureFailed);
      expect(notice?.textContent).toContain('El botón «Dar cita» marcado');

      again.mockRejectedValueOnce(new Error('offline'));
      root.querySelector<HTMLElement>('button')?.click();
      await fixture.whenStable();
      expect(root.querySelector('button')).not.toBeNull();

      again.mockResolvedValueOnce(undefined);
      root.querySelector<HTMLElement>('button')?.click();
      await fixture.whenStable();
      expect(root.querySelector('img')?.getAttribute('src')).toBe(
        'media/guia/dar-abc.png?intento=2',
      );
    });
  });
});
