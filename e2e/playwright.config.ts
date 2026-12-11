import { defineConfig, devices } from '@playwright/test';

// Set by infra/compose.e2e.yml from the CI's own variable, and empty on a developer's computer.
const ci = Boolean(process.env['CI']);

export default defineConfig({
  testDir: '.',
  outputDir: 'test-results',
  forbidOnly: ci,
  // One stack and one platform administrator: the tests share them, so they run one at a time.
  fullyParallel: false,
  workers: 1,
  // One retry at most, and only in the CI. A test that needs it is reported as flaky: by the
  // `list` and `github` reporters in the job's log and annotations, and by the HTML report.
  retries: ci ? 1 : 0,
  timeout: 60_000,
  expect: { timeout: 15_000 },
  reporter: [['list'], ...(ci ? [['github'] as const] : []), ['html', { open: 'never' }]],
  use: {
    baseURL: process.env['E2E_URL_APP'],
    locale: 'es-ES',
    timezoneId: 'Europe/Madrid',
    // Kept only for the attempts that fail, the first attempt of a flaky test included.
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [
    // The helpers' own tests: no browser and no stack.
    { name: 'unit', testMatch: 'support/**/*.spec.ts' },
    // The context's locale sets navigator.language and Accept-Language; --lang sets Chromium's own
    // language, which native fields follow (#234).
    {
      name: 'chromium',
      testMatch: 'tests/**/*.spec.ts',
      use: { ...devices['Desktop Chrome'], launchOptions: { args: ['--lang=es-ES'] } },
    },
  ],
});
