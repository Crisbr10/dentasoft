// What is wrong with the user guide (docs/guia/). See its README.md for the rules.
import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { anchorOf, captureFiles, cells, pageFiles, readIndex, readPage } from './pages.mjs';
import { readScreens } from './screens.mjs';
import { errorMessages, quotesOf, screenTexts } from './texts.mjs';

export const MAX_CAPTURE_KB = 100;

const MESSAGES = ['backend', 'src', 'main', 'resources', 'messages.properties'];
const TYPES = ['recorrido', 'guia', 'consulta'];
const WHO = /^\*\*Quién puede hacerlo\*\*: ([^.]+)\./m;
const EVERYONE = 'todos los roles';
const TROUBLE = 'Si algo no sale';

/** Every problem, as `<file>:<line>: <what>`; none if the guide is right. */
export function checkGuide(root) {
  const guide = join(root, 'docs', 'guia');
  const app = join(root, 'frontend', 'src', 'app');
  const translations = JSON.parse(
    readFileSync(join(root, 'frontend', 'src', 'assets', 'i18n', 'es.json'), 'utf8'),
  );
  const index = readIndex(readFileSync(join(guide, 'README.md'), 'utf8'));
  const files = pageFiles(guide);
  const problems = [];
  const pages = new Map();
  for (const file of files) {
    try {
      pages.set(file, readPage(guide, file));
    } catch (error) {
      problems.push(`${file}:1: ${error.message}`);
    }
  }

  problems.push(
    ...checkIndex(index, files, readScreens(app), readTasks(join(root, 'docs', 'plan'))),
  );
  const context = {
    guide,
    index,
    pages,
    texts: screenTexts(translations, errorMessages(readFileSync(join(root, ...MESSAGES), 'utf8'))),
    roles: Object.values(translations.roles),
  };
  for (const page of pages.values()) {
    problems.push(
      ...[
        ...checkHeader(page, context),
        ...checkWho(page, context),
        ...checkLinks(page, context),
        ...checkCaptures(page, context),
        ...checkTexts(page, context),
      ].map(({ line, what }) => `${page.file}:${line}: ${what}`),
    );
  }

  const used = new Set(
    [...pages.values()].flatMap(({ images }) => images.map(({ target }) => target)),
  );
  for (const capture of captureFiles(guide)) {
    if (!used.has(`capturas/${capture}`)) {
      problems.push(`capturas/${capture}: ninguna página usa esta captura`);
    }
  }
  return problems;
}

/** The state of every task of the plan, by its id. */
function readTasks(plan) {
  const tasks = new Map();
  for (const file of readdirSync(plan).filter((name) => /^M\d+.*\.md$/.test(name))) {
    const source = readFileSync(join(plan, file), 'utf8');
    for (const [, id, rest] of source.matchAll(
      /^### (M\d+-T\d+)\b([\s\S]*?)(?=^### |(?![\s\S]))/gm,
    )) {
      tasks.set(id, /^- \*\*Estado\*\*: (.+?)\s*$/m.exec(rest)?.[1] ?? '');
    }
  }
  return tasks;
}

function checkIndex(index, files, screens, tasks) {
  const problems = [];
  for (const { line, title, file, screens: listed, task } of index) {
    const say = (what) => problems.push(`README.md:${line}: «${title}» ${what}`);
    for (const screen of listed) {
      if (!screens.includes(screen)) say(`explica la pantalla ${screen}, que no existe`);
    }
    if (!tasks.has(task)) {
      say(`es de la tarea ${task}, que no está en docs/plan/`);
    } else if (file === null && tasks.get(task).startsWith('hecho')) {
      say(`sigue pendiente, pero su tarea ${task} está hecha`);
    }
    if (file !== null && !files.includes(file)) say(`enlaza a ${file}, que no existe`);
  }
  for (const screen of screens) {
    if (!index.some((row) => row.screens.includes(screen))) {
      problems.push(`README.md: la pantalla ${screen} no está en ninguna fila del índice`);
    }
  }
  for (const file of files) {
    const rows = index.filter((row) => row.file === file).length;
    if (rows !== 1) problems.push(`README.md: el índice enlaza a ${file} ${rows} veces, y no una`);
  }
  return problems;
}

function checkHeader({ file, header, headings }, { index }) {
  const problems = [];
  const say = (what) => problems.push({ line: 1, what });
  if (!TYPES.includes(header.tipo)) say(`el tipo no es ${TYPES.join(', ')}`);
  if (!Array.isArray(header.buscar) || header.buscar.length === 0) {
    say('la cabecera no tiene las palabras de «buscar»');
  }
  const row = index.find((candidate) => candidate.file === file);
  if (row) {
    if (header.apartado !== row.section) say(`el apartado no es «${row.section}», el del índice`);
    if (JSON.stringify(header.pantallas) !== JSON.stringify(row.screens)) {
      say(`las pantallas no son las del índice: [${row.screens.join(', ')}]`);
    }
    const titles = headings.filter(({ level }) => level === 1);
    if (titles.length !== 1 || titles[0].text !== row.title) {
      say(`el único título no es «${row.title}», el del índice`);
    }
  }
  return problems;
}

/** The first sentence is the list of roles and nothing else; what needs explaining goes after. */
function checkWho({ text }, { roles }) {
  const match = WHO.exec(text);
  if (!match)
    return [{ line: 1, what: 'no dice «**Quién puede hacerlo**: » con sus roles y un punto' }];
  const line = text.slice(0, match.index).split('\n').length;
  if (match[1].toLowerCase() === EVERYONE) return [];
  const unknown = match[1].split(/, | y | e /).filter((role) => !roles.includes(role.trim()));
  return unknown.map((role) => ({
    line,
    what: `«${role}» no es un rol. Son: ${roles.join(', ')} (o «${EVERYONE}»)`,
  }));
}

function checkLinks({ file, links, unread }, { pages }) {
  const problems = unread.map((line) => ({
    line,
    what: 'un enlace o una imagen no está escrito como [texto](destino) o ![texto](captura)',
  }));
  const broken = links.flatMap(({ line, target }) => {
    if (/^https:\/\//.test(target)) return [];
    const [path, anchor] = target.split('#');
    const page = pages.get(path === '' ? file : path);
    if (!page) return [{ line, what: `enlaza a ${target}, que no es una página de la guía` }];
    return anchor === undefined || page.headings.some(({ text }) => anchorOf(text) === anchor)
      ? []
      : [{ line, what: `enlaza a ${target}, y esa página no tiene ese apartado` }];
  });
  return [...problems, ...broken];
}

function checkCaptures({ slug, images }, { guide }) {
  return images.flatMap(({ line, text, target }) => {
    const problems = [];
    const say = (what) => problems.push({ line, what: `la captura ${target} ${what}` });
    if (text === '') {
      say('no tiene texto alternativo');
    } else if (!/\bmarcad[oa]s?\b/.test(text)) {
      say('no dice en su texto alternativo qué está marcado');
    }
    if (!new RegExp(`^capturas/${slug}/[a-z0-9-]+\\.png$`).test(target)) {
      say(`no está en capturas/${slug}/`);
    } else if (!existsSync(join(guide, target))) {
      say('no existe');
    } else {
      const kb = Math.ceil(statSync(join(guide, target)).size / 1000);
      if (kb > MAX_CAPTURE_KB) say(`pesa ${kb} kB, y el máximo es ${MAX_CAPTURE_KB}`);
    }
    return problems;
  });
}

function checkTexts({ text, headings }, { texts }) {
  const problems = [];
  const check = (line, quote) => {
    if (!texts.has(quote)) {
      problems.push({
        line,
        what: `«${quote}» no es un texto de la pantalla. El más parecido es «${texts.closest(quote)}». Si no es un texto de la pantalla, va en cursiva y no entre comillas`,
      });
    }
  };
  for (const { line, text: quote } of quotesOf(text)) {
    if (quote === null) {
      problems.push({ line, what: 'hay unas comillas « » sin pareja' });
    } else {
      check(line, quote);
    }
  }

  // The first column of the table of messages is one of them, also without quotes.
  const start = headings.find((heading) => heading.text === TROUBLE)?.line;
  if (start !== undefined) {
    const lines = text.split('\n');
    const end = headings.find((heading) => heading.line > start)?.line ?? lines.length + 1;
    const table = lines
      .map((content, position) => ({ content, line: position + 1 }))
      .slice(start, end - 1)
      .filter(({ content }) => content.trim().startsWith('|'));
    for (const { content, line } of table.slice(2)) {
      const [message] = cells(content);
      if (!message.includes('«')) {
        check(line, message);
        continue;
      }
      const rest = quotesOf(message).reduce(
        (left, quote) => left.replace(`«${quote.text}»`, ''),
        message,
      );
      if (/\p{L}{2,}/u.test(rest)) {
        problems.push({ line, what: `«${rest.trim()}» está fuera de las comillas del mensaje` });
      }
    }
  }
  return problems;
}
