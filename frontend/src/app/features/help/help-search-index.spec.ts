import { GuideSummary } from './guide-model';
import { buildIndex, fold, searchGuide } from './help-search-index';

const summary = (slug: string, title: string): GuideSummary => ({
  slug,
  title,
  section: 'Agenda',
  kind: 'guia',
  screens: [],
});
const LONG =
  'La clínica abre de lunes a viernes, y el buscador solo ofrece las horas en las que el profesional trabaja. Con una urgencia puedes dar la cita igualmente, escribiendo el motivo, y las dos se ven a la vez.';

const INDEX = buildIndex(
  [
    summary('dar', 'Dar una cita y buscar un hueco'),
    summary('bloqueos', 'Horarios semanales, festivos y bloqueos'),
    summary('cancelar', 'Mover y cancelar'),
  ],
  [
    {
      slug: 'dar',
      words: ['reservar', 'turno'],
      headings: ['El gabinete está ocupado'],
      text: ['Reserva una hora.', LONG],
    },
    { slug: 'bloqueos', words: ['vacaciones'], headings: [], text: ['Para cerrar la agenda.'] },
    { slug: 'cancelar', words: ['anular'], headings: [], text: ['Para una cita ya dada.'] },
  ],
);
const found = (typed: string) => searchGuide(INDEX, typed).map(({ page }) => page.slug);

describe('the search of the Help', () => {
  it.each([
    ['the title', 'festivos', 'bloqueos'],
    ['the words of «buscar»', 'vacaciones', 'bloqueos'],
    ['a heading', 'gabinete', 'dar'],
    ['the text', 'urgencia', 'dar'],
  ])('finds by %s', (_, typed, slug) => {
    expect(found(typed)).toEqual([slug]);
  });

  it('does not mind accents, capitals nor a word half written', () => {
    expect(found('CLÍNICA')).toEqual(['dar']);
    expect(found('clinica')).toEqual(['dar']);
    expect(found('vacaci')).toEqual(['bloqueos']);
  });

  it('finds the singular of a plural', () => {
    expect(found('gabinetes ocupados')).toEqual(['dar']);
  });

  it('puts first the page that has it in its title', () => {
    expect(found('cita')).toEqual(['dar', 'cancelar']);
  });

  it('needs every word, except the ones that say nothing', () => {
    expect(found('anular cita')).toEqual(['cancelar']);
    expect(found('¿Cómo puedo anular una cita?')).toEqual(['cancelar']);
    expect(found('anular vacaciones')).toEqual([]);
  });

  it('finds nothing without words', () => {
    expect(found('')).toEqual([]);
    expect(found('  ¿? ')).toEqual([]);
  });

  it('shows the text around the word, or how the page starts', () => {
    const [match] = searchGuide(INDEX, 'urgencia');
    expect(match.excerpt).toMatch(/^….*una urgencia puedes.*…$/);
    expect(match.excerpt.length).toBeLessThan(125);
    expect(searchGuide(INDEX, 'turno')[0].excerpt).toBe('Reserva una hora.');
  });

  it('folds a text without changing its length', () => {
    expect(fold('Añadir ÁÉ — İß')).toHaveLength('Añadir ÁÉ — İß'.length);
    expect(fold('Más PÁGINA')).toBe('mas pagina');
  });
});
