import { instantAt } from '../agenda/clinic-times';
import { blockPeriod, intervalOf, listPeriod } from './block-times';

const MADRID = 'Europe/Madrid';
const HOUR = 3_600_000;

const wholeDays = (startsOn: string, endsOn: string) =>
  intervalOf({ allDay: true, startsOn, endsOn, startTime: '', endTime: '' }, MADRID)!;
const hours = ({ startsAt, endsAt }: { startsAt: string; endsAt: string }) =>
  (Date.parse(endsAt) - Date.parse(startsAt)) / HOUR;

describe('block times', () => {
  it('blocks a whole day from midnight to midnight of the clinic', () => {
    expect(wholeDays('2027-01-06', '2027-01-06')).toEqual({
      startsAt: '2027-01-05T23:00:00.000Z',
      endsAt: '2027-01-06T23:00:00.000Z',
    });
  });

  it('blocks 23 hours on the day the clock goes forward', () => {
    const day = wholeDays('2027-03-28', '2027-03-28');
    expect(day).toEqual({
      startsAt: '2027-03-27T23:00:00.000Z',
      endsAt: '2027-03-28T22:00:00.000Z',
    });
    expect(hours(day)).toBe(23);
  });

  it('blocks 25 hours on the day the clock goes back', () => {
    const day = wholeDays('2027-10-31', '2027-10-31');
    expect(day).toEqual({
      startsAt: '2027-10-30T22:00:00.000Z',
      endsAt: '2027-10-31T23:00:00.000Z',
    });
    expect(hours(day)).toBe(25);
  });

  it('includes the last day of several, also across a clock change', () => {
    expect(hours(wholeDays('2027-03-27', '2027-03-29'))).toBe(71);
    expect(hours(wholeDays('2027-10-30', '2027-11-01'))).toBe(73);
  });

  it.each([
    ['2027-01-06', '2027-01-06'],
    ['2027-03-28', '2027-03-28'],
    ['2027-10-31', '2027-10-31'],
    ['2027-12-24', '2028-01-06'],
  ])('reads whole days from %s to %s back as such', (startsOn, endsOn) => {
    const { startsAt, endsAt } = wholeDays(startsOn, endsOn);
    expect(blockPeriod(startsAt, endsAt, MADRID)).toMatchObject({
      allDay: true,
      startsOn,
      endsOn,
    });
  });

  it('uses the zone of the clinic, not Madrid', () => {
    const day = intervalOf(
      { allDay: true, startsOn: '2027-01-06', endsOn: '2027-01-06', startTime: '', endTime: '' },
      'Atlantic/Canary',
    );
    expect(day?.startsAt).toBe('2027-01-06T00:00:00.000Z');
  });

  it('blocks some hours, and reads them back', () => {
    const values = {
      allDay: false,
      startsOn: '2027-07-01',
      endsOn: '2027-07-02',
      startTime: '16:00',
      endTime: '10:30',
    };
    const interval = intervalOf(values, MADRID)!;
    expect(interval).toEqual({
      startsAt: '2027-07-01T14:00:00.000Z',
      endsAt: '2027-07-02T08:30:00.000Z',
    });
    expect(blockPeriod(interval.startsAt, interval.endsAt, MADRID)).toEqual(values);
  });

  it('does not take almost a whole day for one', () => {
    expect(blockPeriod('2027-01-05T23:00:00Z', '2027-01-06T22:00:00Z', MADRID)).toMatchObject({
      allDay: false,
      startTime: '00:00',
      endTime: '23:00',
    });
  });

  it('finds no instant for an hour the clock skips', () => {
    expect(instantAt('2027-03-28', '02:30', MADRID, 'start')).toBeNull();
    expect(instantAt('2027-03-28', '03:00', MADRID, 'start')).toBe(
      Date.parse('2027-03-28T01:00:00Z'),
    );
  });

  it('covers both passes of a repeated hour', () => {
    expect(instantAt('2027-10-31', '02:15', MADRID, 'start')).toBe(
      Date.parse('2027-10-31T00:15:00Z'),
    );
    expect(instantAt('2027-10-31', '02:45', MADRID, 'end')).toBe(
      Date.parse('2027-10-31T01:45:00Z'),
    );
    // The hour before it, and the first one after it, are only there once.
    expect(instantAt('2027-10-31', '02:00', MADRID, 'end')).toBe(
      Date.parse('2027-10-31T00:00:00Z'),
    );
    expect(instantAt('2027-10-31', '03:00', MADRID, 'end')).toBe(
      Date.parse('2027-10-31T02:00:00Z'),
    );
  });

  it('lists the 365 days from one, within the 366 days the backend accepts', () => {
    const { from, to, lastDay } = listPeriod('2027-10-31', MADRID);
    expect(from).toBe('2027-10-30T22:00:00.000Z');
    expect(lastDay).toBe('2028-10-29');
    expect((Date.parse(to) - Date.parse(from)) / HOUR).toBeLessThanOrEqual(366 * 24);
  });
});
