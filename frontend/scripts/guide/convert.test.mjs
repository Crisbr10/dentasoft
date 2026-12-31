// The conversion of the user guide into what the Help draws (convert.mjs, ADR 0046): what a page
// may have, and that anything else fails with its file and line instead of being left out.
import assert from 'node:assert/strict';
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  readdirSync,
  rmSync,
  writeFileSync,
} from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { afterEach, describe, it } from 'node:test';
import { fileURLToPath } from 'node:url';

import { GUIDE, buildGuide } from './build.mjs';
import { GuideError, convertGuide, sectionId } from './convert.mjs';
import { readIndex } from './pages.mjs';

const ES = resolve(dirname(fileURLToPath(import.meta.url)), '../../src/assets/i18n/es.json');

const HEADER = `---
apartado: Agenda
tipo: guia
pantallas: [/agenda]
buscar: [turno, reservar]
actualizada: 2026-12-31
---
`;
/** The header has 7 lines: the title is in line 9 and the body starts in line 15. */
const START = `
# Dar una cita

Para reservar una **hora**.

**Quién puede hacerlo**: Recepción. Los demás no la ven.

`;
const page = (body, header = HEADER) => header + START + body;
const INDEX = `| Apartado | Página | Pantallas | Tarea |
| --- | --- | --- | --- |
| Primeros pasos | Entrar | \`/clinica\` | M00-T02 |
| Agenda | [Dar una cita](dar-una-cita.md) | \`/agenda\` | M00-T01 |
| Pacientes | [Buscar](buscar.md) | \`/pacientes\` | M00-T01 |
`;

/** The start of a PNG of 400 × 200 pixels: its signature and the block with its size. */
function png(extra = '') {
  const start = Buffer.from('89504e470d0a1a0a0000000d49484452', 'hex');
  const size = Buffer.alloc(8);
  size.writeUInt32BE(400, 0);
  size.writeUInt32BE(200, 4);
  return Buffer.concat([start, size, Buffer.from(extra)]);
}

let root;
afterEach(() => {
  if (root) rmSync(root, { recursive: true, force: true });
  root = undefined;
});

function write(body, { header, files = {} } = {}) {
  root = mkdtempSync(join(tmpdir(), 'convert-'));
  const all = {
    'README.md': INDEX,
    'dar-una-cita.md': page(body, header),
    'buscar.md': page('## Por su nombre\n\nEscríbelo.\n').replace('# Dar una cita', '# Buscar'),
    'capturas/dar-una-cita/dar.png': png(),
    ...files,
  };
  for (const [path, content] of Object.entries(all)) {
    mkdirSync(dirname(join(root, path)), { recursive: true });
    writeFileSync(join(root, path), content);
  }
  return root;
}

const convert = (body, options) => convertGuide(write(body, options)).pages[0];
const blocks = (body) => convert(body).blocks;
const text = (value) => ({ kind: 'text', text: value });

/** The problems of a page, without the name of its file. */
function problems(body, options) {
  try {
    convertGuide(write(body, options));
  } catch (error) {
    assert.ok(error instanceof GuideError, error.stack);
    return error.problems.map((problem) => problem.replace('dar-una-cita.md:', ''));
  }
  return [];
}

/** Two pages of the same screen: the first one says what it is the main guide of. */
const MAIN = HEADER.replace('buscar:', 'principal: [/agenda]\nbuscar:');
const STEPS = '## Pasos\n\n1. Pulsa.\n';

describe('the main guide of a screen', () => {
  const main = (body, header, files) => convertGuide(write(body, { header, files })).main;

  it('is the page that says so, and a screen without one is left out', () => {
    assert.deepEqual(main(STEPS, MAIN), { '/agenda': 'dar-una-cita' });
    assert.deepEqual(main(STEPS), {});
  });

  it('is only one', () => {
    const files = {
      'README.md': INDEX.replace('`/pacientes`', '`/pacientes`, `/agenda`'),
      'buscar.md': page(STEPS, MAIN).replace('# Dar una cita', '# Buscar'),
    };
    assert.deepEqual(problems(STEPS, { header: MAIN, files }), [
      'buscar.md:1: es la guía principal de /agenda, y ya lo es dar-una-cita.md',
    ]);
  });

  it('is of a screen of its page', () => {
    assert.deepEqual(problems(STEPS, { header: MAIN.replace('[/agenda]\nb', '[/otra]\nb') }), [
      '1: es la guía principal de /otra, que no está en sus pantallas del índice',
    ]);
  });

  it('is written as a list', () => {
    assert.deepEqual(problems(STEPS, { header: MAIN.replace('[/agenda]\nb', '/agenda\nb') }), [
      '1: «principal» no es una lista de pantallas: [/una, /otra]',
    ]);
  });

  it('has the steps the panel shows', () => {
    for (const body of ['## Otro\n\n1. Pulsa.\n', '## Pasos\n\nPulsa.\n\n## Otro\n\n1. Pulsa.\n']) {
      assert.deepEqual(problems(body, { header: MAIN }), [
        '1: es la guía principal de una pantalla y no tiene una lista numerada en «Pasos»',
      ]);
    }
  });

  it('has its steps under a title of its own, as the panel looks for them', () => {
    assert.throws(
      () => main('## Otro\n\nTexto.\n\n### Pasos\n\n1. Pulsa.\n', MAIN),
      /no tiene una lista numerada/,
    );
  });
});

describe('the conversion of a page', () => {
  it('reads its start: what it is for, who can do it and when it was checked', () => {
    const { blocks: none, ...start } = convert('');
    assert.deepEqual(none, []);
    assert.deepEqual(start, {
      slug: 'dar-una-cita',
      title: 'Dar una cita',
      section: 'Agenda',
      kind: 'guia',
      screens: ['/agenda'],
      updated: '2026-12-31',
      intro: [text('Para reservar una '), { kind: 'strong', content: [text('hora')] }, text('.')],
      who: [text('Recepción. Los demás no la ven.')],
    });
  });

  it('keeps a step with its capture, and a list inside a step', () => {
    const [list] = blocks(
      '1. Pulsa «Dar\n   cita».\n\n   ![El botón marcado](capturas/dar-una-cita/dar.png)\n\n2. Elige:\n   - una\n   - otra\n',
    );
    const [[first, image], [second, inner]] = list.items;
    assert.equal(list.ordered, true);
    assert.deepEqual(first, { kind: 'paragraph', content: [text('Pulsa «Dar cita».')] });
    assert.match(image.src, /^media\/guia\/dar-una-cita-dar-[0-9a-f]{12}\.png$/);
    // The captures have twice the pixels.
    assert.deepEqual([image.alt, image.width, image.height], ['El botón marcado', 200, 100]);
    assert.deepEqual(second.content, [text('Elige:')]);
    assert.deepEqual([inner.ordered, inner.items.length], [false, 2]);
  });

  it('reads the marks of a text', () => {
    assert.deepEqual(blocks('Un *día*, `código` y \\*nada\\* de <3.\n')[0].content, [
      text('Un '),
      { kind: 'em', content: [text('día')] },
      text(', '),
      { kind: 'code', text: 'código' },
      text(' y '),
      text('*'),
      text('nada'),
      text('*'),
      text(' de <3.'),
    ]);
  });

  it('reads the links to a page, to a heading and to another site', () => {
    const [, paragraph] = blocks(
      '## Los pasos\n\n[a](buscar.md) [b](buscar.md#por-su-nombre) [c](#los-pasos) [d](https://aepd.test/x)\n',
    );
    assert.deepEqual(
      paragraph.content.filter(({ kind }) => kind !== 'text').map(({ content, ...link }) => link),
      [
        { kind: 'page', page: 'buscar' },
        { kind: 'page', page: 'buscar', anchor: 'por-su-nombre' },
        { kind: 'page', page: 'dar-una-cita', anchor: 'los-pasos' },
        { kind: 'site', url: 'https://aepd.test/x' },
      ],
    );
  });

  it('draws «Si algo no sale» and «Conviene saber» in their own way, and other tables as such', () => {
    const converted = blocks(
      '## Conviene saber\n\n- Una\n\nDos.\n\n## Estados\n\n| A | B |\n| --- | --- |\n| c | d |\n\n## Si algo no sale\n\n| Se ve | Qué hacer |\n| --- | --- |\n| «No» | Repite. |\n',
    );
    assert.deepEqual(
      converted.map(({ kind }) => kind),
      ['heading', 'notice', 'heading', 'table', 'heading', 'trouble'],
    );
    assert.deepEqual(
      converted[1].blocks.map(({ kind }) => kind),
      ['list', 'paragraph'],
    );
    assert.deepEqual(converted[3].rows, [[[text('c')], [text('d')]]]);
    assert.deepEqual(converted[5].items, [{ seen: [text('«No»')], answer: [text('Repite.')] }]);
  });

  it('keeps the order of a notice with a heading inside', () => {
    const converted = blocks('## Conviene saber\n\nUno.\n\n### Más\n\nDos.\n');
    assert.deepEqual(
      converted.map(({ kind }) => kind),
      ['heading', 'notice', 'heading', 'notice'],
    );
    assert.equal(converted[3].blocks[0].content[0].text, 'Dos.');
  });

  it('refuses a title that is not the one of the index', () => {
    const buscar = page('## Pasos\n\nUno.\n');
    assert.throws(() => convertGuide(write('Uno.\n', { files: { 'buscar.md': buscar } })), {
      problems: ['buscar.md:9: el título no es el del índice, «Buscar»'],
    });
  });

  it('has the written pages only, in the order of the index, and what the search looks at', () => {
    const { sections, search } = convertGuide(write('## Pasos\n\n- Pulsa *aquí*.\n'));
    assert.deepEqual(
      sections.map(({ title, id, pages }) => [title, id, pages.map(({ slug }) => slug)]),
      [
        ['Agenda', 'agenda', ['dar-una-cita']],
        ['Pacientes', 'pacientes', ['buscar']],
      ],
    );
    assert.deepEqual(search[0], {
      slug: 'dar-una-cita',
      words: ['turno', 'reservar'],
      headings: ['Pasos'],
      text: ['Para reservar una hora.', 'Recepción. Los demás no la ven.', 'Pulsa aquí.'],
    });
  });

  it('names a capture by its content, so a new one is never the old one of the cache', () => {
    const body = '![x](capturas/dar-una-cita/dar.png)\n';
    const [before] = blocks(body);
    rmSync(root, { recursive: true });
    const files = { 'capturas/dar-una-cita/dar.png': png('otra') };
    assert.notEqual(convert(body, { files }).blocks[0].src, before.src);
  });
});

describe('what a page cannot have', () => {
  const LINE = 15;
  const refused = {
    'HTML in a block': ['<div onclick="x()">a</div>\n', 'tiene HTML'],
    'HTML in a text': ['Un <b>texto</b>.\n', 'tiene HTML'],
    'an HTML comment': ['<!-- nota -->\n', 'tiene HTML'],
    'an HTML entity': ['Uno &amp; otro.\n', 'tiene HTML'],
    'a quote': ['> Una cita\n', 'tiene una cita'],
    'a block of code': ['```\nx\n```\n', 'tiene un bloque de código'],
    'a rule': ['---\n', 'tiene una línea horizontal'],
    'a forced line break': ['Uno  \ndos\n', 'tiene un salto de línea forzado'],
    'a crossed out text': ['Un ~~texto~~.\n', 'tiene un texto tachado'],
    'a box to tick': ['- [ ] Una\n', 'tiene una casilla'],
    'a second title': ['# Otro\n', 'es de nivel 2'],
    'a title too deep': ['#### Otro\n', 'es de nivel 2'],
    'a list that starts in another number': ['3. Uno\n', 'empieza en 1'],
    'a capture with text around': [
      'Mira ![x](capturas/dar-una-cita/dar.png) esto.\n',
      'una captura va sola',
    ],
    'a capture that does not exist': ['![x](capturas/dar-una-cita/no.png)\n', 'no existe'],
    'an image of another site': ['![x](https://otra.test/a.png)\n', 'no existe'],
    'a capture outside its folder': ['![x](capturas/../README.md)\n', 'no existe'],
    'a bare address': ['Ve a https://aepd.test ya.\n', 'un enlace se escribe [texto](destino)'],
    'a link with a title': ['[a](buscar.md "b")\n', 'un enlace se escribe [texto](destino)'],
    'a link without https': ['[a](http://aepd.test)\n', 'enlaza a http://aepd.test'],
    'a link that runs code': ['[a](javascript:alert)\n', 'enlaza a javascript:alert'],
    'a link to an email': ['[a](mailto:a@b.test)\n', 'enlaza a mailto:a@b.test'],
    'a link to a screen': ['[a](/agenda)\n', 'enlaza a /agenda'],
    'a link to another server': ['[a](//otra.test)\n', 'enlaza a //otra.test'],
    'a link outside the guide': ['[a](../adr/README.md)\n', 'enlaza a ../adr/README.md'],
    'a link to a heading that does not exist': ['[a](buscar.md#nada)\n', 'no tiene ese apartado'],
  };
  for (const [what, [body, message]] of Object.entries(refused)) {
    it(what, () => {
      const found = problems(body);
      assert.ok(found.length > 0, 'it was accepted');
      assert.ok(found[0].startsWith(`${LINE}: `), found[0]);
      assert.ok(found[0].includes(message), found[0]);
    });
  }

  it('a link by reference, with the line of both ends', () => {
    assert.deepEqual(
      problems('[a][b]\n\n[b]: https://aepd.test\n').map((problem) => problem.split(':')[0]),
      ['15', '17'],
    );
  });

  it('says the line inside a step and inside a table', () => {
    assert.match(problems('1. Uno\n\n2. Dos\n   - a\n   - <b>c</b>\n')[0], /^19: tiene HTML/);
    const table = '| A | B |\n| --- | --- |\n| c | d |\n| e | [f](nada.md) |\n';
    assert.match(problems(table)[0], /^18: enlaza a nada\.md/);
  });

  it('the same heading twice, or a table of «Si algo no sale» without its two columns', () => {
    assert.match(problems('## Uno\n\n## Uno\n')[0], /^17: el título «Uno» está dos veces/);
    const trouble = '## Si algo no sale\n\n| A |\n| --- |\n| b |\n';
    assert.match(problems(trouble)[0], /no tiene dos columnas/);
  });

  it('a file that says it is a PNG and is not', () => {
    const files = { 'capturas/dar-una-cita/dar.png': '<svg onload="x()"></svg>' };
    assert.match(
      problems('![x](capturas/dar-una-cita/dar.png)\n', { files })[0],
      /no es una imagen PNG/,
    );
  });

  it('a header without its type or its day', () => {
    const broken = (change) => problems('', { header: HEADER.replace(...change) });
    assert.match(broken(['guia', 'otra'])[0], /^1: el tipo no es/);
    for (const day of ['', 'actualizada: ayer\n', 'actualizada: 2026-02-30\n']) {
      assert.match(broken(['actualizada: 2026-12-31\n', day])[0], /^1: la cabecera no tiene/);
    }
  });

  it('a start in another order', () => {
    const files = { 'buscar.md': `${HEADER}\n# Buscar\n\n## Pasos\n\nNada.\n` };
    assert.deepEqual(problems('', { files }), [
      'buscar.md:11: no dice para qué sirve en un párrafo debajo del título',
      'buscar.md:13: el segundo párrafo no empieza por «**Quién puede hacerlo**: »',
    ]);
  });
});

describe('the generated guide', () => {
  it('is written whole, and nothing changes if a page is wrong', () => {
    const output = join(write('![x](capturas/dar-una-cita/dar.png)\n'), 'salida');
    assert.equal(buildGuide(root, output), 2);
    assert.deepEqual(readdirSync(join(output, 'pages')).sort(), ['buscar.ts', 'dar-una-cita.ts']);
    assert.equal(readdirSync(join(output, 'media')).length, 1);
    const catalogue = readFileSync(join(output, 'catalogue.ts'), 'utf8');
    assert.match(catalogue, /"buscar": \(\) => import\('\.\/pages\/buscar'\)/);

    writeFileSync(join(root, 'buscar.md'), page('<b>x</b>\n'));
    assert.throws(() => buildGuide(root, output), GuideError);
    assert.ok(existsSync(join(output, 'pages', 'buscar.ts')));
  });

  it('the real guide is converted, and each of its sections says what it has', () => {
    const { pages } = convertGuide(GUIDE);
    assert.ok(pages.length > 0);
    // The pending ones too: the home shows a section as soon as it has a page.
    const sections = readIndex(readFileSync(join(GUIDE, 'README.md'), 'utf8'));
    const { help } = JSON.parse(readFileSync(ES, 'utf8'));
    for (const { section } of sections) {
      const id = sectionId(section);
      assert.ok(help.sections[id], `help.sections.${id} is not in es.json`);
    }
  });
});
