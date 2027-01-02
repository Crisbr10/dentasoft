// Shape and motion rules of the design system (DESIGN.md, «Shapes» and «Motion &
// Micro-interaction»), checked in every stylesheet of src/: the .scss files and the inline styles
// of the components. A style fails when it has:
// - a border-radius larger than 6px, or a pill (999px, 50vh…): a viewport unit is always a pill;
// - a percentage border-radius (50%: a circle) outside avatars and dots, whose selector names
//   them (`.avatar`, `.status-dot`…);
// - a Material shape override (`*-shape`, `corner-*`) larger than 6px, a pill or a percentage;
// - a transition of anything but colour, background, borders' colour, shadow or opacity, including
//   one without a property (it transitions `all`);
// - a @keyframes that changes anything but those properties.
//
// Content widths (DESIGN.md «Maquetación», «Anchos de contenido») are checked only in
// src/app/features/: no screen sets its own width, `app-page` does. A declaration there fails when
// it is:
// - max-width or max-inline-size with any value but 100%, which only keeps a box inside its parent;
// - width, inline-size, min-width or min-inline-size with a length other than zero (px, rem, em,
//   ch, vw…), also inside calc(), min() or fit-content().
// Zero, percentages, keywords (auto, fit-content, min-content, max-content…) and var(--ds-*) or
// var(--mat-sys-*) tokens are fine. The rule has no exceptions (M00-T20): there is no list to
// excuse a declaration, and a test checks that none comes back.
//
// Forms (M00-T19) are checked only in src/app/features/ too: a screen fills a form with what the
// server sent through `loadForm` (shared/forms), which shows at once the errors of the stored
// values that are no longer valid. A call to `reset(…)` or `resetForm(…)` with values fails; one
// without arguments, which empties the form, is fine. Tests (*.spec.ts) are not checked.
//
// Dates (#234) are checked in all of src/app/, tests aside. A native date field (`type="date"`,
// `datetime-local`, `month`, `week`) shows and reads the day in the browser's language, so
// 03/04/1980 is 4 March in English: date fields use the Material datepicker, which reads
// dd/mm/yyyy (shared/forms/dates.ts). A day without a time never comes from `toISOString()` cut
// to its first ten characters, which is the UTC day: `toIsoDate` gives the local one.
//
// Calendars (#231) are checked there too: see findCalendarViolations.
//
// Buttons that cannot be used (M00-T28, DESIGN.md «Botones que no se pueden usar») are checked in
// src/app/features/: see findDisabledViolations.
import assert from 'node:assert/strict';
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, relative, resolve } from 'node:path';
import { describe, it } from 'node:test';
import { fileURLToPath } from 'node:url';

const SCRIPTS = dirname(fileURLToPath(import.meta.url));
const SRC = resolve(SCRIPTS, '..', 'src');

const MAX_RADIUS_PX = 6;
const ROOT_FONT_SIZE_PX = 16;
// Properties a transition or an animation may change: they do not move or resize anything.
const STATIC_PROPERTIES = new Set([
  'color',
  'background',
  'background-color',
  'opacity',
  'box-shadow',
  'outline-color',
  'text-decoration-color',
  'caret-color',
  'accent-color',
  'column-rule-color',
  'fill',
  'stroke',
  'visibility',
  'display',
  'overlay',
]);
const BORDER_COLOR = /^border(-[a-z]+)*-color$/;
// Words of a transition that are not a property: timing keywords and behaviour.
const TIMING_WORDS = new Set([
  'ease',
  'ease-in',
  'ease-out',
  'ease-in-out',
  'linear',
  'step-start',
  'step-end',
  'allow-discrete',
  'normal',
  'none',
  'initial',
  'inherit',
  'unset',
  'revert',
  'revert-layer',
]);
const CIRCLE_SELECTOR = /(?:^|[^a-z])(?:avatar|dot)s?(?:[^a-z]|$)/i;
const RADIUS_PROPERTY = /^border(?:-[a-z]+)*-radius$/;
const SHAPE_ENTRY = /^\s*([\w-]*(?:shape|corner)[\w-]*)\s*:\s*(.+?)\s*,?\s*$/;

function isStaticProperty(property) {
  return STATIC_PROPERTIES.has(property) || BORDER_COLOR.test(property);
}

/** Why a radius value breaks the rules, or null when it does not. */
function radiusProblem(value) {
  if (/\d(?:[sld]?v(?:h|w|i|b|min|max))\b/i.test(value)) return 'pill (viewport unit)';
  for (const [, number, unit] of value.matchAll(/(\d*\.?\d+)(px|r?em)\b/gi)) {
    const px = Number(number) * (unit.toLowerCase() === 'px' ? 1 : ROOT_FONT_SIZE_PX);
    if (px > MAX_RADIUS_PX) return `radius larger than ${MAX_RADIUS_PX}px`;
  }
  if (/\d%/.test(value)) return 'circle (%)';
  return null;
}

/** The properties a transition value changes; one without a property changes `all`. */
function transitionedProperties(property, value) {
  // Functions (var(), cubic-bezier(), steps()) are values, never properties.
  let plain = value;
  while (/[\w-]*\([^()]*\)/.test(plain)) plain = plain.replace(/[\w-]*\([^()]*\)/g, ' ');
  return plain.split(',').map((item) => {
    const words = item.trim().split(/\s+/).filter(Boolean);
    if (property === 'transition-property') return words[0] ?? 'all';
    return words.find((word) => !/^[\d.]/.test(word) && !TIMING_WORDS.has(word)) ?? 'all';
  });
}

/** CSS with comments blanked out, keeping every offset and line break in place. */
function withoutComments(css) {
  const blank = (match) => match.replace(/[^\n]/g, ' ');
  return css.replace(/\/\*[\s\S]*?\*\//g, blank).replace(/(^|[^:])\/\/[^\n]*/g, blank);
}

/**
 * The declarations of one stylesheet: property (lower case), value, offset in the stylesheet and
 * the selectors that enclose it, outermost first (at-rules included).
 */
function* declarations(source) {
  const css = withoutComments(source);
  const selectors = [];
  let start = 0;

  const declaration = (end) => {
    const text = css.slice(start, end);
    const offset = start + (text.length - text.trimStart().length);
    const colon = text.indexOf(':');
    if (colon < 0) return null;
    const property = text.slice(0, colon).trim().toLowerCase();
    const value = text.slice(colon + 1).trim();
    return { property, value, offset, selectors: [...selectors] };
  };

  for (let i = 0; i < css.length; i++) {
    const char = css[i];
    if (char === '{' && css[i - 1] !== '#') {
      selectors.push(css.slice(start, i).trim());
      start = i + 1;
    } else if (char === '}' && selectors.length > 0) {
      const found = declaration(i);
      if (found) yield found;
      selectors.pop();
      start = i + 1;
    } else if (char === ';') {
      const found = declaration(i);
      if (found) yield found;
      start = i + 1;
    }
  }
}

/** Problems of one stylesheet, as [offset, reason] pairs. */
function stylesheetProblems(source) {
  const problems = [];

  for (const { property, value, offset, selectors } of declarations(source)) {
    const inCircle = selectors.some((selector) => CIRCLE_SELECTOR.test(selector));
    if (RADIUS_PROPERTY.test(property)) {
      const problem = radiusProblem(value);
      if (problem && !(problem === 'circle (%)' && inCircle)) problems.push([offset, problem]);
    } else if (
      (property === 'transition' || property === 'transition-property') &&
      value !== 'none'
    ) {
      const moving = transitionedProperties(property, value).filter((p) => !isStaticProperty(p));
      if (moving.length > 0) problems.push([offset, `transition of ${moving.join(', ')}`]);
    } else if (selectors.some((selector) => selector.startsWith('@keyframes'))) {
      if (!isStaticProperty(property)) problems.push([offset, `animation of ${property}`]);
    }
  }

  // Material shape overrides are entries of a Sass map, one per line.
  let offset = 0;
  for (const line of withoutComments(source).split('\n')) {
    const entry = SHAPE_ENTRY.exec(line);
    const problem = entry && radiusProblem(entry[2]);
    if (problem) problems.push([offset + line.search(/\S/), `${entry[1]}: ${problem}`]);
    offset += line.length + 1;
  }
  return problems;
}

/** The inline styles of a component (`styles: \`…\``), with their offset in the file. */
function inlineStyles(source) {
  return [...source.matchAll(/\bstyles\s*:\s*`([^`]*)`/g)].map((match) => ({
    css: match[1],
    offset: match.index + match[0].indexOf('`') + 1,
  }));
}

/** The stylesheets of every .scss and .ts file under `root`: inline styles for the latter. */
function* stylesheetFiles(root) {
  for (const entry of readdirSync(root, { recursive: true, withFileTypes: true })) {
    if (!entry.isFile() || !/\.(scss|ts)$/.test(entry.name)) continue;
    const file = join(entry.parentPath, entry.name);
    const path = relative(root, file).replaceAll('\\', '/');
    const source = readFileSync(file, 'utf8');
    const sheets = path.endsWith('.scss') ? [{ css: source, offset: 0 }] : inlineStyles(source);
    yield { path, source, sheets };
  }
}

/** The line of a stylesheet offset, counted from 1 in the file the stylesheet is in. */
function lineOf(source, sheet, offset) {
  return source.slice(0, sheet.offset + offset).split('\n').length;
}

function findDesignViolations(root) {
  const findings = [];
  for (const { path, source, sheets } of stylesheetFiles(root)) {
    const lines = source.split('\n');
    for (const sheet of sheets) {
      for (const [offset, reason] of stylesheetProblems(sheet.css)) {
        const line = lineOf(source, sheet, offset);
        findings.push(`${path}:${line}: ${lines[line - 1].trim()} (${reason})`);
      }
    }
  }
  return findings;
}

// Content widths. Only the screens in features/ are checked: the layout components in
// shared/layout and the app frame are where the three page widths are defined.
const FEATURES_DIR = 'app/features/';
const MAX_WIDTH_PROPERTIES = new Set(['max-width', 'max-inline-size']);
const WIDTH_PROPERTIES = new Set(['width', 'inline-size', 'min-width', 'min-inline-size']);
// Design tokens, which carry the sizes the system allows. One with a fallback is not matched: its
// fallback is a value of the screen.
const TOKEN_VARIABLE = /var\(\s*--(?:ds|mat-sys)-[\w-]+\s*\)/g;
const LENGTH = /(?<![\w.])(\d*\.?\d+)([a-z]+)\b/gi;
// A maximum of 100% is no width of its own: the box never grows past its parent.
const FULL_WIDTH = /^\s*100%\s*(?:!important\s*)?$/i;

/** Whether a declaration sets a width of its own: a maximum width or a fixed length. */
function setsWidth(property, value) {
  if (MAX_WIDTH_PROPERTIES.has(property)) return !FULL_WIDTH.test(value);
  if (!WIDTH_PROPERTIES.has(property)) return false;
  const withoutTokens = value.replace(TOKEN_VARIABLE, ' ');
  return [...withoutTokens.matchAll(LENGTH)].some(([, number]) => Number(number) !== 0);
}

/** The width declarations of the screens (src/app/features/) under `root`. */
function findWidthViolations(root) {
  const violations = [];
  for (const { path, source, sheets } of stylesheetFiles(root)) {
    if (!path.startsWith(FEATURES_DIR)) continue;
    for (const sheet of sheets) {
      for (const { property, value, offset, selectors } of declarations(sheet.css)) {
        if (!setsWidth(property, value)) continue;
        violations.push({
          path,
          line: lineOf(source, sheet, offset),
          selector: selectors.join(' ').replace(/\s+/g, ' '),
          property,
          value,
        });
      }
    }
  }
  return violations;
}

/** Why each width declaration of the screens fails. The rule is absolute: nothing excuses one. */
function widthProblems(violations) {
  return violations.map(
    ({ path, line, selector, property, value }) =>
      `${path}:${line}: ${property}: ${value} in "${selector}" sets a width of its own. ` +
      'Use app-page and the other layout components, or a --ds-* token.',
  );
}

describe('design rules: shapes and motion', () => {
  it('src/ has no pill, no radius above 6px and no moving transition or animation', () => {
    assert.deepEqual(findDesignViolations(SRC), []);
  });

  it('detects large radii, pills, circles and moving transitions, and accepts the rest', () => {
    const dir = mkdtempSync(join(tmpdir(), 'dentasoft-design-'));
    try {
      const write = (path, content) => {
        mkdirSync(dirname(join(dir, path)), { recursive: true });
        writeFileSync(join(dir, path), content);
      };
      write(
        'app/shapes.scss',
        [
          '.a { border-radius: 8px; }',
          '.b { border-radius: 999px; }',
          '.c { border-radius: 50vh; }',
          '.d { border-radius: 50%; }',
          '.e { border-top-left-radius: 1rem; }',
          '.f { border-radius: var(--ds-radius-md); }',
          '.g { border-radius: 6px; }',
          '.h { border-radius: 0.25rem; }',
          '.patient__avatar { border-radius: 50%; }',
          '.legend {',
          '  &__status-dot { border-radius: 50%; }',
          '}',
          '.i { border-radius: var(--x, 12px); }',
          '.j { border-radius: 4px / 2px; }',
          '// .k { border-radius: 999px; }',
          '/* .l { border-radius: 999px; } */',
          '.m { border-start-end-radius: 10dvh; }',
          '.dotted { border-radius: 50%; }',
        ].join('\n'),
      );
      write(
        'app/motion.scss',
        [
          '.a { transition: color 150ms ease-out, background-color 150ms; }',
          '.b { transition: transform 150ms; }',
          '.c { transition: all 150ms; }',
          '.d { transition: 150ms ease-out; }',
          '.e { transition: opacity var(--ds-motion-standard); }',
          '.f { transition: var(--ds-motion-standard); }',
          '.g { transition-property: opacity, width; }',
          '.h { transition: border-block-end-color 150ms cubic-bezier(0.2, 0, 0, 1); }',
          '.i { transition: none; }',
          '@keyframes fade { from { opacity: 0; } to { opacity: 1; } }',
          '@keyframes slide {',
          '  from { transform: translateY(8px); }',
          '}',
          '.j { transition: margin-inline-start 150ms; }',
        ].join('\n'),
      );
      write(
        'styles.scss',
        [
          '@include mat.button-overrides(',
          '  (',
          '    filled-container-shape: var(--ds-radius-sm),',
          '    outlined-container-shape: 9999px,',
          '  )',
          ');',
          '@include mat.theme-overrides((corner-small: 4px));',
          '@include mat.theme-overrides(',
          '  (',
          '    corner-full: 50%,',
          '  )',
          ');',
        ].join('\n'),
      );
      write(
        'app/panel.ts',
        [
          '@Component({',
          '  styles: `',
          '    .panel {',
          '      border-radius: 12px;',
          '      transition: height 150ms;',
          '    }',
          '    .avatar { border-radius: 50%; }',
          '  `,',
          '})',
          "const css = 'border-radius: 999px;';",
        ].join('\n'),
      );

      const expected = [
        'app/motion.scss:12: from { transform: translateY(8px); } (animation of transform)',
        'app/motion.scss:14: .j { transition: margin-inline-start 150ms; } (transition of margin-inline-start)',
        'app/motion.scss:2: .b { transition: transform 150ms; } (transition of transform)',
        'app/motion.scss:3: .c { transition: all 150ms; } (transition of all)',
        'app/motion.scss:4: .d { transition: 150ms ease-out; } (transition of all)',
        'app/motion.scss:6: .f { transition: var(--ds-motion-standard); } (transition of all)',
        'app/motion.scss:7: .g { transition-property: opacity, width; } (transition of width)',
        'app/panel.ts:4: border-radius: 12px; (radius larger than 6px)',
        'app/panel.ts:5: transition: height 150ms; (transition of height)',
        'app/shapes.scss:1: .a { border-radius: 8px; } (radius larger than 6px)',
        'app/shapes.scss:13: .i { border-radius: var(--x, 12px); } (radius larger than 6px)',
        'app/shapes.scss:17: .m { border-start-end-radius: 10dvh; } (pill (viewport unit))',
        'app/shapes.scss:18: .dotted { border-radius: 50%; } (circle (%))',
        'app/shapes.scss:2: .b { border-radius: 999px; } (radius larger than 6px)',
        'app/shapes.scss:3: .c { border-radius: 50vh; } (pill (viewport unit))',
        'app/shapes.scss:4: .d { border-radius: 50%; } (circle (%))',
        'app/shapes.scss:5: .e { border-top-left-radius: 1rem; } (radius larger than 6px)',
        'styles.scss:10: corner-full: 50%, (corner-full: circle (%))',
        'styles.scss:4: outlined-container-shape: 9999px, (outlined-container-shape: radius larger than 6px)',
      ];
      assert.deepEqual(findDesignViolations(dir).sort(), expected.sort());
    } finally {
      rmSync(dir, { recursive: true, force: true });
    }
  });
});

/** Runs `check` on a temporary src/ folder holding the given files (path → content). */
function withFiles(files, check) {
  const dir = mkdtempSync(join(tmpdir(), 'dentasoft-widths-'));
  try {
    for (const [path, content] of Object.entries(files)) {
      mkdirSync(dirname(join(dir, path)), { recursive: true });
      writeFileSync(join(dir, path), content);
    }
    check(dir);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

const describeWidth = (v) => `${v.path}:${v.line} ${v.selector} ${v.property}: ${v.value}`;
const violation = (changes = {}) => ({
  path: 'app/features/patients/a.scss',
  line: 3,
  selector: '.a',
  property: 'max-inline-size',
  value: '720px',
  ...changes,
});

describe('design rules: content widths', () => {
  it('features/ sets no width of its own', () => {
    assert.deepEqual(widthProblems(findWidthViolations(SRC)), []);
  });

  it('detects max widths and fixed widths in features/ only, and accepts the rest', () => {
    withFiles(
      {
        'app/features/patients/a.scss': [
          '.a { max-width: 720px; }',
          '.b { max-inline-size: 100%; }',
          '.c { width: 40rem; }',
          '.d { inline-size: 320px; }',
          '.e { min-width: 20ch; }',
          '.f { min-inline-size: 50vw; }',
          '.g { inline-size: calc(100% - 2rem); }',
          '.h { inline-size: var(--x, 12px); }',
          '.i { width: 0; min-width: 0px; inline-size: 100%; width: 50%; }',
          '.j { width: auto; inline-size: fit-content; min-inline-size: min-content; width: max-content; }',
          '.k { inline-size: var(--ds-space-8); min-width: var(--mat-sys-level1); }',
          '.l { block-size: 40rem; height: 20rem; grid-template-columns: 12rem 1fr; flex: 0 0 10rem; }',
          '.m {',
          '  &__title { max-inline-size: 48rem; }',
          '}',
          '@media (min-width: 48rem) {',
          '  .n { inline-size: 10rem; }',
          '}',
          '// .o { max-width: 10px; }',
          '/* .p { width: 10px; } */',
          '.q {',
          '  WIDTH: 3PX;',
          '}',
          '.r { max-width: 100%; MAX-INLINE-SIZE: 100% !important; }',
          '.s { max-inline-size: 90%; }',
        ].join('\n'),
        'app/features/patients/panel.ts': [
          '@Component({',
          '  styles: `',
          '    .panel {',
          '      max-inline-size: 32rem;',
          '      inline-size: 12rem;',
          '      inline-size: 100%;',
          '    }',
          '  `,',
          '})',
          "const css = 'max-width: 10px;';",
        ].join('\n'),
        'app/shared/layout/page.scss': '.page--wide { max-inline-size: 1280px; }',
        'app/shared/features/other.scss': '.other { max-width: 10px; }',
        'app/core/shell.scss': '.shell { max-width: 80rem; width: 20rem; }',
      },
      (dir) => {
        const expected = [
          'app/features/patients/a.scss:1 .a max-width: 720px',
          'app/features/patients/a.scss:3 .c width: 40rem',
          'app/features/patients/a.scss:4 .d inline-size: 320px',
          'app/features/patients/a.scss:5 .e min-width: 20ch',
          'app/features/patients/a.scss:6 .f min-inline-size: 50vw',
          'app/features/patients/a.scss:7 .g inline-size: calc(100% - 2rem)',
          'app/features/patients/a.scss:8 .h inline-size: var(--x, 12px)',
          'app/features/patients/a.scss:14 .m &__title max-inline-size: 48rem',
          'app/features/patients/a.scss:17 @media (min-width: 48rem) .n inline-size: 10rem',
          'app/features/patients/a.scss:22 .q width: 3PX',
          'app/features/patients/a.scss:25 .s max-inline-size: 90%',
          'app/features/patients/panel.ts:4 .panel max-inline-size: 32rem',
          'app/features/patients/panel.ts:5 .panel inline-size: 12rem',
        ];
        assert.deepEqual(findWidthViolations(dir).map(describeWidth).sort(), expected.sort());
      },
    );
  });

  it('fails on every width declaration, and says how to do without it', () => {
    assert.deepEqual(widthProblems([violation(), violation({ path: 'app/features/b.scss' })]), [
      'app/features/patients/a.scss:3: max-inline-size: 720px in ".a" sets a width of its own. ' +
        'Use app-page and the other layout components, or a --ds-* token.',
      'app/features/b.scss:3: max-inline-size: 720px in ".a" sets a width of its own. ' +
        'Use app-page and the other layout components, or a --ds-* token.',
    ]);
  });

  it('is absolute: no list of exceptions excuses a width (M00-T20)', () => {
    // The list that excused the widths from before the layout system is gone; it does not return.
    assert.equal(existsSync(join(SCRIPTS, 'design-rules-widths.json')), false);
    const others = readdirSync(SCRIPTS).filter(
      (name) => name.startsWith('design-rules') && name !== 'design-rules.test.mjs',
    );
    assert.deepEqual(others, []);
    // The rule only reads the declarations it found: it has nothing to weigh them against.
    assert.equal(widthProblems.length, 1);
  });
});

// Forms. A screen fills a form only through loadForm (shared/forms/load-form.ts).
const FILLS_FORM = /\.(reset|resetForm)\(\s*[^\s)]/g;

/** The calls of the screens (src/app/features/) under `root` that fill a form without loadForm. */
function findFormFillViolations(root) {
  const findings = [];
  for (const entry of readdirSync(root, { recursive: true, withFileTypes: true })) {
    if (!entry.isFile() || !entry.name.endsWith('.ts') || entry.name.endsWith('.spec.ts')) continue;
    const file = join(entry.parentPath, entry.name);
    const path = relative(root, file).replaceAll('\\', '/');
    if (!path.startsWith(FEATURES_DIR)) continue;
    readFileSync(file, 'utf8')
      .split('\n')
      .forEach((text, index) => {
        if (/^\s*(?:\/\/|\*|\/\*)/.test(text)) return;
        for (const [, method] of text.matchAll(FILLS_FORM)) {
          findings.push(`${path}:${index + 1}: ${method}(…) with values, use loadForm`);
        }
      });
  }
  return findings;
}

describe('design rules: forms', () => {
  it('features/ fills its forms only with loadForm', () => {
    assert.deepEqual(findFormFillViolations(SRC), []);
  });

  it('detects reset and resetForm with values in features/ only, and accepts the rest', () => {
    withFiles(
      {
        'app/features/clinic/a.ts': [
          'this.form.reset({ name: clinic.name });',
          'this.form.reset();',
          'directive.resetForm(value);',
          'this.form.reset( );',
          '// this.form.reset(value) is what loadForm replaces',
          ' * form.reset(value) in a comment',
          'loadForm(this.form, { name: clinic.name });',
        ].join('\n'),
        'app/features/clinic/a.spec.ts': 'form.reset({ name: "x" });',
        'app/shared/forms/b.ts': 'form.reset(value);',
      },
      (root) => {
        assert.deepEqual(findFormFillViolations(root), [
          'app/features/clinic/a.ts:1: reset(…) with values, use loadForm',
          'app/features/clinic/a.ts:3: resetForm(…) with values, use loadForm',
        ]);
      },
    );
  });
});

// Dates. A day is typed in the datepicker and turned into yyyy-mm-dd with toIsoDate (#234).
const NATIVE_DATE_FIELD = /type\s*=\s*["'](date|datetime-local|month|week)["']/g;
const UTC_DAY =
  /toISOString\(\)\s*\.\s*(?:slice|substring|substr)\(\s*0\s*,\s*10\s*\)|toISOString\(\)\s*\.\s*split\(/g;

/** The native date fields and UTC days of the code (src/app/, tests aside) under `root`. */
function findDateViolations(root) {
  const findings = [];
  for (const entry of readdirSync(root, { recursive: true, withFileTypes: true })) {
    if (!entry.isFile() || entry.name.endsWith('.spec.ts')) continue;
    if (!entry.name.endsWith('.ts') && !entry.name.endsWith('.html')) continue;
    const file = join(entry.parentPath, entry.name);
    const path = relative(root, file).replaceAll('\\', '/');
    if (!path.startsWith('app/')) continue;
    readFileSync(file, 'utf8')
      .split('\n')
      .forEach((text, index) => {
        for (const [, type] of text.matchAll(NATIVE_DATE_FIELD)) {
          findings.push(`${path}:${index + 1}: native ${type} field, use the datepicker`);
        }
        for (const _ of text.matchAll(UTC_DAY)) {
          findings.push(`${path}:${index + 1}: UTC day from toISOString(), use toIsoDate`);
        }
      });
  }
  return findings;
}

describe('design rules: dates', () => {
  it('src/app/ has no native date field and takes no day from toISOString()', () => {
    assert.deepEqual(findDateViolations(SRC), []);
  });

  it('detects native date fields and UTC days outside tests, and accepts the rest', () => {
    withFiles(
      {
        'app/features/patients/a.html': [
          '<input matInput type="date" formControlName="birthDate" />',
          "<input type='datetime-local' />",
          '<input type="month" /><input type = "week" />',
          '<input matInput [matDatepicker]="picker" />',
          '<input matInput type="time" />',
          '<input matInput type="text" />',
        ].join('\n'),
        'app/features/patients/b.ts': [
          'template: `<input type="date" />`,',
          'const day = new Date().toISOString().slice(0, 10);',
          "const other = date.toISOString().split('T')[0];",
          'const at = new Date().toISOString();',
          'const day2 = toIsoDate(date);',
        ].join('\n'),
        'app/features/patients/b.spec.ts': '<input type="date" /> x.toISOString().slice(0, 10)',
        'styles.scss': 'input[type="date"] { color: red; }',
      },
      (root) => {
        assert.deepEqual(findDateViolations(root).sort(), [
          'app/features/patients/a.html:1: native date field, use the datepicker',
          'app/features/patients/a.html:2: native datetime-local field, use the datepicker',
          'app/features/patients/a.html:3: native month field, use the datepicker',
          'app/features/patients/a.html:3: native week field, use the datepicker',
          'app/features/patients/b.ts:1: native date field, use the datepicker',
          'app/features/patients/b.ts:2: UTC day from toISOString(), use toIsoDate',
          'app/features/patients/b.ts:3: UTC day from toISOString(), use toIsoDate',
        ]);
      },
    );
  });
});

// Buttons. Anything is disabled only while the screen is working. What a field would fix can be
// pressed and says what is missing (app-form-actions); what no field fixes says why beside it.
const WORKING =
  /^(?:(?:saving|busy|loading|searching|accepting|reloading|retrying|exporting|publishing|working)\(\)(?: !== null)?|status\(\) === 'checking')$/;
/** Disabled with the reason written beside it, and named by its aria-describedby. */
const WITH_REASON = ['clinic/opening-hours-form.ts: full()'];
/** Still as before (#342). It can only shrink: take out each one that is changed. */
const NOT_CHANGED_YET = [
  'clinic/clinic-logo.ts: pending()',
  'patients/patient-record.html: true',
  'privacy/blocked-patients.html: destroyable().length === 0',
  'privacy/blocked-patients.html: !canDestroy(patient)',
  'privacy/blocked-patients.html: selected().size === 0',
  'privacy/erasure-candidates.html: selected().size === 0',
  'privacy/legal-texts.html: editing() !== null',
  'privacy/legal-texts.html: form.invalid',
  'privacy/legal-texts.html: form.pristine',
];

/** Each reason of the screens under `root` to disable something, other than being at work. */
function findDisabledReasons(root) {
  const reasons = new Set();
  for (const entry of readdirSync(root, { recursive: true, withFileTypes: true })) {
    if (!entry.isFile() || entry.name.endsWith('.spec.ts')) continue;
    if (!entry.name.endsWith('.ts') && !entry.name.endsWith('.html')) continue;
    const file = join(entry.parentPath, entry.name);
    const path = relative(root, file).replaceAll('\\', '/');
    if (!path.startsWith(FEATURES_DIR)) continue;
    for (const [, binding] of readFileSync(file, 'utf8').matchAll(
      /\[(?:attr\.(?:aria-)?)?disabled\]\s*=\s*"([^"]*)"/g,
    )) {
      for (const reason of binding.split(/\|\||&&/).map((part) => part.trim())) {
        if (!WORKING.test(reason)) reasons.add(`${path.slice(FEATURES_DIR.length)}: ${reason}`);
      }
    }
  }
  return [...reasons].sort();
}

describe('design rules: buttons that cannot be used', () => {
  it('disables nothing for what a field would fix, except what is not changed yet', () => {
    assert.deepEqual(
      findDisabledReasons(SRC),
      [...WITH_REASON, ...NOT_CHANGED_YET].sort(),
      'press it and say what is missing (DESIGN.md «Botones que no se pueden usar»), or take it out of the list if it no longer is',
    );
  });

  it('detects every other reason, and accepts being at work', () => {
    withFiles(
      {
        'app/features/clinic/a.html': [
          '<button [disabled]="saving() || form.invalid">',
          '<button [attr.aria-disabled]="!state().dirty">',
          '<button [disabled]="busy() !== null || loading()">',
          '<button\n  [disabled]="\n    !canApply(user)\n  "\n>',
        ].join('\n'),
        'app/features/clinic/b.ts': 'template: `<button [disabled]="form.pristine">`,',
        'app/features/clinic/b.spec.ts': '<button [disabled]="form.invalid">',
        'app/shared/forms/c.ts': '<button [disabled]="disabled()">',
      },
      (root) => {
        assert.deepEqual(findDisabledReasons(root), [
          'clinic/a.html: !canApply(user)',
          'clinic/a.html: !state().dirty',
          'clinic/a.html: form.invalid',
          'clinic/b.ts: form.pristine',
        ]);
      },
    );
  });
});

// Calendars (#231). Every component with a calendar carries `provideDates()` in its own
// `providers`: in the app or the route its texts are in English, and a dialog fails to open.
const CALENDAR_PART = /\bMat(?:Datepicker(?!Intl\b)|DateRange|StartDate|EndDate|Calendar)\w*/;
const CALENDAR_IMPORT =
  /import\s*(?:type\s*)?\{([^}]*)\}\s*from\s*['"]@angular\/material\/datepicker['"]/g;

/** The components of src/app/ (tests aside) under `root` with a calendar and no provideDates(). */
function findCalendarViolations(root) {
  const findings = [];
  for (const entry of readdirSync(root, { recursive: true, withFileTypes: true })) {
    if (!entry.isFile() || !entry.name.endsWith('.ts') || entry.name.endsWith('.spec.ts')) continue;
    const file = join(entry.parentPath, entry.name);
    const path = relative(root, file).replaceAll('\\', '/');
    if (!path.startsWith('app/')) continue;
    const code = readFileSync(file, 'utf8').replace(/^\s*(?:\/\/|\*|\/\*).*$/gm, '');
    if (![...code.matchAll(CALENDAR_IMPORT)].some(([, names]) => CALENDAR_PART.test(names))) {
      continue;
    }
    const components = code
      .split(/(?=@Component\()/)
      .slice(1)
      .map((text) => ({
        name: /\bclass\s+(\w+)/.exec(text)?.[1],
        metadata: text.split(/\bclass\s/)[0],
      }))
      .filter(({ metadata }) =>
        CALENDAR_PART.test(/\n\s*imports:\s*\[([^\]]*)\]/.exec(metadata)?.[1] ?? ''),
      );
    if (components.length === 0) {
      findings.push(`${path}: calendar outside the imports of a component`);
    }
    for (const { name, metadata } of components) {
      if (!/\n\s*providers:\s*\[[^\]]*\bprovideDates\(\)/.test(metadata)) {
        findings.push(`${path}: ${name} has a calendar without provideDates()`);
      }
    }
  }
  return findings.sort();
}

describe('design rules: calendars', () => {
  it('every component of src/app/ with a calendar carries provideDates()', () => {
    assert.deepEqual(findCalendarViolations(SRC), []);
  });

  it('detects a calendar without provideDates(), and accepts the rest', () => {
    const from = "import { MatDatepickerModule } from '@angular/material/datepicker';\n";
    const component = (name, ...metadata) =>
      `@Component({\n${metadata.map((line) => `  ${line},\n`).join('')}})\nexport class ${name} {}\n`;
    const calendar = 'imports: [MatInputModule, MatDatepickerModule]';
    withFiles(
      {
        'app/features/a/none.ts': from + component('None', calendar),
        'app/features/a/other.ts': from + component('Other', calendar, 'providers: [AgendaNames]'),
        'app/features/a/comment.ts':
          from + component('Comment', calendar, '// providers: [provideDates()]'),
        'app/features/a/two.ts':
          from +
          component('First', calendar, 'providers: [provideDates()]') +
          component('Second', calendar),
        'app/features/a/list.ts': `${from}export const FIELDS = [MatDatepickerModule];\n`,
        'app/features/a/good.ts':
          from + component('Good', calendar, 'providers: [AgendaNames, provideDates()]'),
        'app/features/a/plain.ts': component('Plain', 'imports: [MatInputModule]'),
        'app/features/a/none.spec.ts': from + component('Host', calendar),
        'app/shared/forms/intl.ts':
          "import { MatDatepickerIntl } from '@angular/material/datepicker';\n",
      },
      (root) => {
        assert.deepEqual(findCalendarViolations(root), [
          'app/features/a/comment.ts: Comment has a calendar without provideDates()',
          'app/features/a/list.ts: calendar outside the imports of a component',
          'app/features/a/none.ts: None has a calendar without provideDates()',
          'app/features/a/other.ts: Other has a calendar without provideDates()',
          'app/features/a/two.ts: Second has a calendar without provideDates()',
        ]);
      },
    );
  });
});

/** The contrast between two #rrggbb colours, as WCAG 2 measures it. */
function contrast(one, other) {
  const luminance = (hex) => {
    const [red, green, blue] = hex
      .match(/[0-9a-f]{2}/gi)
      .map((channel) => parseInt(channel, 16) / 255)
      .map((value) => (value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4));
    return 0.2126 * red + 0.7152 * green + 0.0722 * blue;
  };
  const [dark, light] = [luminance(one), luminance(other)].sort((a, b) => a - b);
  return (light + 0.05) / (dark + 0.05);
}

describe('design rules: text links', () => {
  it('measures the contrast of WCAG', () => {
    assert.equal(contrast('#000000', '#ffffff'), 21);
    assert.equal(contrast('#777777', '#ffffff').toFixed(2), '4.48');
  });

  it('are read on every background of the app: 4.5:1 or more', () => {
    const tokens = readFileSync(join(SRC, 'styles', '_tokens.scss'), 'utf8');
    const colors = new Map(
      [...tokens.matchAll(/--ds-color-([a-z-]+):\s*(#[0-9a-f]{6});/gi)].map(([, name, hex]) => [
        name,
        hex,
      ]),
    );
    const backgrounds = [...colors.keys()].filter((name) =>
      /^(background|surface(-muted)?|(?!border).*-subtle)$/.test(name),
    );
    assert.equal(backgrounds.length, 8, backgrounds.join(', '));
    const unreadable = ['primary', 'primary-hover'].flatMap((link) =>
      backgrounds
        .filter((background) => contrast(colors.get(link), colors.get(background)) < 4.5)
        .map((background) => `${link} on ${background}`),
    );
    assert.deepEqual(unreadable, []);
  });
});
