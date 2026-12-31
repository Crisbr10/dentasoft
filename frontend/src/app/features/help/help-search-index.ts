import { GuideSearchEntry, GuideSummary } from './guide-model';

export interface GuideMatch {
  readonly page: GuideSummary;
  /** The first text of the page with one of the words, or how it starts. */
  readonly excerpt: string;
}

/** A page with its words ready to compare. */
interface IndexedPage {
  readonly page: GuideSummary;
  readonly text: readonly string[];
  readonly fields: readonly { readonly weight: number; readonly words: readonly string[] }[];
}

export type GuideIndex = readonly IndexedPage[];

/** What a match is worth in the title, in the words of `buscar`, in a heading and in the text. */
const WEIGHTS = { title: 10, words: 6, heading: 4, text: 1 };
const MAX_RESULTS = 8;
const EXCERPT_LENGTH = 120;
/** Words that say nothing about what is wanted: «cómo anular una cita» is «anular cita». */
const EMPTY_WORDS = new Set(
  'a al como con de del donde el en es esta la las lo los me mi no o para por puedo que quiero se si su un una y'.split(
    ' ',
  ),
);

/** Without accents nor capitals. The length stays the same, so a place in one is the same in the other. */
export function fold(text: string): string {
  return [...text]
    .map((letter) => {
      const plain = letter.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();
      return plain.length === letter.length ? plain : letter;
    })
    .join('');
}

function wordsOf(text: string): string[] {
  return fold(text).match(/[\p{L}\p{N}]+/gu) ?? [];
}

export function buildIndex(
  pages: readonly GuideSummary[],
  entries: readonly GuideSearchEntry[],
): GuideIndex {
  return pages.flatMap((page) => {
    const entry = entries.find(({ slug }) => slug === page.slug);
    return entry
      ? {
          page,
          text: entry.text,
          fields: [
            { weight: WEIGHTS.title, words: wordsOf(page.title) },
            { weight: WEIGHTS.words, words: wordsOf(entry.words.join(' ')) },
            { weight: WEIGHTS.heading, words: wordsOf(entry.headings.join(' ')) },
            { weight: WEIGHTS.text, words: wordsOf(entry.text.join(' ')) },
          ],
        }
      : [];
  });
}

/**
 * The guides with every word of what is typed, the best first. The last word may be half written,
 * and a plural finds its singular. Nothing leaves the browser: the index is all here.
 */
export function searchGuide(index: GuideIndex, typed: string): readonly GuideMatch[] {
  const all = wordsOf(typed);
  const useful = all.filter((word) => !EMPTY_WORDS.has(word));
  const words = (useful.length > 0 ? useful : all).map(singular);
  if (words.length === 0) {
    return [];
  }
  return index
    .map((entry) => ({ entry, score: scoreOf(entry, words) }))
    .filter(({ score }) => score > 0)
    .sort((a, b) => b.score - a.score)
    .slice(0, MAX_RESULTS)
    .map(({ entry }) => ({ page: entry.page, excerpt: excerptOf(entry.text, words) }));
}

/** «citas» finds «cita», and «gabinetes», «gabinete». */
function singular(word: string): string {
  return word.length > 4 ? word.replace(/s$/, '') : word;
}

/** Zero if a word is nowhere in the page. */
function scoreOf({ fields }: IndexedPage, words: readonly string[]): number {
  let total = 0;
  for (const word of words) {
    const best = fields.find((field) => field.words.some((other) => other.startsWith(word)));
    if (!best) {
      return 0;
    }
    total += best.weight;
  }
  return total;
}

function excerptOf(text: readonly string[], words: readonly string[]): string {
  for (const paragraph of text) {
    const place = placeOf(fold(paragraph), words);
    if (place !== -1) {
      return cut(paragraph, place);
    }
  }
  return cut(text[0] ?? '', 0);
}

function placeOf(folded: string, words: readonly string[]): number {
  for (const match of folded.matchAll(/[\p{L}\p{N}]+/gu)) {
    if (words.some((word) => match[0].startsWith(word))) {
      return match.index;
    }
  }
  return -1;
}

/** The text around a place, from the start of a word to the end of another. */
function cut(text: string, place: number): string {
  if (text.length <= EXCERPT_LENGTH) {
    return text;
  }
  let start = Math.max(0, Math.min(place - EXCERPT_LENGTH / 3, text.length - EXCERPT_LENGTH));
  start = start === 0 ? 0 : text.indexOf(' ', start) + 1;
  let end = start + EXCERPT_LENGTH;
  end = end >= text.length ? text.length : text.lastIndexOf(' ', end);
  return `${start > 0 ? '…' : ''}${text.slice(start, end)}${end < text.length ? '…' : ''}`;
}
