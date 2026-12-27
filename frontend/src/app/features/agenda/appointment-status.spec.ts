import { AppointmentSummary } from '../../api/models/appointment-summary';
import { AppointmentStatus } from './agenda-grid';
import { nextStatuses } from './appointment-status';

const MADRID = 'Europe/Madrid';
const START = Date.parse('2027-01-12T08:00:00Z');

function next(status: AppointmentStatus, now = START, startsAt = START) {
  const appointment: AppointmentSummary = { status, startsAt: new Date(startsAt).toISOString() };
  return nextStatuses(appointment, now, MADRID);
}

describe('nextStatuses', () => {
  // The table of `AppointmentTransitions` in the backend (ADR 0038).
  it.each<[AppointmentStatus, AppointmentStatus[]]>([
    ['SCHEDULED', ['CONFIRMED', 'ARRIVED', 'NO_SHOW', 'CANCELLED']],
    ['CONFIRMED', ['ARRIVED', 'NO_SHOW', 'CANCELLED']],
    ['ARRIVED', ['IN_PROGRESS', 'CANCELLED']],
    ['IN_PROGRESS', ['FULFILLED']],
    ['FULFILLED', []],
    ['NO_SHOW', ['ARRIVED']],
    ['CANCELLED', []],
  ])('from %s it goes to %j', (from, to) => {
    expect(next(from)).toEqual(to);
  });

  it('is missed only from the instant it starts', () => {
    expect(next('SCHEDULED', START - 1)).not.toContain('NO_SHOW');
    expect(next('CONFIRMED', START - 1)).toEqual(['ARRIVED', 'CANCELLED']);
    expect(next('CONFIRMED', START)).toContain('NO_SHOW');
  });

  it('comes back from missed only on its day, which is a day of the clinic', () => {
    // 23:30 in Madrid is still the same day; half an hour later it is not, though it is in UTC.
    expect(next('NO_SHOW', Date.parse('2027-01-12T22:30:00Z'))).toEqual(['ARRIVED']);
    expect(next('NO_SHOW', Date.parse('2027-01-12T23:00:00Z'))).toEqual([]);
    // 00:30 of the 13th in Madrid.
    const night = Date.parse('2027-01-12T23:30:00Z');
    expect(next('NO_SHOW', Date.parse('2027-01-13T08:00:00Z'), night)).toEqual(['ARRIVED']);
  });
});
