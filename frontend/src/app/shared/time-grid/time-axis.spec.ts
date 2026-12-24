import { TimeAxis, clockOf, clockText } from './time-axis';
import { repeatedHours, skippedHours, zonedDay, dateIn } from './zoned-day';

const MADRID = 'Europe/Madrid';
const at = (iso: string) => Date.parse(iso);
const HOUR = 3_600_000;

/** The clock goes forward at 02:00 on 28 March 2027 and back at 03:00 on 31 October 2027. */
const MARCH = zonedDay('2027-03-28', MADRID);
const OCTOBER = zonedDay('2027-10-31', MADRID);
const SATURDAY = zonedDay('2027-10-30', MADRID);
const PLAIN = zonedDay('2027-01-12', MADRID);

describe('zonedDay', () => {
  it('is the day of the clinic, whatever the zone of the browser', () => {
    expect(PLAIN.start).toBe(at('2027-01-11T23:00:00Z'));
    expect(PLAIN.end).toBe(at('2027-01-12T23:00:00Z'));
    expect(zonedDay('2027-01-12', 'Atlantic/Canary').start).toBe(at('2027-01-12T00:00:00Z'));
    expect(zonedDay('2027-01-12', 'America/New_York').start).toBe(at('2027-01-12T05:00:00Z'));
    expect(zonedDay('2027-01-12', 'Asia/Kolkata').start).toBe(at('2027-01-11T18:30:00Z'));
  });

  it('lasts 23 hours in March and skips from 02:00 to 03:00', () => {
    expect(MARCH.end - MARCH.start).toBe(23 * HOUR);
    expect(MARCH.change).toBe(at('2027-03-28T01:00:00Z'));
    expect(skippedHours(MARCH)).toEqual({ from: 120, to: 180 });
    expect(repeatedHours(MARCH)).toBeNull();
  });

  it('lasts 25 hours in October and repeats from 02:00 to 03:00', () => {
    expect(OCTOBER.end - OCTOBER.start).toBe(25 * HOUR);
    expect(OCTOBER.change).toBe(at('2027-10-31T01:00:00Z'));
    expect(repeatedHours(OCTOBER)).toEqual({ from: 120, to: 180 });
    expect(skippedHours(OCTOBER)).toBeNull();
  });

  it('changes an hour earlier in the Canary Islands', () => {
    expect(skippedHours(zonedDay('2027-03-28', 'Atlantic/Canary'))).toEqual({ from: 60, to: 120 });
    expect(repeatedHours(zonedDay('2027-10-31', 'Atlantic/Canary'))).toEqual({ from: 60, to: 120 });
  });

  it('starts at 01:00 when the clock skips midnight', () => {
    const beirut = zonedDay('2025-03-30', 'Asia/Beirut');
    expect(beirut.start).toBe(at('2025-03-29T22:00:00Z'));
    expect(skippedHours(beirut)).toEqual({ from: 0, to: 60 });
    expect(new TimeAxis([beirut]).instantAt(beirut, 600)).toBe(at('2025-03-30T07:00:00Z'));
    expect(new TimeAxis([beirut]).instantAt(beirut, 0)).toBe(beirut.start);
  });

  it('keeps in its day the hour before midnight that comes twice', () => {
    const beirut = zonedDay('2025-10-25', 'Asia/Beirut');
    expect(beirut.end - beirut.start).toBe(25 * HOUR);
    expect(repeatedHours(beirut)).toEqual({ from: 1380, to: 1440 });
    expect(zonedDay('2025-10-26', 'Asia/Beirut').start).toBe(beirut.end);
  });

  it('refuses a text that is not a day', () => {
    expect(() => zonedDay('12/01/2027', MADRID)).toThrow();
  });
});

describe('TimeAxis', () => {
  it('is the clock on a day without changes', () => {
    const axis = new TimeAxis([PLAIN]);
    expect(axis.length).toBe(1440);
    expect(axis.positionOf(PLAIN, at('2027-01-12T08:30:00Z'))).toBe(570);
    expect(axis.instantAt(PLAIN, 570)).toBe(at('2027-01-12T08:30:00Z'));
    expect(axis.instantAt(PLAIN, 1440)).toBe(PLAIN.end);
    expect(axis.missingIn(PLAIN)).toBeNull();
  });

  it('cuts at the edges of the day what begins before or ends after it', () => {
    const axis = new TimeAxis([PLAIN]);
    expect(axis.positionOf(PLAIN, PLAIN.start - HOUR)).toBe(0);
    expect(axis.positionOf(PLAIN, PLAIN.end + HOUR, 'end')).toBe(1440);
  });

  it('leaves the skipped hour empty in March and keeps the right time around it', () => {
    const axis = new TimeAxis([MARCH]);
    expect(axis.positionOf(MARCH, at('2027-03-28T00:30:00Z'))).toBe(90);
    expect(axis.positionOf(MARCH, at('2027-03-28T01:00:00Z'))).toBe(180);
    expect(axis.positionOf(MARCH, at('2027-03-28T07:00:00Z'))).toBe(540);
    expect(axis.instantAt(MARCH, 540)).toBe(at('2027-03-28T07:00:00Z'));
    // 02:30 does not exist: the first time after it is 03:00.
    expect(axis.instantAt(MARCH, 150)).toBe(at('2027-03-28T01:00:00Z'));
    expect(axis.missingIn(MARCH)).toEqual({ from: 120, to: 180 });
  });

  it('shows the repeated hour of October twice, each at its own instant', () => {
    const axis = new TimeAxis([OCTOBER]);
    const first = at('2027-10-31T00:30:00Z');
    const second = at('2027-10-31T01:30:00Z');
    expect(axis.length).toBe(1500);
    expect(axis.positionOf(OCTOBER, first)).toBe(150);
    expect(axis.positionOf(OCTOBER, second)).toBe(210);
    expect(axis.instantAt(OCTOBER, 150)).toBe(first);
    expect(axis.instantAt(OCTOBER, 210)).toBe(second);
    expect(axis.clockAt(150)).toEqual({ minutes: 150, pass: 1 });
    expect(axis.clockAt(210)).toEqual({ minutes: 150, pass: 2 });
    expect(clockOf(OCTOBER, first)).toEqual({ minutes: 150, pass: 1 });
    expect(clockOf(OCTOBER, second)).toEqual({ minutes: 150, pass: 2 });
    // The rest of the day: 09:00 is an hour lower, and is still 09:00.
    expect(axis.positionOf(OCTOBER, at('2027-10-31T08:00:00Z'))).toBe(600);
    expect(axis.clockAt(600)).toEqual({ minutes: 540, pass: null });
    expect(axis.positionOfWall(540)).toBe(600);
  });

  it('lines up the days of a week with a clock change', () => {
    const axis = new TimeAxis([SATURDAY, OCTOBER]);
    expect(axis.positionOf(SATURDAY, at('2027-10-30T07:00:00Z'))).toBe(600);
    expect(axis.positionOf(OCTOBER, at('2027-10-31T08:00:00Z'))).toBe(600);
    // Saturday has no second 02:00.
    expect(axis.missingIn(SATURDAY)).toEqual({ from: 180, to: 240 });
    expect(axis.missingIn(OCTOBER)).toBeNull();
    expect(axis.instantAt(SATURDAY, 200)).toBe(at('2027-10-30T01:00:00Z'));
    const three = at('2027-10-30T01:00:00Z');
    expect(axis.positionOf(SATURDAY, three, 'end')).toBe(180);
    expect(axis.positionOf(SATURDAY, three)).toBe(240);
  });

  it.each([
    ['March', MARCH],
    ['October', OCTOBER],
    ['a day without changes', PLAIN],
  ])('gives back every instant of %s', (_name, day) => {
    const axis = new TimeAxis([day]);
    for (let instant = day.start; instant < day.end; instant += 5 * 60_000) {
      expect(axis.instantAt(day, axis.positionOf(day, instant))).toBe(instant);
    }
  });
});

describe('clockText', () => {
  it('is always HH:mm, and 24:00 at the end of the day', () => {
    expect([0, 545, 1439, 1440].map(clockText)).toEqual(['00:00', '09:05', '23:59', '24:00']);
  });
});

describe('dateIn', () => {
  it('is the day of the zone, also around midnight and the clock changes', () => {
    const at = (instant: string) => dateIn(Date.parse(instant), 'Europe/Madrid');

    expect(at('2027-01-11T22:59:59.999Z')).toBe('2027-01-11');
    expect(at('2027-01-11T23:00:00Z')).toBe('2027-01-12');
    expect(at('2027-03-28T21:59:59Z')).toBe('2027-03-28');
    expect(at('2027-03-28T22:00:00Z')).toBe('2027-03-29');
    expect(at('2027-10-31T22:59:59Z')).toBe('2027-10-31');
    expect(dateIn(Date.parse('2027-01-12T02:00:00Z'), 'America/New_York')).toBe('2027-01-11');
  });
});
