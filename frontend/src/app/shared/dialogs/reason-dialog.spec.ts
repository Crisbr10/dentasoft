import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';

import { es, translocoTesting } from '../../../testing/i18n';
import { askReason } from './reason-dialog';

const REQUEST = {
  titleKey: 'patients.deactivation.title',
  messageKey: 'patients.deactivation.message',
  reasons: ['DUPLICATE', 'DECEASED'] as const,
  reasonKeyPrefix: 'patients.deactivation.reasons.',
  confirmKey: 'patients.deactivation.confirm',
};

describe('askReason', () => {
  let dialog: MatDialog;

  beforeEach(() => {
    TestBed.configureTestingModule({ imports: [translocoTesting()] });
    dialog = TestBed.inject(MatDialog);
  });

  afterEach(() => dialog.closeAll());

  function button(selector: string): HTMLButtonElement {
    const found = document.querySelector<HTMLButtonElement>(selector);
    if (!found) {
      throw new Error(`No ${selector}`);
    }
    return found;
  }

  async function opened(): Promise<void> {
    await vi.waitFor(() =>
      expect(button('.reason-dialog__confirm').textContent?.trim()).toBe(
        es.patients.deactivation.confirm,
      ),
    );
  }

  it('offers the reasons, labelled, with the focus on cancelling', async () => {
    void askReason(dialog, REQUEST);
    await opened();

    const group = document.querySelector('mat-radio-group') as HTMLElement;
    expect(group.getAttribute('aria-labelledby')).toBe('reason-dialog-label');
    expect(group.textContent).toContain(es.patients.deactivation.reasons.DUPLICATE);
    expect(group.textContent).toContain(es.patients.deactivation.reasons.DECEASED);
    await vi.waitFor(() => expect(document.activeElement).toBe(button('.reason-dialog__cancel')));
  });

  it('asks for a reason instead of confirming without one', async () => {
    void askReason(dialog, REQUEST);
    await opened();

    button('.reason-dialog__confirm').click();
    await vi.waitFor(() =>
      expect(document.querySelector('#reason-dialog-error')?.textContent).toContain(
        es.dialogs.reasonRequired,
      ),
    );
    const group = document.querySelector('mat-radio-group') as HTMLElement;
    expect(group.getAttribute('aria-describedby')).toBe('reason-dialog-error');
    expect(group.getAttribute('aria-invalid')).toBe('true');
    expect(document.querySelector('.reason-dialog__confirm')).not.toBeNull();
  });

  it('resolves to the reason chosen', async () => {
    const answer = askReason(dialog, REQUEST);
    await opened();

    const deceased = [...document.querySelectorAll<HTMLInputElement>('input[type="radio"]')].find(
      (radio) => radio.value === 'DECEASED',
    )!;
    deceased.click();
    button('.reason-dialog__confirm').click();
    await expect(answer).resolves.toBe('DECEASED');
  });

  it('resolves to null when the user cancels', async () => {
    const answer = askReason(dialog, REQUEST);
    await opened();

    button('.reason-dialog__cancel').click();
    await expect(answer).resolves.toBeNull();
  });
});
