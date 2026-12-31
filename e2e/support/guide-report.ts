import { existsSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

// What the CI shows when a capture of the user guide no longer looks like the application (ADR
// 0045): a table for the summary of the run, one line per page for its annotations, and a page
// with both images, that opens in the browser. It only reads the folder captureStep leaves.

/** The captures in use, next to the new ones. */
export const BEFORE = 'antes';
export const SUMMARY = 'resumen.md';
export const NOTICES = 'avisos.txt';
export const IMAGES = 'capturas-desactualizadas.html';

interface Outdated {
  readonly page: string;
  readonly step: string;
}

function outdated(folder: string): Outdated[] {
  if (!existsSync(folder)) {
    return [];
  }
  return readdirSync(folder, { withFileTypes: true })
    .filter((entry) => entry.isDirectory() && entry.name !== BEFORE)
    .flatMap(({ name: page }) =>
      readdirSync(join(folder, page))
        .filter((file) => file.endsWith('.png'))
        .map((file) => ({ page, step: file.replace(/\.png$/, '') })),
    )
    .sort((a, b) => `${a.page}/${a.step}`.localeCompare(`${b.page}/${b.step}`));
}

/** Writes the three files again, or leaves none if every capture is as it was. */
export function writeReport(folder: string): void {
  const captures = outdated(folder);
  if (captures.length === 0) {
    for (const file of [SUMMARY, NOTICES, IMAGES]) {
      rmSync(join(folder, file), { force: true });
    }
    return;
  }
  const rows = captures.map(({ page, step }) => `| \`${page}\` | \`${step}\` |`);
  writeFileSync(
    join(folder, SUMMARY),
    [
      '### Capturas de la guía desactualizadas',
      '',
      'La pantalla ya no se ve como en su captura. Si este PR la ha cambiado, regenera las capturas aquí mismo con `bash infra/e2e/stack.sh guia`.',
      '',
      '| Página | Paso |',
      '| --- | --- |',
      ...rows,
      '',
    ].join('\n'),
  );

  const steps = new Map<string, string[]>();
  for (const { page, step } of captures) {
    steps.set(page, [...(steps.get(page) ?? []), step]);
  }
  writeFileSync(
    join(folder, NOTICES),
    [...steps].map(([page, names]) => `${page}: ${names.join(', ')}\n`).join(''),
  );

  const image = (path: string) =>
    `<img alt="" src="data:image/png;base64,${readFileSync(path).toString('base64')}">`;
  const sections = captures.map(
    ({ page, step }) =>
      `<h2>${page} · ${step}</h2><div><figure><figcaption>En la guía</figcaption>${image(
        join(folder, BEFORE, page, `${step}.png`),
      )}</figure><figure><figcaption>Ahora</figcaption>${image(
        join(folder, page, `${step}.png`),
      )}</figure></div>`,
  );
  writeFileSync(
    join(folder, IMAGES),
    `<!doctype html><html lang="es"><meta charset="utf-8"><title>Capturas desactualizadas</title><style>body{font:16px system-ui;margin:24px}div{display:grid;grid-template-columns:1fr 1fr;gap:16px}figure{margin:0}img{max-width:100%;border:1px solid #cbd5e1}</style><h1>Capturas de la guía desactualizadas</h1>${sections.join('')}</html>\n`,
  );
}
