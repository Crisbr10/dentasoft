import { TestBed } from '@angular/core/testing';
import { FormControl } from '@angular/forms';
import { MatDialog, MatDialogState } from '@angular/material/dialog';
import {
  ActivatedRouteSnapshot,
  Event as RouterEvent,
  NavigationError,
  Router,
  RouterStateSnapshot,
} from '@angular/router';
import { Subject, of } from 'rxjs';

import { PageExit } from '../../core/leaving/page-exit';
import { UnsavedChanges, unsavedChangesGuard } from './unsaved-changes';

describe('UnsavedChanges', () => {
  let open: ReturnType<typeof vi.fn>;
  let answer: boolean | undefined;

  beforeEach(() => {
    answer = undefined;
    open = vi.fn(() => ({ afterClosed: () => of(answer), close: vi.fn(), getState: () => 0 }));
    TestBed.configureTestingModule({
      providers: [UnsavedChanges, { provide: MatDialog, useValue: { open } }],
    });
  });

  function track(form: FormControl): () => void {
    return TestBed.inject(UnsavedChanges).track(form);
  }

  async function leave(): Promise<boolean> {
    const result = TestBed.runInInjectionContext(() =>
      unsavedChangesGuard(
        null,
        {} as ActivatedRouteSnapshot,
        {} as RouterStateSnapshot,
        {} as RouterStateSnapshot,
      ),
    );
    return (await result) as boolean;
  }

  it('lets the user leave without asking while no block has changes', async () => {
    track(new FormControl('Clínica Norte'));

    expect(await leave()).toBe(true);
    expect(open).not.toHaveBeenCalled();
  });

  it('asks before leaving when any block has unsaved changes, and stays unless confirmed', async () => {
    const clean = new FormControl('Clínica Norte');
    const changed = new FormControl('Clínica Norte');
    track(clean);
    track(changed);
    changed.markAsDirty();

    expect(await leave()).toBe(false);
    expect(open).toHaveBeenCalledTimes(1);
    expect(open.mock.calls[0][1]).toMatchObject({
      role: 'alertdialog',
      data: { titleKey: 'forms.unsaved.title', confirmKey: 'forms.unsaved.leave' },
    });

    answer = true;
    expect(await leave()).toBe(true);
  });

  it('forgets a block once it stops tracking it', async () => {
    const changed = new FormControl('Clínica Norte');
    const stop = track(changed);
    changed.markAsDirty();

    stop();

    expect(TestBed.inject(UnsavedChanges).pending()).toBe(false);
    expect(await leave()).toBe(true);
  });

  it('notes a save that fails between the yes and the next page, which may take long to load', async () => {
    const changes = TestBed.inject(UnsavedChanges);
    changes.page = { subject: 'record', link: '/pacientes/p-1' };
    let fail!: (reason: Error) => void;
    const save = changes.save(new Promise<void>((_, reject) => (fail = reject)));

    answer = true;
    expect(await leave()).toBe(true);
    fail(new Error('no answer'));
    await expect(save).rejects.toThrow();

    expect(TestBed.inject(PageExit).lost()).toMatchObject([{ outcome: 'unsure' }]);
  });

  describe('when a save fails with a question still open', () => {
    let dialogs: Subject<boolean>[];
    let state: MatDialogState;
    const tick = () => new Promise((resolve) => setTimeout(resolve));

    beforeEach(() => {
      dialogs = [];
      state = MatDialogState.OPEN;
      open.mockImplementation(() => {
        const closed = new Subject<boolean>();
        dialogs.push(closed);
        return { afterClosed: () => closed, close: vi.fn(), getState: () => state };
      });
      TestBed.inject(UnsavedChanges).page = { subject: 'record', link: '/pacientes/p-1' };
    });

    function save(form: FormControl): (reason: Error) => void {
      let fail!: (reason: Error) => void;
      form.markAsDirty();
      track(form);
      const write = new Promise<void>((_, reject) => (fail = reject));
      TestBed.inject(UnsavedChanges)
        .save(write, form)
        .catch(() => undefined);
      return fail;
    }

    async function reply(dialog: number, leaves: boolean): Promise<void> {
      dialogs[dialog].next(leaves);
      dialogs[dialog].complete();
      await tick();
    }

    it.each([
      { leaves: true, notices: 1 },
      { leaves: false, notices: 0 },
    ])('notes it only if the user then leaves: $leaves', async ({ leaves, notices }) => {
      const fail = save(new FormControl('being saved'));
      const other = new FormControl('half written');
      other.markAsDirty();
      track(other);

      const left = leave();
      await reply(0, true);
      expect(dialogs).toHaveLength(2);
      fail(new Error('no answer'));
      await tick();
      await reply(1, leaves);

      expect(await left).toBe(leaves);
      expect(TestBed.inject(PageExit).lost()).toHaveLength(notices);
    });

    it('notes the one that failed while the dialog waited for another', async () => {
      const fail = save(new FormControl('first'));
      save(new FormControl('second'));

      const left = leave();
      fail(new Error('no answer'));
      await tick();
      await reply(0, true);

      expect(await left).toBe(true);
      expect(TestBed.inject(PageExit).lost()).toHaveLength(1);
    });
  });

  it('keeps whoever chose to stay, though the save ends while the dialog closes', async () => {
    const closed = new Subject<boolean>();
    const close = vi.fn();
    let state = MatDialogState.OPEN;
    open.mockReturnValue({ afterClosed: () => closed, close, getState: () => state });
    let end!: () => void;
    void TestBed.inject(UnsavedChanges).save(new Promise<void>((resolve) => (end = resolve)));

    const left = leave();
    state = MatDialogState.CLOSING;
    end();
    await new Promise((resolve) => setTimeout(resolve, 20));
    closed.next(false);
    closed.complete();

    expect(await left).toBe(false);
  });

  it('knows the user is still here when the page they were going to did not load', async () => {
    const changes = TestBed.inject(UnsavedChanges);
    const changed = new FormControl('Lucía');
    track(changed);
    changed.markAsDirty();
    answer = true;
    expect(await leave()).toBe(true);
    expect(await changes.stays()).toBe(false);
    expect(await changes.stays()).toBe(false);

    const events = TestBed.inject(Router).events as Subject<RouterEvent>;
    events.next(new NavigationError(1, '/agenda', new Error('not loaded')));

    expect(await changes.stays()).toBe(true);
  });

  it('promises no later notice to whoever is logging out', async () => {
    void TestBed.inject(UnsavedChanges).save(new Promise<void>(() => undefined));

    await TestBed.inject(PageExit).mayLeave({ loggingOut: true });

    expect(open.mock.calls[0][1]).toMatchObject({
      data: { messageKey: 'forms.unsaved.saving.messageLogout' },
    });
  });

  it('keeps the browser from closing the page while there are changes', () => {
    const changes = TestBed.inject(UnsavedChanges);
    const changed = new FormControl('Clínica Norte');
    track(changed);
    const event = () => new Event('beforeunload', { cancelable: true });

    const clean = event();
    changes.warnBeforeUnload(clean);
    expect(clean.defaultPrevented).toBe(false);

    changed.markAsDirty();
    const dirty = event();
    changes.warnBeforeUnload(dirty);
    expect(dirty.defaultPrevented).toBe(true);
  });

  it('is not needed outside a settings page: the guard lets the user leave', async () => {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({ providers: [{ provide: MatDialog, useValue: { open } }] });

    expect(await leave()).toBe(true);
    expect(open).not.toHaveBeenCalled();
  });
});
