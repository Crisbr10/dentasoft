import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { Router, provideRouter } from '@angular/router';

import { testGuide } from '../../../testing/guide';
import { es, translocoTesting } from '../../../testing/i18n';
import { GUIDE } from './guide';
import { HelpDownload } from './help-download';
import { HelpSearch } from './help-search';

describe('HelpSearch', () => {
  let fixture: ComponentFixture<HelpSearch>;
  let navigate: ReturnType<typeof vi.spyOn>;
  const guide = testGuide();
  const loadSearch = vi.fn();

  beforeEach(async () => {
    loadSearch.mockReset().mockImplementation(guide.loadSearch);
    TestBed.configureTestingModule({
      imports: [HelpSearch, MatIconTestingModule, translocoTesting()],
      providers: [
        provideRouter([]),
        { provide: GUIDE, useValue: { ...guide, loadSearch } },
        {
          provide: HelpDownload,
          useValue: { again: (download: () => Promise<unknown>) => download() },
        },
      ],
    });
    navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    fixture = TestBed.createComponent(HelpSearch);
    document.body.append(fixture.nativeElement as HTMLElement);
    await fixture.whenStable();
  });

  afterEach(() => (fixture.nativeElement as HTMLElement).remove());

  const input = () =>
    (fixture.nativeElement as HTMLElement).querySelector('input') as HTMLInputElement;
  const options = () => [...document.querySelectorAll<HTMLElement>('mat-option')];
  const texts = () => options().map((option) => option.textContent?.trim());

  async function type(value: string): Promise<void> {
    input().focus();
    input().value = value;
    input().dispatchEvent(new Event('input'));
    await fixture.whenStable();
    await fixture.whenStable();
  }

  it('downloads the index when it is used, and once', async () => {
    expect(loadSearch).not.toHaveBeenCalled();
    await type('cita');
    await type('alergias');
    input().blur();
    input().focus();

    expect(loadSearch).toHaveBeenCalledTimes(1);
  });

  it('answers while someone types, and opens the first guide with Enter', async () => {
    await type('vacaciones');
    expect(texts()).toHaveLength(1);
    expect(texts()[0]).toContain('Horarios, festivos y bloqueos');

    input().dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', keyCode: 13 }));
    await fixture.whenStable();

    expect(navigate).toHaveBeenCalledWith(['/ayuda', 'bloqueos']);
    expect(input().value).toBe('');
  });

  it('says that no guide has those words', async () => {
    await type('factura');
    expect(texts()).toEqual([es.help.search.empty]);
  });

  it('says when the index is not downloaded, and answers what was typed on trying again', async () => {
    loadSearch.mockRejectedValueOnce(new Error('offline'));
    await type('vacaciones');
    expect(texts()).toEqual([es.help.search.failed, es.states.retry]);

    // Going out and in again does not hide the notice.
    input().blur();
    input().focus();
    expect(loadSearch).toHaveBeenCalledTimes(1);

    options()[1].click();
    await fixture.whenStable();
    await fixture.whenStable();

    expect(input().value).toBe('vacaciones');
    expect(texts()[0]).toContain('Horarios, festivos y bloqueos');
    expect(navigate).not.toHaveBeenCalled();
  });

  it.each([{ ctrlKey: true }, { metaKey: true }])('takes the focus with %o + K', (keys) => {
    const event = new KeyboardEvent('keydown', { key: 'k', cancelable: true, ...keys });
    document.dispatchEvent(event);

    expect(document.activeElement).toBe(input());
    expect(event.defaultPrevented).toBe(true);
  });
});
