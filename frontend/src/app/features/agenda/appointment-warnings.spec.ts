import { AgendaBlock } from '../../api/models/agenda-block';
import { ScheduleSlot } from '../../api/models/schedule-slot';
import { AgendaRules, AppointmentPlace, warningsOf } from './appointment-warnings';

const P1 = 'p1';
const ROOM = 'g1';

// 12 January 2027 is a Tuesday; Madrid is one hour ahead of UTC.
function place(start: string, end: string, more: Partial<AppointmentPlace> = {}): AppointmentPlace {
  return {
    start: Date.parse(start),
    end: Date.parse(end),
    practitionerRoleId: P1,
    locationId: null,
    ...more,
  };
}

const MORNING: ScheduleSlot = {
  practitionerRoleId: P1,
  dayOfWeek: 'TUESDAY',
  startTime: '09:00:00',
  endTime: '12:00:00',
  validFrom: '2027-01-01',
  // As the backend sends it, whatever the generated type says.
  validTo: null as unknown as undefined,
};

function rules(more: Partial<AgendaRules> = {}): AgendaRules {
  return {
    timeZone: 'Europe/Madrid',
    now: Date.parse('2027-01-01T00:00:00Z'),
    openingHours: [{ dayOfWeek: 'TUESDAY', openingTime: '09:00:00', closingTime: '20:00:00' }],
    schedules: [MORNING],
    blocks: [],
    ...more,
  };
}

describe('warningsOf', () => {
  const ORDINARY = place('2027-01-12T08:00:00Z', '2027-01-12T08:30:00Z');

  it('says nothing about a time inside both schedules', () => {
    expect(warningsOf(ORDINARY, rules())).toEqual([]);
    // Up to the last minute.
    expect(warningsOf(place('2027-01-12T10:30:00Z', '2027-01-12T11:00:00Z'), rules())).toEqual([]);
  });

  it('warns when it starts in the past, before anything else', () => {
    const at = (now: string) => warningsOf(ORDINARY, rules({ now: Date.parse(now) }));
    expect(at('2027-01-12T08:01:00Z')).toEqual([{ kind: 'past' }]);
    // The minute on the clock is not past yet: a patient who walks in is given it.
    expect(at('2027-01-12T08:00:59Z')).toEqual([]);

    const closed = rules({ now: Date.parse('2027-02-01T00:00:00Z'), openingHours: [] });
    expect(warningsOf(ORDINARY, closed)).toEqual([{ kind: 'past' }, { kind: 'closed' }]);
  });

  it('warns when it ends after the practitioner leaves', () => {
    expect(warningsOf(place('2027-01-12T10:45:00Z', '2027-01-12T11:15:00Z'), rules())).toEqual([
      { kind: 'notWorking' },
    ]);
  });

  it('warns when the clinic is closed', () => {
    // Wednesday.
    expect(warningsOf(place('2027-01-13T08:00:00Z', '2027-01-13T08:30:00Z'), rules())).toEqual([
      { kind: 'closed' },
      { kind: 'notWorking' },
    ]);
  });

  it('takes two slots that meet as one, and not two with a gap', () => {
    const across = place('2027-01-12T10:45:00Z', '2027-01-12T11:15:00Z');
    const next = (startTime: string) =>
      rules({ schedules: [{ ...MORNING, startTime, endTime: '14:00:00' }, MORNING] });
    expect(warningsOf(across, next('12:00:00'))).toEqual([]);
    expect(warningsOf(across, next('12:05:00'))).toEqual([{ kind: 'notWorking' }]);
  });

  it('only counts the schedule valid that day, and of that practitioner', () => {
    const with_ = (more: Partial<ScheduleSlot>) => rules({ schedules: [{ ...MORNING, ...more }] });
    expect(warningsOf(ORDINARY, with_({ validTo: '2027-01-12' }))).toEqual([]);
    expect(warningsOf(ORDINARY, with_({ validTo: '2027-01-11' }))).toEqual([
      { kind: 'notWorking' },
    ]);
    expect(warningsOf(ORDINARY, with_({ validFrom: '2027-01-13' }))).toEqual([
      { kind: 'notWorking' },
    ]);
    expect(warningsOf(ORDINARY, with_({ practitionerRoleId: 'p2' }))).toEqual([
      { kind: 'notWorking' },
    ]);
  });

  it('warns about the blocks that take it, and only about those', () => {
    const block = (more: Partial<AgendaBlock>): AgendaBlock => ({
      scope: 'CLINIC',
      reason: 'HOLIDAY',
      startsAt: '2027-01-11T23:00:00Z',
      endsAt: '2027-01-12T23:00:00Z',
      ...more,
    });
    const blocks = [
      block({}),
      block({ scope: 'PRACTITIONER', reason: 'VACATION', practitionerRoleId: P1 }),
      block({ scope: 'PRACTITIONER', reason: 'VACATION', practitionerRoleId: 'p2' }),
      block({ scope: 'ROOM', reason: 'OTHER', locationId: ROOM }),
      // Ends just when the appointment starts.
      block({ reason: 'TRAINING', endsAt: '2027-01-12T08:00:00Z' }),
    ];
    const clinic = { kind: 'block', scope: 'CLINIC', reason: 'HOLIDAY' };
    const practitioner = { kind: 'block', scope: 'PRACTITIONER', reason: 'VACATION' };

    expect(warningsOf(ORDINARY, rules({ blocks }))).toEqual([clinic, practitioner]);
    expect(warningsOf({ ...ORDINARY, locationId: ROOM }, rules({ blocks }))).toEqual([
      clinic,
      practitioner,
      { kind: 'block', scope: 'ROOM', reason: 'OTHER' },
    ]);
  });

  it('warns when it goes on after midnight', () => {
    const allDay = rules({
      openingHours: [{ dayOfWeek: 'TUESDAY', openingTime: '00:00', closingTime: '23:59' }],
      schedules: [{ ...MORNING, startTime: '00:00', endTime: '23:59' }],
    });
    expect(warningsOf(place('2027-01-12T22:30:00Z', '2027-01-12T23:30:00Z'), allDay)).toEqual([
      { kind: 'closed' },
      { kind: 'notWorking' },
    ]);
  });

  it('follows the clock of the clinic after it goes forward', () => {
    // Sunday 28 March 2027: 09:00 in Madrid is already 07:00 UTC.
    const sunday = rules({
      openingHours: [{ dayOfWeek: 'SUNDAY', openingTime: '09:00', closingTime: '10:00' }],
      schedules: [{ ...MORNING, dayOfWeek: 'SUNDAY', endTime: '10:00' }],
    });
    expect(warningsOf(place('2027-03-28T07:00:00Z', '2027-03-28T08:00:00Z'), sunday)).toEqual([]);
    expect(warningsOf(place('2027-03-28T08:00:00Z', '2027-03-28T09:00:00Z'), sunday)).toEqual([
      { kind: 'closed' },
      { kind: 'notWorking' },
    ]);
  });
});
