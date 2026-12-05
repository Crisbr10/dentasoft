import { expect, test } from '@playwright/test';

import { environment } from '../support/env.ts';

// The unit tests of the frontend start the application in jsdom (#171, #176). This one loads the
// optimised bundle of the image in a real browser, through the proxy and under its
// Content-Security-Policy, which is where a broken production build shows.
test('the production bundle starts and shows the sign-in page without console errors', async ({
  page,
}) => {
  const problems: string[] = [];
  // Chromium reports a Content-Security-Policy violation as a console error too.
  page.on('console', (message) => {
    if (message.type() === 'error') {
      problems.push(`console: ${message.text()}`);
    }
  });
  page.on('pageerror', (error) => problems.push(`uncaught: ${error.message}`));
  page.on('response', (response) => {
    if (response.status() >= 400) {
      problems.push(`${response.status()} ${new URL(response.url()).pathname}`);
    }
  });

  await page.goto('/');

  // Nobody is signed in, so the application itself (core/auth) sends the browser to Keycloak. The
  // request carries what only its code can produce: the client and a PKCE challenge.
  await page.waitForURL((url) => url.href.startsWith(`${environment.authUrl}/realms/dentasoft/`));
  const authorization = new URL(page.url());
  expect(authorization.searchParams.get('client_id')).toBe('dentasoft-web');
  expect(authorization.searchParams.get('redirect_uri')).toBe(`${environment.appUrl}/`);
  expect(authorization.searchParams.get('code_challenge_method')).toBe('S256');
  await expect(page.locator('#username')).toBeVisible();
  await expect(page.locator('#password')).toBeVisible();
  expect(problems).toEqual([]);
});
