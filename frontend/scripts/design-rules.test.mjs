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
// var(--mat-sys-*) tokens are fine. The declarations that exist today are listed in
// design-rules-widths.json, a list that only shrinks: see MAX_WIDTH_EXCEPTIONS.
//
// Forms (M00-T19) are checked only in src/app/features/ too: a screen fills a form with what the
// server sent through `loadForm` (shared/forms), which shows at once the errors of the stored
// values that are no longer valid. A call to `reset(…)` or `resetForm(…)` with values fails; one
// without arguments, which empties the form, is fine. Tests (*.spec.ts) are not checked.
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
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
const WIDTH_EXCEPTIONS_FILE = join(SCRIPTS, 'design-rules-widths.json');
const WIDTH_EXCEPTIONS_NAME = 'scripts/design-rules-widths.json';
const MAX_WIDTH_PROPERTIES = new Set(['max-width', 'max-inline-size']);
const WIDTH_PROPERTIES = new Set(['width', 'inline-size', 'min-width', 'min-inline-size']);
// Design tokens, which carry the sizes the system allows. One with a fallback is not matched: its
// fallback is a value of the screen.
const TOKEN_VARIABLE = /var\(\s*--(?:ds|mat-sys)-[\w-]+\s*\)/g;
const LENGTH = /(?<![\w.])(\d*\.?\d+)([a-z]+)\b/gi;
// A maximum of 100% is no width of its own: the box never grows past its parent.
const FULL_WIDTH = /^\s*100%\s*(?:!important\s*)?$/i;
// The number of entries of design-rules-widths.json. It may only decrease: lower it when an entry
// is removed, never raise it. The test fails when the list has more or fewer entries than this.
const MAX_WIDTH_EXCEPTIONS = 6;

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

function readWidthExceptions() {
  return JSON.parse(readFileSync(WIDTH_EXCEPTIONS_FILE, 'utf8')).exceptions;
}

const exceptionKey = (file, selector, property) => JSON.stringify([file, selector, property]);

/**
 * What is wrong with the width exceptions: a violation without an exception, an exception without
 * a violation, a malformed entry, or a list that is not as long as `max`. An exception is a file,
 * a selector (the nesting of a rule) and a property, so it survives its declaration moving or
 * changing value; each covers one declaration.
 */
function widthExceptionProblems(violations, exceptions, max) {
  const problems = [];
  const open = new Map();
  exceptions.forEach((entry, index) => {
    const text = (value) => typeof value === 'string' && value.trim() !== '';
    if (
      !text(entry?.file) ||
      !text(entry.selector) ||
      (!WIDTH_PROPERTIES.has(entry.property) && !MAX_WIDTH_PROPERTIES.has(entry.property)) ||
      !text(entry.reason)
    ) {
      problems.push(
        `${WIDTH_EXCEPTIONS_NAME}: entry ${index + 1} needs a file, a selector, a width property ` +
          'and a reason.',
      );
      return;
    }
    const key = exceptionKey(entry.file, entry.selector, entry.property);
    open.set(key, { entry, count: (open.get(key)?.count ?? 0) + 1 });
  });

  for (const { path, line, selector, property, value } of violations) {
    const exception = open.get(exceptionKey(path, selector, property));
    if (exception && exception.count > 0) {
      exception.count--;
    } else {
      problems.push(
        `${path}:${line}: ${property}: ${value} in "${selector}" sets a width of its own. ` +
          'Use app-page and the other layout components, or a --ds-* token; do not add it to ' +
          `${WIDTH_EXCEPTIONS_NAME}, which only shrinks.`,
      );
    }
  }
  for (const { entry, count } of open.values()) {
    if (count === 0) continue;
    problems.push(
      `${WIDTH_EXCEPTIONS_NAME}: the exception for ${entry.file} "${entry.selector}" ` +
        `${entry.property} is no longer needed. Remove it from the list and lower ` +
        'MAX_WIDTH_EXCEPTIONS in scripts/design-rules.test.mjs.',
    );
  }

  if (exceptions.length > max) {
    problems.push(
      `${WIDTH_EXCEPTIONS_NAME} has ${exceptions.length} entries, more than MAX_WIDTH_EXCEPTIONS ` +
        `(${max}). The list only shrinks: remove entries instead of adding them.`,
    );
  } else if (exceptions.length < max) {
    problems.push(
      `${WIDTH_EXCEPTIONS_NAME} has ${exceptions.length} entries but MAX_WIDTH_EXCEPTIONS is ` +
        `${max}. Lower MAX_WIDTH_EXCEPTIONS to ${exceptions.length} in ` +
        'scripts/design-rules.test.mjs.',
    );
  }
  return problems;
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
const exception = (changes = {}) => ({
  file: 'app/features/patients/a.scss',
  selector: '.a',
  property: 'max-inline-size',
  reason: 'M00-T17 patients screens',
  ...changes,
});

describe('design rules: content widths', () => {
  it('features/ sets no width outside the exceptions list, and the list only shrinks', () => {
    assert.deepEqual(
      widthExceptionProblems(findWidthViolations(SRC), readWidthExceptions(), MAX_WIDTH_EXCEPTIONS),
      [],
    );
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

  it('accepts a violation that is in the exceptions list, wherever it moves in its file', () => {
    assert.deepEqual(widthExceptionProblems([violation()], [exception()], 1), []);
    assert.deepEqual(
      widthExceptionProblems([violation({ line: 90, value: '30rem' })], [exception()], 1),
      [],
    );
  });

  it('fails on a violation that is not in the list, and asks not to add it', () => {
    assert.deepEqual(widthExceptionProblems([violation()], [], 0), [
      'app/features/patients/a.scss:3: max-inline-size: 720px in ".a" sets a width of its own. ' +
        'Use app-page and the other layout components, or a --ds-* token; do not add it to ' +
        'scripts/design-rules-widths.json, which only shrinks.',
    ]);
    // The same selector and property with another selector or property is another violation.
    assert.equal(
      widthExceptionProblems([violation({ selector: '.b' })], [exception()], 1).length,
      2,
    );
    assert.equal(
      widthExceptionProblems([violation({ property: 'width' })], [exception()], 1).length,
      2,
    );
    // Each exception covers one declaration.
    assert.equal(
      widthExceptionProblems([violation(), violation({ line: 4 })], [exception()], 1).length,
      1,
    );
  });

  it('fails on an exception that no longer matches a violation, and asks to remove it', () => {
    assert.deepEqual(widthExceptionProblems([], [exception()], 1), [
      'scripts/design-rules-widths.json: the exception for app/features/patients/a.scss ".a" ' +
        'max-inline-size is no longer needed. Remove it from the list and lower ' +
        'MAX_WIDTH_EXCEPTIONS in scripts/design-rules.test.mjs.',
    ]);
  });

  it('fails when the list has more entries than MAX_WIDTH_EXCEPTIONS, or fewer', () => {
    const two = [exception(), exception({ selector: '.b' })];
    const found = [violation(), violation({ selector: '.b' })];
    assert.deepEqual(widthExceptionProblems(found, two, 2), []);
    assert.deepEqual(widthExceptionProblems(found, two, 1), [
      'scripts/design-rules-widths.json has 2 entries, more than MAX_WIDTH_EXCEPTIONS (1). ' +
        'The list only shrinks: remove entries instead of adding them.',
    ]);
    assert.deepEqual(widthExceptionProblems(found, two, 3), [
      'scripts/design-rules-widths.json has 2 entries but MAX_WIDTH_EXCEPTIONS is 3. ' +
        'Lower MAX_WIDTH_EXCEPTIONS to 2 in scripts/design-rules.test.mjs.',
    ]);
  });

  it('fails on an entry without file, selector, a width property or a reason', () => {
    for (const bad of [
      exception({ file: '' }),
      exception({ selector: undefined }),
      exception({ property: 'height' }),
      exception({ reason: '  ' }),
    ]) {
      const problems = widthExceptionProblems([violation()], [bad], 1);
      assert.ok(
        problems.some((problem) => problem.includes('entry 1')),
        `${JSON.stringify(bad)} was accepted`,
      );
    }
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
