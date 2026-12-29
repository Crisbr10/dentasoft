import { TestBed } from '@angular/core/testing';

import { PageExit } from './page-exit';

const LOST = {
  subject: 'record',
  outcome: 'refused',
  link: '/pacientes/p-1',
  otherClinic: false,
} as const;

describe('PageExit', () => {
  let exit: PageExit;

  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    exit = TestBed.inject(PageExit);
  });

  it('lets the user leave only if every page does', async () => {
    expect(await exit.mayLeave()).toBe(true);
    exit.register({ mayLeave: () => true, abandon: vi.fn() });
    expect(await exit.mayLeave()).toBe(true);
    exit.register({ mayLeave: () => Promise.resolve(false), abandon: vi.fn() });
    expect(await exit.mayLeave()).toBe(false);
  });

  it('keeps each failed save once, until it is dismissed, and only in memory', () => {
    exit.lose(LOST);
    exit.lose(LOST);
    exit.lose({ ...LOST, link: '/pacientes/p-2' });
    expect(exit.lost().map((save) => save.link)).toEqual(['/pacientes/p-1', '/pacientes/p-2']);
    expect(localStorage.length + sessionStorage.length).toBe(0);

    exit.dismiss(exit.lost()[0].id);

    expect(exit.lost().map((save) => save.link)).toEqual(['/pacientes/p-2']);
  });

  it('another clinic clears the notices and leaves every page', () => {
    const page = { mayLeave: vi.fn(() => false), abandon: vi.fn() };
    exit.register(page);
    exit.lose(LOST);

    exit.clinicChanged();

    expect(exit.lost()).toEqual([]);
    expect(page.abandon).toHaveBeenCalledTimes(1);
    expect(page.mayLeave).not.toHaveBeenCalled();
  });

  it('the end of the session clears the notices and takes no more, without asking', () => {
    const page = { mayLeave: vi.fn(() => false), abandon: vi.fn() };
    exit.register(page);
    exit.lose(LOST);

    exit.end();
    exit.lose(LOST);

    expect(exit.lost()).toEqual([]);
    expect(exit.ended).toBe(true);
    expect(page.abandon).toHaveBeenCalledTimes(1);
    expect(page.mayLeave).not.toHaveBeenCalled();
  });
});
