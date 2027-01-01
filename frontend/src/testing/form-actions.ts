import { es } from './i18n';

/**
 * What pressing the save button of an `app-form-actions` does when it sends nothing (M00-T28), for
 * the tests of each form. `scope` holds one of them, and `settle` waits for the screen. That no
 * request is sent is left to `http.verify()` of each test.
 */

type Settle = () => Promise<unknown>;

const notice = (scope: HTMLElement) => scope.querySelector('app-form-actions app-failure-message');

async function press(scope: HTMLElement, settle: Settle): Promise<void> {
  scope.querySelector<HTMLButtonElement>('.form-actions__save')!.click();
  await settle();
}

/** It has errors: says so, goes to the first one, and every field marked says what is wrong. */
export async function expectRefused(scope: HTMLElement, settle: Settle): Promise<void> {
  await press(scope, settle);
  expect(notice(scope)?.textContent).toContain(es.forms.invalid);
  const focused = document.activeElement as HTMLElement;
  const field = scope.querySelector('[formcontrolname].ng-invalid, [data-form-error]');
  expect(field, 'the first field with an error').not.toBeNull();
  expect(field!.contains(focused), `the focus is on ${focused.outerHTML}`).toBe(true);
  for (const marked of scope.querySelectorAll('[aria-invalid="true"]')) {
    const ids = (marked.getAttribute('aria-describedby') ?? '').split(' ').filter(Boolean);
    const texts = ids.map((id) => document.getElementById(id));
    expect(
      texts.some((text) => text?.matches('mat-error, [id*="error"]') && text.textContent?.trim()),
      `an error with no text: ${marked.outerHTML}`,
    ).toBe(true);
  }
}

/** Its errors are gone, and so is the notice, without pressing again. */
export function expectCorrected(scope: HTMLElement): void {
  expect(notice(scope)?.textContent).not.toContain(es.forms.invalid);
  expect(scope.querySelector('[formcontrolname].ng-invalid, [data-form-error]')).toBeNull();
}

/** Nothing changed: says so. */
export async function expectUnchanged(scope: HTMLElement, settle: Settle): Promise<void> {
  expect(scope.querySelector('.form-actions__discard')).toBeNull();
  await press(scope, settle);
  expect(scope.querySelector('.form-actions__unchanged')?.textContent?.trim()).toBe(
    es.forms.unchanged,
  );
}
