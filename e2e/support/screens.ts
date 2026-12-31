import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

import { AxeBuilder } from '@axe-core/playwright';
import { expect, Locator, Page, TestInfo } from '@playwright/test';

// What the screen captures (tests/screens.spec.ts) need: the two resolutions, the wait for a
// screen to be ready, the screenshot and the accessibility check with axe. Only invented data goes
// through here: the stack holds nothing else.

export interface Viewport {
  readonly name: string;
  readonly width: number;
  readonly height: number;
}

/** The two resolutions of the captures (M00-T16, S8). */
export const VIEWPORTS: readonly Viewport[] = [
  { name: '1440x900', width: 1440, height: 900 },
  { name: '1366x768', width: 1366, height: 768 },
];

/** Inside `outputDir`, which stack.sh copies out of the tests container with the rest of it. */
const SCREENS_FOLDER = 'screens';

/** A screen of the application, and what shows it is ready. */
export interface Screen {
  /** The name of its files: `<name>.png` and `<name>.axe.json`. */
  readonly name: string;
  /** The address to open, or a function that opens it (a screen that needs a search first). */
  readonly open: string | ((page: Page) => Promise<void>);
  /** What must be visible when the screen is ready: its heading, and the data it loads. */
  readonly ready: (page: Page) => Locator[];
}

/**
 * Opens the screen and waits until it is ready: what it declares is visible, nothing is loading
 * and the fonts are in. Never a fixed wait: the screenshot is taken when the page says it is done.
 */
export async function openScreen(page: Page, screen: Screen): Promise<void> {
  if (typeof screen.open === 'string') {
    await page.goto(screen.open);
  } else {
    await screen.open(page);
  }
  for (const locator of screen.ready(page)) {
    await expect(locator).toBeVisible();
  }
  // Every spinner and progress bar of Angular Material has this role.
  await expect(page.locator('[role=progressbar]')).toHaveCount(0);
  await page.evaluate(() => document.fonts.ready);
}

/**
 * How many pixels of the screen lie below the viewport: in the page itself or in the container
 * that scrolls inside the frame (the content of the side menu's layout), which `fullPage` alone
 * does not reach because it only knows about the page's own scroll.
 */
function hiddenHeight(page: Page): Promise<number> {
  return page.evaluate(() => {
    let hidden = Math.max(0, document.documentElement.scrollHeight - window.innerHeight);
    for (const element of document.querySelectorAll('*')) {
      // The scroll areas of the layout, not a text area or a list box with a scroll of its own.
      if (
        element.clientHeight < window.innerHeight / 2 ||
        ['TEXTAREA', 'SELECT', 'INPUT'].includes(element.tagName) ||
        !['auto', 'scroll'].includes(getComputedStyle(element).overflowY)
      ) {
        continue;
      }
      hidden = Math.max(hidden, element.scrollHeight - element.clientHeight);
    }
    return hidden;
  });
}

/** Chromium cannot take a taller screenshot: a longer screen is cut at this height. */
const MAX_HEIGHT = 16384;

/**
 * Screenshot of the whole screen in `<outputDir>/screens/<viewport>/<screen>.png`. A screen that
 * scrolls inside the frame is shown whole: the viewport grows to its height for the shot, and
 * goes back to the resolution afterwards, so the width stays the one of the design.
 */
export async function captureScreen(
  page: Page,
  testInfo: TestInfo,
  viewport: Viewport,
  screen: Screen,
): Promise<void> {
  const hidden = await hiddenHeight(page);
  const height = Math.min(viewport.height + hidden, MAX_HEIGHT);
  const grown = height > viewport.height;
  if (grown) {
    await page.setViewportSize({ width: viewport.width, height });
    // The layout has settled once the browser has painted twice; there is no event for it.
    await page.evaluate(
      () =>
        new Promise<void>((resolve) =>
          requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
        ),
    );
  }
  try {
    await page.screenshot({
      path: join(screenFolder(testInfo, viewport), `${screen.name}.png`),
      fullPage: true,
      animations: 'disabled',
    });
  } finally {
    if (grown) {
      await page.setViewportSize(viewport);
    }
  }
}

function screenFolder(testInfo: TestInfo, viewport: Viewport): string {
  const folder = join(testInfo.project.outputDir, SCREENS_FOLDER, viewport.name);
  mkdirSync(folder, { recursive: true });
  return folder;
}

/** What a failed accessibility check shows: the rule and the first element that breaks it. */
export interface Violation {
  readonly id: string;
  readonly impact: string;
  readonly nodes: number;
  readonly example: string;
}

/**
 * The accessibility policy (see e2e/README.md): every finding is kept (attached to the test and
 * written next to the screenshot), and only a rule of `critical` or `serious` impact fails the run.
 * The rest (`moderate` and `minor`) are reported, because the screens were not written with axe in
 * mind and the layout system of M00-T16 and the screens of M00-T17..T20 are fixing them.
 */
const BLOCKING_IMPACTS: readonly string[] = ['critical', 'serious'];

export async function checkAccessibility(
  page: Page,
  testInfo: TestInfo,
  viewport: Viewport,
  screen: Screen,
): Promise<Violation[]> {
  const results = await new AxeBuilder({ page }).analyze();
  const json = JSON.stringify(
    { screen: screen.name, viewport: viewport.name, url: results.url, violations: results.violations },
    null,
    2,
  );
  writeFileSync(join(screenFolder(testInfo, viewport), `${screen.name}.axe.json`), json);
  await testInfo.attach(`axe ${viewport.name} ${screen.name}`, {
    body: json,
    contentType: 'application/json',
  });

  return results.violations.map((violation) => ({
    id: violation.id,
    impact: violation.impact ?? 'unknown',
    nodes: violation.nodes.length,
    example: violation.nodes[0]?.target.join(' ') ?? '',
  }));
}

/** The violations that fail the run. */
export function blocking(violations: readonly Violation[]): Violation[] {
  return violations.filter((violation) => BLOCKING_IMPACTS.includes(violation.impact));
}
