// Reads the user guide (docs/guia/): its index and its pages. Only reads: check.mjs says what is
// wrong with them. The Help of the application (M00-T25) can use it to know the pages, the screens
// each one explains and the words it is found by.
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { basename, join } from 'node:path';

/** Files of docs/guia/ that are not pages: the rules, the template and the design. */
const NOT_PAGES = new Set(['README.md', '_plantilla.md', 'diseno.md']);

/** The cells of a row of a Markdown table. */
export function cells(line) {
  return line
    .trim()
    .replace(/^\||\|$/g, '')
    .split('|')
    .map((cell) => cell.trim());
}

/**
 * The header of a page: `key: value` or `key: [one, two]`, one per line, with an optional comment
 * after ` #`. Anything else is an error, so a header is never half read.
 */
export function readHeader(source) {
  const match = /^---\r?\n([\s\S]*?)\r?\n---(?:\r?\n|$)/.exec(source);
  if (!match) {
    throw new Error('no tiene cabecera entre dos líneas «---»');
  }
  const header = {};
  for (const line of match[1].split(/\r?\n/)) {
    const text = line.replace(/\s+#.*$/, '').trim();
    if (text === '') continue;
    const entry = /^([a-z]+):\s*(.*)$/.exec(text);
    if (!entry || entry[1] in header) {
      throw new Error(`no se entiende la línea «${line}» de la cabecera`);
    }
    const [, key, value] = entry;
    const list = /^\[(.*)\]$/.exec(value);
    header[key] = list
      ? list[1]
          .split(',')
          .map((item) => item.trim())
          .filter((item) => item !== '')
      : value;
  }
  // The header keeps its lines, empty, so that every line number is the one of the file.
  const lines = source.slice(0, match[0].length).split('\n').length - 1;
  return { header, body: '\n'.repeat(lines) + source.slice(match[0].length) };
}

/** The rows of the index of docs/guia/README.md. A page without a link is pending. */
export function readIndex(readme) {
  const lines = readme.split(/\r?\n/);
  const start = lines.findIndex(
    (line) => cells(line).join('|') === 'Apartado|Página|Pantallas|Tarea',
  );
  if (start === -1) {
    throw new Error('README.md no tiene la tabla «Apartado | Página | Pantallas | Tarea»');
  }
  const rows = [];
  for (let index = start + 2; lines[index]?.trim().startsWith('|'); index++) {
    const [section, page, screens, task, ...rest] = cells(lines[index]);
    if (task === undefined || rest.length > 0) {
      throw new Error(`README.md:${index + 1}: la fila no tiene cuatro columnas`);
    }
    const link = /^\[(.+)\]\((.+)\)$/.exec(page);
    rows.push({
      line: index + 1,
      section,
      title: link ? link[1] : page,
      file: link ? link[2] : null,
      screens: [...screens.matchAll(/`([^`]+)`/g)].map(([, screen]) => screen),
      task,
    });
  }
  return rows;
}

/** The names of the files of the pages. */
export function pageFiles(guide) {
  return readdirSync(guide)
    .filter((name) => name.endsWith('.md') && !NOT_PAGES.has(name))
    .sort();
}

/** A page: its header, its body and what the checks look at. */
export function readPage(guide, file) {
  const { header, body } = readHeader(readFileSync(join(guide, file), 'utf8'));
  // Code is never a text of the screen, nor a link. Its place is kept, for the line numbers.
  const text = body.replace(/```[\s\S]*?```|`[^`\n]*`/g, (code) => code.replace(/[^\n]/g, ' '));
  const lineOf = (offset) => text.slice(0, offset).split('\n').length;
  const images = [];
  const links = [];
  const LINK = /(!?)\[([^\]]*)\]\(([^)\s]*)\)/g;
  for (const match of text.matchAll(LINK)) {
    const found = { line: lineOf(match.index), text: match[2].trim(), target: match[3] };
    (match[1] ? images : links).push(found);
  }
  // A link or an image written in any other way would go unchecked.
  const rest = text.replace(LINK, (link) => ' '.repeat(link.length));
  const unread = [...rest.matchAll(/\]\(|\]\[|^\s*\[[^\]]+\]:|<(?:img|a|https?:)\b/gim)].map(
    (match) => lineOf(match.index + match[0].search(/\S/)),
  );
  const headings = [...text.matchAll(/^(#{1,6})\s+(.+?)\s*$/gm)].map((match) => ({
    line: lineOf(match.index),
    level: match[1].length,
    text: match[2],
  }));
  return { file, slug: basename(file, '.md'), header, body, text, images, links, unread, headings };
}

/** The anchor GitHub gives a heading, which is also the one the Help has to give it. */
export function anchorOf(heading) {
  return heading
    .toLowerCase()
    .replace(/[^\p{L}\p{N}\s_-]/gu, '')
    .replace(/\s/g, '-');
}

/** The captures there are, as `<page>/<file>`. */
export function captureFiles(guide) {
  const folder = join(guide, 'capturas');
  return existsSync(folder)
    ? readdirSync(folder, { recursive: true, withFileTypes: true })
        .filter((entry) => entry.isFile())
        .map((entry) =>
          join(entry.parentPath, entry.name)
            .slice(folder.length + 1)
            .replaceAll('\\', '/'),
        )
        .sort()
    : [];
}
