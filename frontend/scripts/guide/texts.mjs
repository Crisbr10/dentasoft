// The texts of the screen a page quotes. In a page, «…» is only for them: whatever is inside has to
// be a whole text of es.json, so nothing has to guess whether a quote is a button or a phrase.

/**
 * A text with variables («Mostrar canceladas ({{count}})») matches when each value has a number, is
 * written in *cursiva* («No hay huecos hasta el *día*») or is itself a text of the screen. Any other
 * value is a mistake: «Desde el menú» is not the «Desde el {{from}}» of the application. One with
 * fewer letters of its own than this («{{start}}–{{end}}») says nothing, so it is not taken into
 * account.
 */
const MIN_LETTERS = 6;

/** The final full stop and the spaces do not count: a quote rarely keeps the full stop. */
function normalize(text) {
  return text.replace(/\s+/g, ' ').trim().replace(/\.$/, '');
}

/** Every text of a translation file, whatever its key. */
export function allTexts(translations) {
  return Object.values(translations).flatMap((value) =>
    typeof value === 'string' ? [value] : allTexts(value),
  );
}

/**
 * The messages of the errors the backend answers with, which the screens show as they come: the
 * `problemDetail.*` of messages.properties. Their variables are `{0}`, written here as in es.json.
 */
export function errorMessages(properties) {
  return [...properties.matchAll(/^problemDetail\.[^=\s]+\s*=\s*(.+?)\s*$/gm)].map(([, message]) =>
    message.replace(/\{(\d+)\}/g, '{{$1}}').replaceAll("''", "'"),
  );
}

/** Tells whether a quote is a text of the screen, and which one is the most alike if it is not. */
export function screenTexts(translations, errors = []) {
  const exact = new Set();
  const patterns = [];
  for (const text of [...allTexts(translations), ...errors].map(normalize)) {
    const parts = text.split(/\{\{.*?\}\}/);
    if (parts.length === 1) {
      exact.add(text);
    } else if ((parts.join('').match(/\p{L}/gu) ?? []).length >= MIN_LETTERS) {
      const literal = parts.map((part) => part.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
      patterns.push({ text, pattern: new RegExp(`^${literal.join('(.+)')}$`, 'u') });
    }
  }
  const known = [...exact, ...patterns.map(({ text }) => text)];
  const isValue = (value) =>
    /\d/.test(value) || /^\*[^*]+\*$/.test(value) || exact.has(normalize(value));
  return {
    has(quote) {
      const text = normalize(quote);
      return (
        exact.has(text) ||
        patterns.some(({ pattern }) => pattern.exec(text)?.slice(1).every(isValue))
      );
    },
    closest(quote) {
      const text = normalize(quote);
      let best = { text: '', distance: Infinity };
      for (const candidate of known) {
        if (Math.abs(candidate.length - text.length) >= best.distance) continue;
        const distance = editDistance(text.toLowerCase(), candidate.toLowerCase());
        if (distance < best.distance) best = { text: candidate, distance };
      }
      return best.text;
    },
  };
}

function editDistance(a, b) {
  let previous = Array.from({ length: b.length + 1 }, (_, index) => index);
  for (let i = 1; i <= a.length; i++) {
    const current = [i];
    for (let j = 1; j <= b.length; j++) {
      current[j] = Math.min(
        previous[j] + 1,
        current[j - 1] + 1,
        previous[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1),
      );
    }
    previous = current;
  }
  return previous[b.length];
}

/**
 * The quotes of a text with their line. A quote may have others inside («Pasar a «En sala»»), and
 * then only the outer one counts. A quote that does not close in its paragraph has `text: null`.
 */
export function quotesOf(text) {
  const quotes = [];
  let depth = 0;
  let start = 0;
  let line = 1;
  let startLine = 1;
  for (let index = 0; index < text.length; index++) {
    const character = text[index];
    if (character === '«') {
      if (depth === 0) {
        start = index + 1;
        startLine = line;
      }
      depth++;
    } else if (character === '»') {
      if (depth === 0) {
        quotes.push({ line, text: null });
      } else if (--depth === 0) {
        quotes.push({ line: startLine, text: text.slice(start, index) });
      }
    } else if (character === '\n') {
      if (depth > 0 && /^\s*(\n|$)/.test(text.slice(index + 1))) {
        quotes.push({ line: startLine, text: null });
        depth = 0;
      }
      line++;
    }
  }
  if (depth > 0) quotes.push({ line: startLine, text: null });
  return quotes;
}
