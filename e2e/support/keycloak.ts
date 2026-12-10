import { expect, Page } from '@playwright/test';

import { environment } from './env.ts';
import { Authenticator } from './totp.ts';

/** One invented person and what they need to sign in. */
export interface Account {
  readonly email: string;
  readonly password: string;
  /** Set when the person configures the OTP, and from then on used for every code. */
  authenticator: Authenticator | null;
  /**
   * Called with every code, before it is sent. An account that outlives one attempt keeps its
   * secret and the period it used here: once Keycloak has the code, a failure must not lose them.
   */
  readonly onCode?: (authenticator: Authenticator) => void;
}

/** A page of Keycloak that asked the person for something. */
export type KeycloakStep =
  | 'notice' // an information page with a link to go on
  | 'password' // the sign-in form
  | 'otp' // the code of an OTP that is already configured
  | 'otp-setup' // the first configuration of the OTP
  | 'new-password'; // the choice of a new password

type Screen = KeycloakStep | 'application';

// Keycloak's own pages (theme keycloak.v2 of the version pinned in infra/staging/imagenes.env),
// found by the ids of its templates, which do not change with the language of the page.
const SCREENS: readonly (readonly [KeycloakStep, string])[] = [
  ['otp-setup', '#kc-totp-settings-form, #kc-totp-secret-qr-code'],
  ['new-password', '#password-new'],
  ['otp', '#otp'],
  ['password', '#username'],
  ['notice', '#kc-info-message a'],
];
// Set on a page once it has been answered, so the same page is never answered twice while the
// browser is still loading the next one.
const ANSWERED = 'data-e2e-answered';

async function currentScreen(page: Page): Promise<Screen | null> {
  if (page.url().startsWith(`${environment.appUrl}/`)) {
    // The application only shows its frame, with the user menu in the top bar, to a person who is
    // signed in: before that it is on its way to Keycloak, or coming back from it.
    const signedIn = await page
      .getByRole('banner')
      .getByRole('button', { name: /^Menú de usuario/ })
      .isVisible();
    return signedIn ? 'application' : null;
  }
  if (!page.url().startsWith(`${environment.authUrl}/`)) {
    return null;
  }
  for (const [step, selector] of SCREENS) {
    const fresh = page.locator(`html:not([${ANSWERED}])`).locator(selector);
    if (await fresh.first().isVisible()) {
      return step;
    }
  }
  return null;
}

async function submit(page: Page, selector: string): Promise<void> {
  await page.locator('html').evaluate((html, name) => html.setAttribute(name, ''), ANSWERED);
  await page.locator(selector).click();
}

async function answer(page: Page, step: KeycloakStep, account: Account): Promise<void> {
  switch (step) {
    case 'notice':
      await submit(page, '#kc-info-message a');
      break;
    case 'password':
      await page.locator('#username').fill(account.email);
      await page.locator('#password').fill(account.password);
      await submit(page, '#kc-login');
      break;
    case 'otp':
      if (!account.authenticator) {
        throw new Error(
          'Keycloak asks for an OTP this run did not configure: start a new stack (stack.sh down, then up).',
        );
      }
      await page.locator('#otp').fill(await nextCode(account, account.authenticator));
      await submit(page, '#kc-login');
      break;
    case 'otp-setup': {
      // The secret as text, for the people who cannot scan the QR code.
      await page.locator('#mode-manual').click();
      const secret = (await page.locator('#kc-totp-secret-key').innerText()).replace(/\s/g, '');
      account.authenticator = new Authenticator(secret);
      await page.locator('#totp').fill(await nextCode(account, account.authenticator));
      await submit(page, '#saveTOTPBtn');
      break;
    }
    case 'new-password':
      await page.locator('#password-new').fill(account.password);
      await page.locator('#password-confirm').fill(account.password);
      await submit(page, 'form:has(#password-new) [type=submit]');
      break;
  }
}

/**
 * Answers the pages Keycloak shows, in whatever order it chooses, until the person is signed in to
 * the application, and returns which ones they were so that a test can require them.
 *
 * A page that comes back after being answered means Keycloak rejected the answer: it stops there.
 */
export async function passKeycloak(page: Page, account: Account): Promise<KeycloakStep[]> {
  const steps: KeycloakStep[] = [];
  for (;;) {
    let screen: Screen | null = null;
    await expect
      .poll(async () => (screen = await currentScreen(page)), {
        message: `a known page of Keycloak or the application, after ${steps.join(', ') || 'nothing'}`,
        timeout: 30_000,
      })
      .not.toBeNull();
    const step = screen as unknown as Screen;
    if (step === 'application') {
      return steps;
    }
    if (step !== 'notice' && steps.at(-1) === step) {
      const alert = page.locator('[id^=input-error], .pf-m-danger').first();
      const reason = (await alert.isVisible()) ? (await alert.innerText()).trim() : 'no reason shown';
      throw new Error(`Keycloak showed the "${step}" page again: ${reason}`);
    }
    steps.push(step);
    await answer(page, step, account);
  }
}

async function nextCode(account: Account, authenticator: Authenticator): Promise<string> {
  const code = await authenticator.code();
  account.onCode?.(authenticator);
  return code;
}
