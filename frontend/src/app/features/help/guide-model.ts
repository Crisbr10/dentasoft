// What a page of the user guide (docs/guia/) becomes when the application is built
// (scripts/guide/convert.mjs, ADR 0046). It is data, never HTML: `GuideBlocks` draws it. The kinds
// are a closed list: Markdown that is none of them fails the build.

/** Text inside a paragraph, a cell or a title. */
export type GuideInline =
  | { readonly kind: 'text' | 'code'; readonly text: string }
  | { readonly kind: 'strong' | 'em'; readonly content: readonly GuideInline[] }
  /** To another page of the guide, or to a heading of one. */
  | {
      readonly kind: 'page';
      readonly page: string;
      readonly anchor?: string;
      readonly content: readonly GuideInline[];
    }
  /** To another site, always https. */
  | { readonly kind: 'site'; readonly url: string; readonly content: readonly GuideInline[] };

export interface GuideImage {
  readonly kind: 'image';
  /** Where it is served, with a hash of its content in the name. */
  readonly src: string;
  readonly alt: string;
  /** In CSS pixels: the captures have twice as many (ADR 0045). */
  readonly width: number;
  readonly height: number;
}

export type GuideBlock =
  | {
      readonly kind: 'heading';
      readonly level: 2 | 3;
      readonly id: string;
      readonly content: readonly GuideInline[];
    }
  | { readonly kind: 'paragraph'; readonly content: readonly GuideInline[] }
  | {
      readonly kind: 'list';
      readonly ordered: boolean;
      readonly items: readonly (readonly GuideBlock[])[];
    }
  | GuideImage
  | {
      readonly kind: 'table';
      readonly head: readonly (readonly GuideInline[])[];
      readonly rows: readonly (readonly (readonly GuideInline[])[])[];
    }
  /** The table of «Si algo no sale»: what is seen, and what to do. */
  | {
      readonly kind: 'trouble';
      readonly items: readonly {
        readonly seen: readonly GuideInline[];
        readonly answer: readonly GuideInline[];
      }[];
    }
  /** «Conviene saber»: what is worth knowing before going on. */
  | { readonly kind: 'notice'; readonly blocks: readonly GuideBlock[] };

export type GuideKind = 'recorrido' | 'guia' | 'consulta';

/** What the home, the menu and the search know of a page without downloading it. */
export interface GuideSummary {
  /** The name of its file, and its address: /ayuda/<slug>. */
  readonly slug: string;
  readonly title: string;
  readonly section: string;
  readonly kind: GuideKind;
  /** The screens it explains, such as `/pacientes/:id`. */
  readonly screens: readonly string[];
}

export interface GuidePage extends GuideSummary {
  /** The day it was last checked, as yyyy-mm-dd. */
  readonly updated: string;
  readonly intro: readonly GuideInline[];
  /** Who can do it, without the «Quién puede hacerlo» of the start. */
  readonly who: readonly GuideInline[];
  readonly blocks: readonly GuideBlock[];
}

export interface GuideSection {
  readonly title: string;
  /** The anchor of its title: the key of its description in es.json, and its place in the home. */
  readonly id: string;
  readonly pages: readonly GuideSummary[];
}

/** What the search looks at in a page. */
export interface GuideSearchEntry {
  readonly slug: string;
  /** The words of `buscar`. */
  readonly words: readonly string[];
  readonly headings: readonly string[];
  /** The text of each paragraph, item and cell, in order. */
  readonly text: readonly string[];
}
