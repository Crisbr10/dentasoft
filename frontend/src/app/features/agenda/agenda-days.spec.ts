import { addDays, daysOf, periodOf, periodText, shortDayText, stepFrom } from './agenda-days';

const MADRID = 'Europe/Madrid';

describe('agenda days', () => {
  it('shows one day, or the week from Monday to Sunday of any of its days', () => {
    expect(daysOf('DAY', '2027-01-12')).toEqual(['2027-01-12']);
    expect(daysOf('DAY_ROOM', '2027-01-12')).toEqual(['2027-01-12']);
    const week = [11, 12, 13, 14, 15, 16, 17].map((day) => `2027-01-${day}`);
    expect(daysOf('WEEK', '2027-01-11')).toEqual(week);
    expect(daysOf('WEEK', '2027-01-14')).toEqual(week);
    expect(daysOf('WEEK', '2027-01-17')).toEqual(week);
  });

  it('counts days across months, years and clock changes', () => {
    expect(addDays('2026-12-31', 1)).toBe('2027-01-01');
    expect(addDays('2027-03-01', -1)).toBe('2027-02-28');
    expect(addDays('2027-03-28', 1)).toBe('2027-03-29');
    expect(addDays('2027-10-31', 1)).toBe('2027-11-01');
  });

  it('goes a day or a week away', () => {
    expect(stepFrom('DAY', '2027-01-12', 1)).toBe('2027-01-13');
    expect(stepFrom('DAY_ROOM', '2027-01-12', -1)).toBe('2027-01-11');
    expect(stepFrom('WEEK', '2027-01-12', 1)).toBe('2027-01-19');
    expect(stepFrom('WEEK', '2027-01-12', -1)).toBe('2027-01-05');
  });

  it('asks for the days of the clinic, with their 23 and 25 hours', () => {
    expect(periodOf(['2027-01-12'], MADRID)).toEqual({
      from: '2027-01-11T23:00:00.000Z',
      to: '2027-01-12T23:00:00.000Z',
    });
    expect(periodOf(['2027-03-28'], MADRID)).toEqual({
      from: '2027-03-27T23:00:00.000Z',
      to: '2027-03-28T22:00:00.000Z',
    });
    expect(periodOf(daysOf('WEEK', '2027-10-31'), MADRID)).toEqual({
      from: '2027-10-24T22:00:00.000Z',
      to: '2027-10-31T23:00:00.000Z',
    });
  });

  it('writes them in Spanish', () => {
    expect(periodText(['2027-01-12'])).toBe('martes, 12 de enero de 2027');
    expect(periodText(daysOf('WEEK', '2027-01-12'))).toMatch(/^11\s?–\s?17 de enero de 2027$/);
    expect(shortDayText('2027-01-12')).toBe('mar, 12 ene');
  });
});
