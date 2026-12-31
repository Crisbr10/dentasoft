import { ChangeDetectionStrategy, Component, Type, input, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { provideRouter } from '@angular/router';

import { stubDialog } from '../../../testing/dialog';
import { es, translocoTesting } from '../../../testing/i18n';
import { HELP_PANEL_CONTENT, HELP_PANEL_GUIDES, HelpPanel } from './help-panel';

@Component({
  selector: 'app-content',
  template: `<a href="#guide">{{ screen() }} {{ slug() }}</a>`,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Content {
  readonly slug = input.required<string | null>();
  readonly screen = input.required<string>();
}

@Component({
  imports: [HelpPanel],
  template: `
    <input />
    <app-help-panel
      [open]="open()"
      [modal]="modal()"
      [screen]="screen()"
      (closing)="open.set(false)"
      (closed)="closed = closed + 1"
    />
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {
  readonly open = signal(false);
  readonly modal = signal(false);
  readonly screen = signal('/agenda');
  closed = 0;
}

describe('HelpPanel', () => {
  let fixture: ComponentFixture<Host>;
  let root: HTMLElement;
  let download: ReturnType<typeof vi.fn<() => Promise<Type<unknown>>>>;

  beforeEach(async () => {
    stubDialog();
    download = vi.fn(() => Promise.resolve(Content));
    TestBed.configureTestingModule({
      imports: [Host, translocoTesting(), MatIconTestingModule],
      providers: [
        provideRouter([]),
        { provide: HELP_PANEL_GUIDES, useValue: { '/agenda': 'dar-una-cita' } },
        { provide: HELP_PANEL_CONTENT, useValue: () => download() },
      ],
    });
    fixture = TestBed.createComponent(Host);
    root = fixture.nativeElement as HTMLElement;
    document.body.append(root);
    await fixture.whenStable();
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    root.remove();
  });

  const host = () => fixture.componentInstance;
  const dialog = () => root.querySelector('dialog')!;
  const title = () => root.querySelector('h2');
  const field = () => root.querySelector('input')!;
  const retry = () => root.querySelector<HTMLButtonElement>('app-help-panel-notice button');

  async function show(modal = false): Promise<void> {
    host().modal.set(modal);
    host().open.set(true);
    await fixture.whenStable();
  }

  /** A failed download takes a few turns more than the fixture waits for. */
  async function appears(selector: string): Promise<void> {
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root.querySelector(selector)).not.toBeNull();
    });
  }

  it('downloads nothing until it is opened, and only once', async () => {
    expect(download).not.toHaveBeenCalled();
    await show();
    expect(dialog().textContent).toContain('/agenda dar-una-cita');
    host().open.set(false);
    await fixture.whenStable();
    await show();
    expect(download).toHaveBeenCalledTimes(1);
  });

  it('takes the focus, and follows the screen while it is open', async () => {
    await show();
    expect(document.activeElement).toBe(title());
    expect(title()?.textContent?.trim()).toBe(es.help.title);

    host().screen.set('/pacientes/:id');
    await fixture.whenStable();
    expect(root.querySelector('app-content')?.textContent?.trim()).toBe('/pacientes/:id');
  });

  it('is beside the screen with room, and over it without', async () => {
    await show();
    expect(dialog().dataset['way']).toBe('beside');

    host().modal.set(true);
    await fixture.whenStable();
    expect(dialog().dataset['way']).toBe('over');

    host().modal.set(false);
    await fixture.whenStable();
    expect(dialog().dataset['way']).toBe('beside');
    expect(host().closed).toBe(0);
  });

  it('gives the focus back to the field it came over', async () => {
    await show();
    field().focus();
    host().modal.set(true);
    await fixture.whenStable();
    expect(document.activeElement).toBe(title());

    host().modal.set(false);
    await fixture.whenStable();
    expect(document.activeElement).toBe(field());

    host().modal.set(true);
    await fixture.whenStable();
    host().open.set(false);
    await fixture.whenStable();
    expect(document.activeElement).toBe(field());
    expect(host().closed).toBe(0);
  });

  it('gives it back also after a tap on the text of the panel, and only once', async () => {
    await show();
    field().focus();
    host().modal.set(true);
    await fixture.whenStable();
    title()?.blur();
    expect(document.activeElement).toBe(document.body);

    host().modal.set(false);
    await fixture.whenStable();
    expect(document.activeElement).toBe(field());

    // Later it closes as usual, and does not go back to that field.
    title()?.focus();
    host().open.set(false);
    await fixture.whenStable();
    expect(host().closed).toBe(1);
  });

  it('keeps the focus where it is inside when it changes place', async () => {
    await show();
    const link = root.querySelector<HTMLElement>('app-content a')!;
    link.focus();
    for (const modal of [true, false]) {
      host().modal.set(modal);
      await fixture.whenStable();
      expect(document.activeElement).toBe(link);
    }
  });

  it('closes with its button and with Escape, and says so to give the focus back', async () => {
    await show();
    root.querySelector<HTMLElement>(`[aria-label="${es.help.panel.close}"]`)?.click();
    await fixture.whenStable();
    expect(dialog().open).toBe(false);
    expect(host().closed).toBe(1);

    await show();
    title()?.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await fixture.whenStable();
    expect(dialog().open).toBe(false);

    await show(true);
    dialog().dispatchEvent(new Event('cancel', { cancelable: true }));
    await fixture.whenStable();
    expect(dialog().open).toBe(false);
    expect(host().closed).toBe(3);
  });

  it('is not closed by an Escape of the screen beside it', async () => {
    await show();
    field().dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await fixture.whenStable();
    expect(dialog().open).toBe(true);
  });

  it('over the screen, closes with a click that starts and ends outside', async () => {
    await show(true);
    vi.spyOn(dialog(), 'getBoundingClientRect').mockReturnValue(new DOMRect(400, 0, 360, 800));
    const at = (type: string, clientX: number) =>
      dialog().dispatchEvent(new MouseEvent(type, { clientX, clientY: 10, bubbles: true }));

    at('pointerdown', 500);
    at('click', 100);
    await fixture.whenStable();
    expect(dialog().open).toBe(true);

    at('pointerdown', 100);
    at('click', 100);
    await fixture.whenStable();
    expect(dialog().open).toBe(false);
  });

  describe('when it cannot be downloaded', () => {
    beforeEach(() => {
      download.mockRejectedValue(new TypeError('gone'));
    });

    it('offers to try again, which is enough after a cut in the connection', async () => {
      await show();
      await appears('app-help-panel-notice button');
      expect(root.querySelector('[role=alert]')?.textContent).toContain(es.help.panel.failed);

      download.mockResolvedValue(Content);
      retry()?.click();
      expect(document.activeElement).toBe(title());
      await appears('app-content');
    });

    it('keeps offering it without a connection', async () => {
      vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')));
      await show();
      await appears('app-help-panel-notice button');
      retry()?.click();
      await vi.waitFor(() => expect(download).toHaveBeenCalledTimes(2));
      await appears('app-help-panel-notice button');
    });

    it('explains a new version instead of trying for ever, with the guide in another tab', async () => {
      vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: true }));
      await show();
      await appears('app-help-panel-notice button');
      retry()?.click();
      await vi.waitFor(async () => {
        await fixture.whenStable();
        expect(root.querySelector('[role=alert]')?.textContent).toContain(es.help.panel.outdated);
      });

      expect(retry()).toBeNull();
      const link = root.querySelector<HTMLAnchorElement>('[role=alert] a')!;
      expect(link.textContent).toContain(es.help.panel.full);
      expect(link.getAttribute('href')).toBe('/ayuda/dar-una-cita');
      expect(link.target).toBe('_blank');
    });
  });
});
