// The user guide (docs/guia/) against the application: every screen has its page in the index, and
// the pages name roles, texts, links and captures that exist. The rules are in docs/guia/README.md
// and the decisions in the ADR 0045. `check.mjs` does the work; each rule is broken here on purpose
// in an invented guide, and then the real one has to be right.
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, resolve } from 'node:path';
import { afterEach, describe, it } from 'node:test';
import { fileURLToPath } from 'node:url';

import { MAX_CAPTURE_KB, checkGuide } from './check.mjs';
import { anchorOf, readHeader } from './pages.mjs';
import { readScreens } from './screens.mjs';
import { quotesOf, screenTexts } from './texts.mjs';

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..', '..');

const PAGE = `---
apartado: Agenda
tipo: guia # recorrido, guia o consulta
pantallas: [/agenda, /agenda/nueva]
buscar: [turno, reservar]
---

# Dar una cita

Para reservar una hora. Un ejemplo va en *cursiva*.

**Quién puede hacerlo**: Recepción y Odontología. Los demás no la ven.

## Pasos

1. Pulsa «Dar cita».

   ![La agenda, con el botón «Dar cita» marcado](capturas/dar-una-cita/dar-cita.png)

2. Mira «Mostrar canceladas (3)» y pasa a [los pasos](#pasos).

## Si algo no sale

| Lo que se ve | Qué significa y qué hacer |
| --- | --- |
| «Pasar a «En sala»» | Otra cosa. |
| La clínica está cerrada | Elige otra hora. |
`;

const FILES = {
  'docs/plan/M00-x.md':
    '### M00-T01 · Una\n\n- **Estado**: hecho\n\n### M00-T02 · Otra\n\n- **Estado**: pendiente\n',
  'docs/guia/README.md': `# Guía

| Apartado | Página | Pantallas | Tarea |
| --- | --- | --- | --- |
| Agenda | [Dar una cita](dar-una-cita.md) | \`/agenda\`, \`/agenda/nueva\` | M00-T01 |
| Configuración | Datos de la clínica | \`/\`, \`/configuracion/clinica\` | M00-T02 |
`,
  'docs/guia/_plantilla.md': 'La plantilla puede decir «cualquier cosa».',
  'docs/guia/dar-una-cita.md': PAGE,
  'docs/guia/capturas/dar-una-cita/dar-cita.png': 'x',
  'frontend/src/assets/i18n/es.json': JSON.stringify({
    roles: { RECEPCION: 'Recepción', ODONTOLOGO: 'Odontología' },
    agenda: {
      give: 'Dar cita',
      arrive: 'Pasar a «En sala»',
      closed: 'La clínica está cerrada.',
      cancelled: 'Mostrar canceladas ({{count}})',
      hours: '{{start}}–{{end}}',
    },
  }),
  'backend/src/main/resources/messages.properties':
    'mail.subject=Asunto\nproblemDetail.busy.title=Gabinete ocupado\nproblemDetail.max=Como mucho {0} años.\n',
  'frontend/src/app/app.routes.ts': `
    export const routes: Routes = [
      {
        path: '',
        component: Shell,
        children: [
          { path: '', pathMatch: 'full', loadComponent: () => import('./home').then((m) => m.Home) },
          {
            path: 'agenda',
            loadChildren: () => import('./agenda.routes').then((m) => m.AGENDA_ROUTES),
          },
          {
            path: 'configuracion',
            loadChildren: () =>
              import('./configuration.routes').then(
                (m) => m.CONFIGURATION_ROUTES,
              ),
          },
          { path: 'vieja', redirectTo: 'agenda' },
        ],
      },
      { path: '**', redirectTo: '' },
    ];`,
  'frontend/src/app/agenda.routes.ts': `
    export const AGENDA_ROUTES: Routes = [
      { path: '', component: Agenda },
      { path: 'nueva', canActivate: [roleGuard], data: { roles: [] }, component: Create },
    ];`,
  'frontend/src/app/configuration.routes.ts': `
    import { SECTIONS, SectionEntry } from './sections';
    function sectionRoute(section: SectionEntry): Route {
      return { path: section.path, data: {}, loadComponent: SCREENS[section.id] };
    }
    export const CONFIGURATION_ROUTES: Routes = [...SECTIONS.map(sectionRoute)];`,
  'frontend/src/app/sections.ts': `
    export const SECTIONS: readonly SectionEntry[] = [{ id: 'CLINIC', path: 'clinica' }];`,
};

let root;
afterEach(() => {
  if (root) rmSync(root, { recursive: true, force: true });
  root = undefined;
});

/** Writes the invented guide with some files changed; null leaves the file out. */
function write(changes = {}) {
  root = mkdtempSync(join(tmpdir(), 'guide-'));
  for (const [path, content] of Object.entries({ ...FILES, ...changes })) {
    if (content === null) continue;
    mkdirSync(dirname(join(root, path)), { recursive: true });
    writeFileSync(join(root, path), content);
  }
  return root;
}

const problems = (changes) => checkGuide(write(changes));

/** The page or the index with one text changed, which has to be there. */
function edited(path, from, to) {
  assert.ok(FILES[path].includes(from), `«${from}» is not in ${path}`);
  return { [path]: FILES[path].replace(from, () => to) };
}
const inPage = (from, to) => edited('docs/guia/dar-una-cita.md', from, to);
const inIndex = (from, to) => edited('docs/guia/README.md', from, to);

/** The only problem there is says all of it. */
function onlyProblem(found, ...expected) {
  assert.equal(found.length, 1, found.join('\n'));
  for (const text of expected) assert.ok(found[0].includes(text), found[0]);
}

describe('the user guide', () => {
  it('is right', () => {
    assert.deepEqual(checkGuide(ROOT), []);
  });
});

describe('the rules of the guide', () => {
  it('find nothing wrong in a right guide', () => {
    assert.deepEqual(problems(), []);
  });

  it('a new screen needs its row', () => {
    const routes = edited(
      'frontend/src/app/agenda.routes.ts',
      'component: Create },',
      "component: Create }, { path: 'espera', component: Waiting },",
    );
    onlyProblem(problems(routes), '/agenda/espera', 'ninguna fila');
  });

  it('a new section of the configuration needs its row', () => {
    const sections = FILES['frontend/src/app/sections.ts'].replace(
      '}];',
      "}, { id: 'NEW', path: 'nueva' }];",
    );
    onlyProblem(problems({ 'frontend/src/app/sections.ts': sections }), '/configuracion/nueva');
  });

  it('a screen of the index has to exist', () => {
    onlyProblem(problems(inIndex('`/`, ', '`/`, `/vieja`, ')), 'README.md:6', '/vieja');
  });

  it('a pending page needs a task that is in the plan and not done', () => {
    onlyProblem(problems(inIndex('M00-T02', 'M00-T01')), 'sigue pendiente', 'M00-T01');
    rmSync(root, { recursive: true });
    onlyProblem(problems(inIndex('M00-T02', 'M00-T99')), 'M00-T99', 'docs/plan/');
  });

  it('a page is linked once in the index, and the link works', () => {
    onlyProblem(problems({ 'docs/guia/otra.md': PAGE.replace(/!\[.*\n/, '') }), 'otra.md 0 veces');
    rmSync(root, { recursive: true });
    const found = problems(inIndex('(dar-una-cita.md)', '(dar-cita.md)'));
    assert.ok(found.some((problem) => problem.includes('dar-cita.md, que no existe')));
  });

  it('the header is the one of the index', () => {
    onlyProblem(problems(inPage('apartado: Agenda', 'apartado: Pacientes')), '«Agenda»');
    rmSync(root, { recursive: true });
    onlyProblem(problems(inPage('/agenda, /agenda/nueva', '/agenda')), '/agenda/nueva');
    rmSync(root, { recursive: true });
    onlyProblem(problems(inPage('# Dar una cita', '# Dar cita')), 'título');
    rmSync(root, { recursive: true });
    onlyProblem(problems(inPage('tipo: guia', 'tipo: manual')), 'tipo');
    rmSync(root, { recursive: true });
    onlyProblem(problems(inPage('[turno, reservar]', '[]')), 'buscar');
    rmSync(root, { recursive: true });
    onlyProblem(problems({ 'docs/guia/dar-una-cita.md': 'Sin cabecera' }).slice(0, 1), 'cabecera');
  });

  it('says who can do it, with the roles of the application', () => {
    onlyProblem(problems(inPage('**Quién puede hacerlo**', '**Quién**')), 'Quién puede hacerlo');
    rmSync(root, { recursive: true });
    onlyProblem(problems(inPage('Recepción y', 'RECEPCION y')), ':12:', '«RECEPCION» no es un rol');
    rmSync(root, { recursive: true });
    assert.deepEqual(problems(inPage('Recepción y Odontología', 'Todos los roles')), []);
  });

  it('a link goes to a page of the guide, and to one of its headings', () => {
    onlyProblem(problems(inPage('(#pasos)', '(mover.md)')), ':20:', 'mover.md');
    rmSync(root, { recursive: true });
    onlyProblem(problems(inPage('(#pasos)', '(#otros)')), ':20:', '#otros');
    rmSync(root, { recursive: true });
    onlyProblem(problems(inPage('(#pasos)', '(../adr/README.md)')), 'no es una página de la guía');
  });

  it('a link or an image written in another way is not left unchecked', () => {
    for (const link of [
      '[mover](mover.md "Mover")',
      '![](capturas/dar-una-cita/no.png "x")',
      '[mover][otra]',
      '<img src="capturas/dar-una-cita/no.png">',
      '\n\n[otra]: mover.md\n\n',
    ]) {
      const [first, ...others] = problems(inPage('*cursiva*', link));
      assert.ok(first?.includes('no está escrito como'), link);
      assert.deepEqual(others, [], link);
      rmSync(root, { recursive: true });
    }
  });

  it('a capture exists, belongs to the page and is used', () => {
    const capture = 'docs/guia/capturas/dar-una-cita/dar-cita.png';
    onlyProblem(problems({ [capture]: null }), ':18:', 'no existe');
    rmSync(root, { recursive: true });
    onlyProblem(
      problems({ 'docs/guia/capturas/dar-una-cita/vieja.png': 'x' }),
      'dar-una-cita/vieja.png',
      'ninguna página',
    );
    rmSync(root, { recursive: true });
    onlyProblem(problems({ [capture]: 'x'.repeat(MAX_CAPTURE_KB * 1000 + 1) }), 'pesa');
  });

  it('a capture has an alternative text, which says what is marked', () => {
    onlyProblem(
      problems(inPage('La agenda, con el botón «Dar cita» marcado', '')),
      'no tiene texto alternativo',
    );
    rmSync(root, { recursive: true });
    onlyProblem(problems(inPage('» marcado]', '»]')), 'qué está marcado');
  });

  it('a quote is a text of the screen, and the problem names the closest one', () => {
    onlyProblem(
      problems(inPage('Pulsa «Dar cita»', 'Pulsa «Dar la cita»')),
      ':16:',
      '«Dar la cita»',
      'es «Dar cita»',
    );
    rmSync(root, { recursive: true });
    onlyProblem(problems(inPage('*cursiva*', '«cursiva»')), ':10:', '«cursiva»');
    rmSync(root, { recursive: true });
    onlyProblem(problems(inPage('*cursiva*', '«Dar cita')), ':10:', 'sin pareja');
  });

  it('so is a message of «Si algo no sale», without quotes too', () => {
    onlyProblem(problems(inPage('| La clínica está cerrada |', '| La clínica cierra |')), ':27:');
    rmSync(root, { recursive: true });
    onlyProblem(
      problems(inPage('| La clínica está cerrada |', '| Sale «Dar cita» o Botón inventado |')),
      ':27:',
      'fuera de las comillas',
    );
  });
});

describe('the texts of the screen', () => {
  const texts = screenTexts(JSON.parse(FILES['frontend/src/assets/i18n/es.json']));

  it('match whole, with the values of their variables and without the final full stop', () => {
    for (const text of [
      'La clínica está cerrada',
      'La clínica está cerrada.',
      'Mostrar canceladas (12)',
      'Mostrar canceladas (*número*)',
      'Mostrar canceladas (Dar cita)',
    ]) {
      assert.ok(texts.has(text), text);
    }
    for (const text of [
      'La clínica',
      'dar cita',
      'Mostrar canceladas',
      'Mostrar canceladas (todas)',
    ]) {
      assert.ok(!texts.has(text), text);
    }
  });

  it('are also the errors of the backend, and nothing else of its messages', () => {
    assert.deepEqual(problems(inPage('*cursiva*', '«Gabinete ocupado» y «Como mucho 5 años»')), []);
    rmSync(root, { recursive: true });
    onlyProblem(problems(inPage('*cursiva*', '«Asunto»')), '«Asunto»');
  });

  it('that are nearly all variables match nothing', () => {
    assert.ok(!texts.has('cualquier cosa–otra'));
  });

  it('may have quotes inside', () => {
    assert.deepEqual(quotesOf('Pulsa ««Pasar a «En sala»»» y\n«Dar cita»'), [
      { line: 1, text: '«Pasar a «En sala»»' },
      { line: 2, text: 'Dar cita' },
    ]);
    assert.deepEqual(quotesOf('«Pasar a «En sala»»'), [{ line: 1, text: 'Pasar a «En sala»' }]);
    assert.deepEqual(
      quotesOf('uno» y «dos\n\ntres»').map(({ text }) => text),
      [null, null, null],
    );
  });
});

describe('the screens', () => {
  const app = (changes) => join(write(changes), 'frontend', 'src', 'app');

  it('are the routes with something to show, without the redirections', () => {
    assert.deepEqual(readScreens(app()), [
      '/',
      '/agenda',
      '/agenda/nueva',
      '/configuracion/clinica',
    ]);
  });

  it('are never left out because a route is written in another way', () => {
    const agenda = (routes) => ({
      'frontend/src/app/agenda.routes.ts': `export const AGENDA_ROUTES: Routes = ${routes};`,
    });
    for (const routes of [
      '[...others]',
      '[...others.filter(visible)]',
      '[other]',
      'build()',
      '[{ path: PATH, component: A }]',
      "[{ path: 'x' }]",
      "[{ path: 'x', component: A, children: [{ path: 'y', component: B }] }]",
      "[{ path: 'x', component: A, outlet: 'side' }]",
      "[{ ...base, path: 'x' }]",
      '[{ matcher: any, component: A }]',
    ]) {
      const changed = app(agenda(routes));
      assert.throws(() => readScreens(changed), /agenda\.routes\.ts:1: /, routes);
      rmSync(root, { recursive: true });
    }
  });
});

describe('the header and the anchors', () => {
  it('a header that is not understood is an error', () => {
    assert.throws(() => readHeader('---\ntipo guia\n---\n'), /tipo guia/);
    assert.throws(() => readHeader('---\ntipo: a\ntipo: b\n---\n'), /tipo: b/);
  });

  it('an anchor is the one of GitHub', () => {
    assert.equal(anchorOf('Si algo no sale'), 'si-algo-no-sale');
    assert.equal(anchorOf('¿Está ocupado «el» gabinete?'), 'está-ocupado-el-gabinete');
  });
});
