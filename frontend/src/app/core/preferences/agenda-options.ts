import { Effective } from '../../api/models/effective';

/** A view of the agenda, as the backend names it (AgendaView). Their names are in `agenda.views`. */
export type AgendaView = NonNullable<Effective['agendaView']>;

/** One day by practitioner, one day by room, and one practitioner's week. */
export const AGENDA_VIEWS: readonly AgendaView[] = ['DAY', 'DAY_ROOM', 'WEEK'];

/** What the colours of the agenda follow (AgendaColorBy). Their names are in `agenda.colorBy`. */
export type AgendaColorBy = NonNullable<Effective['agendaColorBy']>;

export const AGENDA_COLORS_BY: readonly AgendaColorBy[] = ['PRACTITIONER', 'STATUS'];
