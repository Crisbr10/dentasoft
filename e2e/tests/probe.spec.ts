import { expect, test } from '@playwright/test';

// Temporary probe [M03-T07]: it fails on purpose, to prove on GitHub that a failed run leaves the
// report and the traces as an artifact. The next commit reverts it.
test('probe: a failing test leaves its trace as an artifact', async ({ page }) => {
  await page.goto('/');
  await expect(page.locator('#e2e-probe-missing')).toBeVisible({ timeout: 2000 });
});
