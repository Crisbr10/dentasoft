import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';

import { expect, test } from '@playwright/test';

import { BEFORE, IMAGES, NOTICES, SUMMARY, writeReport } from './guide-report.ts';

let folder: string;
test.beforeEach(() => {
  folder = mkdtempSync(join(tmpdir(), 'guide-report-'));
});
test.afterEach(() => rmSync(folder, { recursive: true, force: true }));

function outdated(page: string, step: string): void {
  for (const [path, content] of [
    [join(folder, page, `${step}.png`), 'new'],
    [join(folder, BEFORE, page, `${step}.png`), 'old'],
  ] as const) {
    mkdirSync(dirname(path), { recursive: true });
    writeFileSync(path, `${content} ${step}`);
  }
}
const read = (file: string) => readFileSync(join(folder, file), 'utf8');

test('names the page and the step of every outdated capture, and shows both images', () => {
  outdated('dar-una-cita', 'elegir');
  outdated('dar-una-cita', 'buscar');
  outdated('buscar-un-paciente', 'lista');
  writeReport(folder);

  expect(read(SUMMARY)).toContain(
    '| `buscar-un-paciente` | `lista` |\n| `dar-una-cita` | `buscar` |\n| `dar-una-cita` | `elegir` |\n',
  );
  expect(read(NOTICES)).toBe('buscar-un-paciente: lista\ndar-una-cita: buscar, elegir\n');
  for (const image of ['new elegir', 'old elegir']) {
    expect(read(IMAGES)).toContain(Buffer.from(image).toString('base64'));
  }
});

test('says nothing when every capture is as it was, also after a retry', () => {
  outdated('dar-una-cita', 'buscar');
  writeReport(folder);
  rmSync(join(folder, 'dar-una-cita', 'buscar.png'));
  writeReport(folder);
  for (const file of [SUMMARY, NOTICES, IMAGES]) {
    expect(existsSync(join(folder, file))).toBe(false);
  }
});
