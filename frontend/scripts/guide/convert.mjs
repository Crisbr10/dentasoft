// Turns the pages of the user guide (docs/guia/) into the data the Help of the application draws
// (src/app/features/help/guide-model.ts, ADR 0046). `marked` only reads the Markdown: no HTML is
// ever made. What a page may have is a closed list; anything else is an error with its file and
// line, never something left out in silence.
import { createHash } from 'node:crypto';
import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { lexer } from 'marked';

import { anchorOf, readIndex, readPage } from './pages.mjs';

export const TROUBLE = 'Si algo no sale';
const NOTICE = 'Conviene saber';
const WHO = 'Quién puede hacerlo';
/** The heading of the steps, which the panel beside the screen shows. */
const STEPS = 'pasos';
const KINDS = ['recorrido', 'guia', 'consulta'];
/** Where the captures are served. Everything under /media/ is cached for good: hence the hash. */
const MEDIA = 'media/guia';
/** A capture has twice the pixels it is shown with (ADR 0045). */
const CAPTURE_SCALE = 2;

/** What a page cannot have, as whoever writes it would call it. */
const REFUSED = {
  blockquote: 'una cita (>)',
  br: 'un salto de línea forzado',
  checkbox: 'una casilla',
  code: 'un bloque de código',
  def: 'un enlace por referencia',
  del: 'un texto tachado',
  hr: 'una línea horizontal',
  html: 'HTML',
};

/** Every problem of the guide that keeps it from being converted, one per line of the message. */
export class GuideError extends Error {
  constructor(problems) {
    super(problems.join('\n'));
    this.name = 'GuideError';
    this.problems = problems;
  }
}

/**
 * The whole guide: its sections with the written pages in the order of the index, the pages, the
 * search index, the main guide of each screen and the captures to copy. A pending page is nowhere
 * in it.
 */
export function convertGuide(guide) {
  const written = readIndex(readFileSync(join(guide, 'README.md'), 'utf8')).filter(
    ({ file }) => file !== null,
  );
  const problems = [];
  const sources = new Map();
  for (const { file } of written) {
    try {
      sources.set(file, readPage(guide, file));
    } catch (error) {
      problems.push(`${file}:1: ${error.message}`);
    }
  }

  const captures = new Map();
  const pages = [];
  for (const row of written) {
    const source = sources.get(row.file);
    if (!source) continue;
    const page = new PageConverter(source, row, { guide, sources, captures, problems });
    pages.push(page.convert());
  }
  const main = mainGuides(written, sources, pages, problems);
  if (problems.length > 0) throw new GuideError(problems);

  const sections = [];
  for (const { slug, title, section, kind, screens } of pages) {
    let last = sections.find((candidate) => candidate.title === section);
    if (!last) sections.push((last = { title: section, id: sectionId(section), pages: [] }));
    last.pages.push({ slug, title, section, kind, screens });
  }
  const search = pages.map((page) => searchEntry(page, sources.get(`${page.slug}.md`).header));
  return { sections, pages, search, main, captures: [...captures.values()] };
}

/** The guide the «Ayuda» button opens on each screen: the one whose header says so (`principal`). */
function mainGuides(written, sources, pages, problems) {
  const main = {};
  for (const { file, screens } of written) {
    const source = sources.get(file);
    const listed = source?.header.principal;
    if (listed === undefined) continue;
    const say = (what) => problems.push(`${file}:1: ${what}`);
    if (!Array.isArray(listed)) {
      say('«principal» no es una lista de pantallas: [/una, /otra]');
      continue;
    }
    for (const screen of listed) {
      if (!screens.includes(screen)) {
        say(`es la guía principal de ${screen}, que no está en sus pantallas del índice`);
      } else if (main[screen]) {
        say(`es la guía principal de ${screen}, y ya lo es ${main[screen]}.md`);
      } else {
        main[screen] = source.slug;
      }
    }
    if (!hasSteps(pages.find(({ slug }) => slug === source.slug).blocks)) {
      say('es la guía principal de una pantalla y no tiene una lista numerada en «Pasos»');
    }
  }
  return main;
}

function hasSteps(blocks) {
  const isTitle = ({ kind, level }) => kind === 'heading' && level === 2;
  const start = blocks.findIndex((block) => isTitle(block) && block.id === STEPS);
  if (start === -1) return false;
  const rest = blocks.slice(start + 1);
  const end = rest.findIndex(isTitle);
  return rest
    .slice(0, end === -1 ? undefined : end)
    .some(({ kind, ordered }) => kind === 'list' && ordered);
}

/** «Configuración» is `configuracion`: its place in the home, and its key in es.json. */
export function sectionId(section) {
  return anchorOf(section.normalize('NFD').replace(/\p{M}/gu, ''));
}

class PageConverter {
  constructor(source, row, context) {
    this.source = source;
    this.row = row;
    this.context = context;
    this.anchors = new Set();
  }

  fail(line, what) {
    this.context.problems.push(`${this.source.file}:${line}: ${what}`);
  }

  convert() {
    const { header, slug, body } = this.source;
    if (!/^[a-z0-9]+(?:-[a-z0-9]+)*$/.test(slug)) {
      this.fail(1, 'el nombre del fichero no está en minúsculas, sin tildes y con guiones');
    }
    if (!KINDS.includes(header.tipo)) this.fail(1, `el tipo no es ${KINDS.join(', ')}`);
    if (!isDay(header.actualizada)) {
      this.fail(1, 'la cabecera no tiene «actualizada: aaaa-mm-dd», con un día que exista');
    }

    const tokens = withLines(lexer(body), 1).filter(({ token }) => token.type !== 'space');
    const [title, intro, who, ...rest] = tokens;
    if (title?.token.type !== 'heading' || title.token.depth !== 1) {
      this.fail(title?.line ?? 1, 'no empieza con su título (#)');
    } else if (title.token.text !== this.row.title) {
      this.fail(title.line, `el título no es el del índice, «${this.row.title}»`);
    }
    if (intro?.token.type !== 'paragraph') {
      this.fail(intro?.line ?? 1, 'no dice para qué sirve en un párrafo debajo del título');
    }
    const first = who?.token.type === 'paragraph' ? who.token.tokens[0] : undefined;
    if (first?.type !== 'strong' || first.text !== WHO) {
      this.fail(who?.line ?? 1, `el segundo párrafo no empieza por «**${WHO}**: »`);
    }
    const whoContent =
      who?.token.type === 'paragraph' ? this.inline(who.token.tokens.slice(1), who.line) : [];
    if (whoContent[0]?.kind === 'text') {
      whoContent[0] = { ...whoContent[0], text: whoContent[0].text.replace(/^:\s*/, '') };
    }
    return {
      slug,
      title: this.row.title,
      section: this.row.section,
      kind: header.tipo,
      screens: this.row.screens,
      updated: header.actualizada,
      intro: intro?.token.type === 'paragraph' ? this.inline(intro.token.tokens, intro.line) : [],
      who: whoContent,
      blocks: this.sections(rest),
    };
  }

  /** The body, with the two headings that are drawn in their own way. */
  sections(entries) {
    const blocks = [];
    let notice = null;
    let section = '';
    for (const entry of entries) {
      const { token, line } = entry;
      if (token.type === 'heading') {
        // What comes after a heading, also a level 3 one, never goes in the notice before it.
        notice = null;
        if (token.depth === 2) section = token.text;
      }
      const converted = this.block(entry);
      if (!converted) continue;
      if (section === TROUBLE && converted.kind === 'table') {
        if (converted.head.length !== 2) {
          this.fail(line, `la tabla de «${TROUBLE}» no tiene dos columnas`);
        }
        const items = converted.rows.map(([seen, answer]) => ({ seen, answer: answer ?? [] }));
        blocks.push({ kind: 'trouble', items });
      } else if (section === NOTICE && converted.kind !== 'heading') {
        if (!notice) blocks.push((notice = { kind: 'notice', blocks: [] }));
        notice.blocks.push(converted);
      } else {
        blocks.push(converted);
      }
    }
    return blocks;
  }

  blocks(tokens, line) {
    return withLines(tokens, line)
      .filter(({ token }) => token.type !== 'space')
      .map((entry) => this.block(entry))
      .filter((block) => block !== null);
  }

  block({ token, line }) {
    switch (token.type) {
      case 'heading':
        return this.heading(token, line);
      case 'paragraph':
      // The content of an item without a blank line around it.
      case 'text':
        return this.paragraph(token, line);
      case 'list':
        return this.list(token, line);
      case 'table':
        return {
          kind: 'table',
          head: token.header.map((cell) => this.inline(cell.tokens, line)),
          // The second line of a table is its rule.
          rows: token.rows.map((row, index) =>
            row.map((cell) => this.inline(cell.tokens, line + 2 + index)),
          ),
        };
      default:
        return this.refuse(token, line);
    }
  }

  refuse(token, line) {
    const what = REFUSED[token.type] ?? `algo que no se conoce (${token.type})`;
    this.fail(line, `tiene ${what}, y la Ayuda no sabe mostrarlo`);
    return null;
  }

  heading(token, line) {
    if (token.depth !== 2 && token.depth !== 3) {
      this.fail(line, 'un título de dentro de la página es de nivel 2 (##) o 3 (###)');
    }
    const id = anchorOf(token.text);
    if (this.anchors.has(id)) this.fail(line, `el título «${token.text}» está dos veces`);
    this.anchors.add(id);
    return { kind: 'heading', level: token.depth, id, content: this.inline(token.tokens, line) };
  }

  paragraph(token, line) {
    const inside = token.tokens ?? [];
    if (inside.some(({ type }) => type === 'image')) {
      if (inside.length === 1) return this.image(inside[0], line);
      this.fail(line, 'una captura va sola, con una línea en blanco antes y otra después');
      return null;
    }
    return { kind: 'paragraph', content: this.inline(inside, line) };
  }

  list(token, line) {
    if (token.ordered && token.start !== 1) this.fail(line, 'una lista numerada empieza en 1');
    const items = withLines(token.items, line).map(({ token: item, line: start }) => {
      if (item.task) {
        this.refuse({ type: 'checkbox' }, start);
        return [];
      }
      return this.blocks(item.tokens, start);
    });
    return { kind: 'list', ordered: token.ordered, items };
  }

  image(token, line) {
    const { guide, captures } = this.context;
    if (!isPlain(token)) this.fail(line, 'una captura se escribe ![texto](captura), sin nada más');
    const match = /^capturas\/([a-z0-9-]+)\/([a-z0-9-]+)\.png$/.exec(token.href);
    if (!match || !existsSync(join(guide, token.href))) {
      this.fail(line, `la captura ${token.href} no existe en capturas/`);
      return null;
    }
    const content = readFileSync(join(guide, token.href));
    const size = pngSize(content);
    if (!size) {
      this.fail(line, `la captura ${token.href} no es una imagen PNG`);
      return null;
    }
    const hash = createHash('sha256').update(content).digest('hex').slice(0, 12);
    const file = `${match[1]}-${match[2]}-${hash}.png`;
    captures.set(token.href, { from: token.href, file });
    return {
      kind: 'image',
      src: `${MEDIA}/${file}`,
      alt: token.text,
      width: Math.round(size.width / CAPTURE_SCALE),
      height: Math.round(size.height / CAPTURE_SCALE),
    };
  }

  inline(tokens, line) {
    return withLines(tokens, line).flatMap(({ token, line: at }) => {
      switch (token.type) {
        case 'text':
        case 'escape':
          if (/&(?:#\w+|[a-z]\w*);/i.test(token.text)) {
            this.fail(at, `tiene ${REFUSED.html} (${token.text.trim()}): escribe el carácter`);
          }
          return [{ kind: 'text', text: token.text.replace(/\s*\n\s*/g, ' ') }];
        case 'codespan':
          return [{ kind: 'code', text: token.text }];
        case 'strong':
        case 'em':
          return [{ kind: token.type, content: this.inline(token.tokens, at) }];
        case 'link':
          return this.link(token, at);
        case 'image':
          this.fail(at, 'una captura va sola en su párrafo');
          return [];
        default:
          this.refuse(token, at);
          return [];
      }
    });
  }

  link(token, line) {
    if (!isPlain(token)) {
      this.fail(line, 'un enlace se escribe [texto](destino), sin nada más');
      return [];
    }
    const content = this.inline(token.tokens, line);
    const { href } = token;
    if (/^https:\/\//.test(href) && URL.canParse(href))
      return [{ kind: 'site', url: href, content }];

    const { sources } = this.context;
    const [path, anchor, ...more] = href.split('#');
    const target = sources.get(path === '' ? this.source.file : path);
    if (!target || more.length > 0) {
      this.fail(
        line,
        `enlaza a ${href}, que no es una página escrita de la guía, uno de sus apartados ni una dirección https://`,
      );
      return [];
    }
    if (anchor === undefined) return [{ kind: 'page', page: target.slug, content }];
    if (!target.headings.some(({ text, level }) => level > 1 && anchorOf(text) === anchor)) {
      this.fail(line, `enlaza a ${href}, y esa página no tiene ese apartado`);
    }
    return [{ kind: 'page', page: target.slug, anchor, content }];
  }
}

/** Each token with the line it starts at: `marked` gives their text, never their place. */
function withLines(tokens, first) {
  let line = first;
  return tokens.map((token) => {
    // A token may begin with the blank lines before it.
    const blank = /^\s*\n(?=[\s\S]*\S)/.exec(token.raw)?.[0].split('\n').length ?? 1;
    const entry = { token, line: line + blank - 1 };
    line += token.raw.split('\n').length - 1;
    return entry;
  });
}

/** Written as `[text](target)`: not a bare address, a reference nor a link with a title. */
function isPlain(token) {
  return /^!?\[[\s\S]*\]\([^\s()]+\)$/.test(token.raw);
}

function isDay(value) {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const day = new Date(`${value}T00:00:00Z`);
  return !Number.isNaN(day.getTime()) && day.toISOString().startsWith(value);
}

/** The size a PNG says it has in its first block, or null if it is not one. */
function pngSize(content) {
  const isPng = content.length >= 24 && content.toString('latin1', 1, 4) === 'PNG';
  return isPng ? { width: content.readUInt32BE(16), height: content.readUInt32BE(20) } : null;
}

/** The text of an inline content, without its marks. */
export function plainText(content) {
  return content.map((node) => node.text ?? plainText(node.content)).join('');
}

function searchEntry(page, header) {
  const headings = [];
  const text = [plainText(page.intro), plainText(page.who)];
  const visit = (blocks) => {
    for (const block of blocks) {
      switch (block.kind) {
        case 'heading':
          headings.push(plainText(block.content));
          break;
        case 'paragraph':
          text.push(plainText(block.content));
          break;
        case 'list':
          block.items.forEach(visit);
          break;
        case 'table':
          text.push(...[block.head, ...block.rows].map((row) => row.map(plainText).join(' · ')));
          break;
        case 'trouble':
          text.push(...block.items.flatMap(({ seen, answer }) => [seen, answer].map(plainText)));
          break;
        case 'notice':
          visit(block.blocks);
          break;
      }
    }
  };
  visit(page.blocks);
  return { slug: page.slug, words: header.buscar ?? [], headings, text };
}
