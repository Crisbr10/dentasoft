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
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join, relative, resolve } from 'node:path';
import { describe, it } from 'node:test';
import { fileURLToPath } from 'node:url';

const SRC = resolve(dirname(fileURLToPath(import.meta.url)), '..', 'src');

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

/** Problems of one stylesheet, as [offset, reason] pairs. */
function stylesheetProblems(source) {
  const css = withoutComments(source);
  const problems = [];
  const selectors = [];
  let start = 0;

  const declaration = (end) => {
    const text = css.slice(start, end);
    const offset = start + (text.length - text.trimStart().length);
    const colon = text.indexOf(':');
    if (colon < 0) return;
    const property = text.slice(0, colon).trim().toLowerCase();
    const value = text.slice(colon + 1).trim();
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
  };

  for (let i = 0; i < css.length; i++) {
    const char = css[i];
    if (char === '{' && css[i - 1] !== '#') {
      selectors.push(css.slice(start, i).trim());
      start = i + 1;
    } else if (char === '}' && selectors.length > 0) {
      declaration(i);
      selectors.pop();
      start = i + 1;
    } else if (char === ';') {
      declaration(i);
      start = i + 1;
    }
  }

  // Material shape overrides are entries of a Sass map, one per line.
  let offset = 0;
  for (const line of css.split('\n')) {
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

function findDesignViolations(root) {
  const findings = [];
  for (const entry of readdirSync(root, { recursive: true, withFileTypes: true })) {
    if (!entry.isFile() || !/\.(scss|ts)$/.test(entry.name)) continue;
    const file = join(entry.parentPath, entry.name);
    const path = relative(root, file).replaceAll('\\', '/');
    const source = readFileSync(file, 'utf8');
    const sheets = path.endsWith('.scss') ? [{ css: source, offset: 0 }] : inlineStyles(source);
    const lines = source.split('\n');
    for (const sheet of sheets) {
      for (const [offset, reason] of stylesheetProblems(sheet.css)) {
        const line = source.slice(0, sheet.offset + offset).split('\n').length;
        findings.push(`${path}:${line}: ${lines[line - 1].trim()} (${reason})`);
      }
    }
  }
  return findings;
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
