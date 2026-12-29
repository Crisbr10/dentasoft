import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatIconTestingModule } from '@angular/material/icon/testing';
import { provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { PageExit } from '../leaving/page-exit';
import { LostSaves } from './lost-saves';

const texts = es.layout.lostSaves;

describe('LostSaves', () => {
  let fixture: ComponentFixture<LostSaves>;
  let exit: PageExit;
  let mayOpen: boolean;

  beforeEach(async () => {
    mayOpen = true;
    TestBed.configureTestingModule({
      imports: [LostSaves, translocoTesting(), MatIconTestingModule],
      providers: [provideRouter([{ path: '**', canActivate: [() => mayOpen], children: [] }])],
    });
    exit = TestBed.inject(PageExit);
    fixture = TestBed.createComponent(LostSaves);
    await fixture.whenStable();
  });

  const root = (): HTMLElement => fixture.nativeElement as HTMLElement;
  const region = (): HTMLElement => root().querySelector('[role="alert"]')!;

  it('has its live region on the page before there is anything to say', () => {
    expect(region().textContent.trim()).toBe('');
  });

  it('says that it was not saved, with the way back to that record, until it is dismissed', async () => {
    exit.lose({
      subject: 'record',
      outcome: 'refused',
      link: '/pacientes/p-1',
      otherClinic: false,
    });
    await fixture.whenStable();

    expect(region().textContent).toContain(texts.record.refused);
    expect(region().textContent).not.toContain(texts.otherClinic);
    expect(root().querySelector('a')?.getAttribute('href')).toBe('/pacientes/p-1');

    root().querySelector('button')!.click();
    await fixture.whenStable();
    expect(region().textContent.trim()).toBe('');
  });

  it('goes once that record is opened from it', async () => {
    exit.lose({ subject: 'record', outcome: 'unsure', link: '/pacientes/p-1', otherClinic: false });
    await fixture.whenStable();
    expect(region().textContent).toContain(texts.record.unsure);

    root().querySelector('a')!.click();
    await fixture.whenStable();

    expect(exit.lost()).toEqual([]);
  });

  it('stays if that record is not opened after all', async () => {
    mayOpen = false;
    exit.lose({ subject: 'record', outcome: 'unsure', link: '/pacientes/p-1', otherClinic: false });
    await fixture.whenStable();

    root().querySelector('a')!.click();
    await fixture.whenStable();
    expect(exit.lost()).toHaveLength(1);

    mayOpen = true;
    root().querySelector('a')!.click();
    await fixture.whenStable();
    expect(exit.lost()).toHaveLength(0);

    // Already on that record: opening it again is not a navigation, but it is the answer.
    exit.lose({ subject: 'record', outcome: 'unsure', link: '/pacientes/p-1', otherClinic: false });
    await fixture.whenStable();
    root().querySelector('a')!.click();
    await fixture.whenStable();
    expect(exit.lost()).toHaveLength(0);
  });

  it('gives no link to a record of the previous clinic', async () => {
    exit.lose({ subject: 'create', outcome: 'refused', link: null, otherClinic: true });
    await fixture.whenStable();

    expect(region().textContent).toContain(texts.create.refused);
    expect(region().textContent).toContain(texts.otherClinic);
    expect(root().querySelector('a')).toBeNull();
  });
});
