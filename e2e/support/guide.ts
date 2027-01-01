import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';

import { expect, Locator, Page, TestInfo } from '@playwright/test';

import { BEFORE, writeReport } from './guide-report.ts';

// The captures of the user guide (docs/guia/capturas/, ADR 0045). Each one shows part of a screen
// with what has to be pressed marked, and belongs to a step of a page.
//
// Only `stack.sh guia` writes them. In any other run a capture that is missing fails, and one that
// looks different is only reported: the new image is left in <outputDir>/guia, with the report the
// CI shows (guide-report.ts).

export interface Capture {
  /** The page of the guide, without `.md`, and the step: `capturas/<page>/<step>.png`. */
  readonly page: string;
  readonly step: string;
  /** What the step says to press. It is the locator the test presses, so it has to exist. */
  readonly mark: Locator;
  /** What else has to be in the capture, so that the screen is recognised. */
  readonly around: readonly Locator[];
  /** With the bar and the menu, for a clinic and a person whose names never change. */
  readonly wholeWindow?: boolean;
}

/** Space left around what the capture shows, and between the mark and what it marks. */
const MARGIN = 16;
const MARK_GAP = 5;

/**
 * How different a pixel may be without counting: smoothing. Not one more may change, because an
 * accent or a full stop is only a few of them.
 */
const TOLERANCE = { threshold: 0.2, maxDiffPixels: 0 };

/** Where the captures that look different are left, in the folder of results. */
export const CHANGED_FOLDER = 'guia';

interface Box {
  readonly x: number;
  readonly y: number;
  readonly width: number;
  readonly height: number;
}

/** Takes the capture of a step and compares it with the one of the guide. */
export async function captureStep(page: Page, testInfo: TestInfo, capture: Capture): Promise<void> {
  const image = await takeCapture(page, capture);
  const name = [capture.page, `${capture.step}.png`];
  const stored = testInfo.snapshotPath(...name);
  const updating = testInfo.config.updateSnapshots === 'changed';
  if (!updating && !existsSync(stored)) {
    throw new Error(
      `The guide has no capture ${name.join('/')}. Create it with: bash infra/e2e/stack.sh guia`,
    );
  }
  const changed = join(testInfo.project.outputDir, CHANGED_FOLDER);
  // A retry starts again: what the first attempt left no longer counts.
  if (existsSync(join(changed, ...name))) {
    rmSync(join(changed, ...name));
    writeReport(changed);
  }
  try {
    expect(image).toMatchSnapshot(name, TOLERANCE);
  } catch (error) {
    if (updating) {
      throw error;
    }
    // The capture was taken and there is one to compare with: all that is left is how it looks.
    save(join(changed, ...name), image);
    save(join(changed, BEFORE, ...name), readFileSync(stored));
    writeReport(changed);
  }
}

function save(path: string, content: Buffer): void {
  mkdirSync(dirname(path), { recursive: true });
  writeFileSync(path, content);
}

/** The image of a step, with its mark. */
export async function takeCapture(page: Page, { mark, around, wholeWindow }: Capture): Promise<Buffer> {
  for (const locator of [mark, ...around]) {
    await expect(locator).toBeVisible();
  }
  await expect(page.locator('[role=progressbar]')).toHaveCount(0);
  await page.evaluate(() => document.fonts.ready);
  // Nothing under the pointer looks different because of it.
  await page.mouse.move(0, 0);

  const marked = await boxOf(mark);
  const boxes = [marked, ...(await Promise.all(around.map(boxOf)))];
  // Unless asked for, the bar and the menu stay out: they have the name of the clinic, which is
  // another each time in most tests.
  // Not by its role: an open dialog hides it from assistive technology.
  const limits = wholeWindow
    ? windowOf(page)
    : await boxOf(page.locator('main'));
  const clip = surrounding(boxes, limits);
  const removeMark = await drawMark(page, marked);
  try {
    return await page.screenshot({ clip, animations: 'disabled', caret: 'hide', scale: 'device' });
  } finally {
    await removeMark();
  }
}

function windowOf(page: Page): Box {
  const size = page.viewportSize();
  if (!size) {
    throw new Error('The window has no fixed size');
  }
  return { x: 0, y: 0, ...size };
}

async function boxOf(locator: Locator): Promise<Box> {
  const box = await locator.boundingBox();
  if (!box) {
    throw new Error(`${locator.toString()} is not on screen`);
  }
  return box;
}

/** The smallest box with all of them and a margin, inside the limits. In whole pixels. */
export function surrounding(boxes: readonly Box[], limits: Box): Box {
  const left = Math.max(limits.x, Math.min(...boxes.map(({ x }) => x)) - MARGIN);
  const top = Math.max(limits.y, Math.min(...boxes.map(({ y }) => y)) - MARGIN);
  const right = Math.min(
    limits.x + limits.width,
    Math.max(...boxes.map(({ x, width }) => x + width)) + MARGIN,
  );
  const bottom = Math.min(
    limits.y + limits.height,
    Math.max(...boxes.map(({ y, height }) => y + height)) + MARGIN,
  );
  const x = Math.floor(left);
  const y = Math.floor(top);
  return { x, y, width: Math.ceil(right) - x, height: Math.ceil(bottom) - y };
}

/**
 * Draws the frame around what has to be pressed, in the page itself. It is a popover because the
 * dialogs and lists of the application are too: only another one is drawn on top of them.
 */
async function drawMark(page: Page, box: Box): Promise<() => Promise<void>> {
  const mark = await page.evaluateHandle(
    ({ box, gap }) => {
      const element = document.createElement('div');
      element.popover = 'manual';
      element.setAttribute('aria-hidden', 'true');
      // Property by property: the CSP of the application forbids a style attribute.
      Object.assign(element.style, {
        position: 'fixed',
        inset: 'auto',
        left: `${box.x - gap}px`,
        top: `${box.y - gap}px`,
        width: `${box.width + gap * 2}px`,
        height: `${box.height + gap * 2}px`,
        boxSizing: 'border-box',
        margin: '0',
        padding: '0',
        border: '3px solid var(--ds-color-warning)',
        borderRadius: '6px',
        background: 'transparent',
        pointerEvents: 'none',
      });
      document.body.append(element);
      element.showPopover();
      return element;
    },
    { box, gap: MARK_GAP },
  );
  return async () => {
    await mark.evaluate((element) => element.remove());
    await mark.dispose();
  };
}
