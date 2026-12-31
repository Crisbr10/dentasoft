import { Guide } from '../app/features/help/guide';
import { GuideInline, GuidePage, GuideSection } from '../app/features/help/guide-model';

const text = (value: string): GuideInline[] => [{ kind: 'text', text: value }];

function page(
  slug: string,
  title: string,
  section: string,
  more: Partial<GuidePage> = {},
): GuidePage {
  return {
    slug,
    title,
    section,
    kind: 'guia',
    screens: [],
    updated: '2026-12-31',
    intro: text(`Para ${title.toLowerCase()}.`),
    who: text('Recepción.'),
    blocks: [
      { kind: 'heading', level: 2, id: 'pasos', content: text('Pasos') },
      { kind: 'list', ordered: true, items: [[{ kind: 'paragraph', content: text('Pulsa.') }]] },
      { kind: 'heading', level: 2, id: 'si-algo-no-sale', content: text('Si algo no sale') },
      {
        kind: 'trouble',
        items: [
          { seen: text('«Uno»'), answer: text('Haz esto.') },
          { seen: text('«Otro»'), answer: text('Haz lo otro.') },
        ],
      },
    ],
    ...more,
  };
}

/** An invented guide with every section, so the tests do not depend on what is written. */
export const TEST_PAGES: readonly GuidePage[] = [
  page('poner-en-marcha', 'Poner en marcha la clínica', 'Primeros pasos', { kind: 'recorrido' }),
  page('usuarios', 'Usuarios y roles', 'Configuración'),
  page('bloqueos', 'Horarios, festivos y bloqueos', 'Configuración'),
  page('buscar-paciente', 'Buscar un paciente', 'Pacientes'),
  page('alta', 'Dar de alta un paciente', 'Pacientes'),
  page('alergias', 'Antecedentes y alergias', 'Pacientes'),
  page('documentos', 'Documentos y radiografías', 'Pacientes'),
  page('baja', 'Dar de baja y reactivar', 'Pacientes'),
  page('dar-una-cita', 'Dar una cita y buscar un hueco', 'Agenda'),
  page('cancelar', 'Mover, cancelar y cambiar el estado de una cita', 'Agenda'),
  page('crear-clinica', 'Dar de alta una clínica', 'Plataforma'),
];

const IDS: Record<string, string> = {
  'Primeros pasos': 'primeros-pasos',
  Configuración: 'configuracion',
  Pacientes: 'pacientes',
  Agenda: 'agenda',
  Plataforma: 'plataforma',
};

/** What the search knows of each page besides its title. */
const WORDS: Record<string, string[]> = {
  bloqueos: ['vacaciones', 'puente'],
  cancelar: ['anular', 'aplazar'],
};

export function testGuide(changes: Partial<Guide> = {}): Guide {
  const sections = Object.entries(IDS).map(([title, id]): GuideSection => ({
    title,
    id,
    pages: TEST_PAGES.filter(({ section }) => section === title),
  }));
  return {
    sections,
    pages: Object.fromEntries(TEST_PAGES.map((each) => [each.slug, () => Promise.resolve(each)])),
    loadSearch: () =>
      Promise.resolve(
        TEST_PAGES.map(({ slug, title }) => ({
          slug,
          words: WORDS[slug] ?? [],
          headings: ['Pasos'],
          text: [`Para ${title.toLowerCase()}.`, 'Después, pulsa el botón.'],
        })),
      ),
    ...changes,
  };
}
