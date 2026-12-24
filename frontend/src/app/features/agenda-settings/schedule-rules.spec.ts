import { FormControl, FormGroup } from '@angular/forms';

import { expired, managesSchedule, openingOn, scheduleTimes } from './schedule-rules';

describe('schedule rules', () => {
  it('lets the administrator change every schedule, and a practitioner only their own', () => {
    expect(managesSchedule(['ADMIN_CLINICA'], null, 'p-1')).toBe(true);
    expect(managesSchedule(['ODONTOLOGO'], 'p-1', 'p-1')).toBe(true);
    expect(managesSchedule(['HIGIENISTA'], 'p-1', 'p-1')).toBe(true);
    expect(managesSchedule(['ODONTOLOGO'], 'p-1', 'p-2')).toBe(false);
    expect(managesSchedule(['ODONTOLOGO'], null, 'p-1')).toBe(false);
  });

  it('lets reception change none, unless another of their roles does', () => {
    expect(managesSchedule(['RECEPCION'], null, 'p-1')).toBe(false);
    expect(managesSchedule(['HIGIENISTA', 'RECEPCION'], 'p-1', 'p-1')).toBe(true);
    expect(managesSchedule(['HIGIENISTA', 'RECEPCION'], 'p-1', 'p-2')).toBe(false);
  });

  it('changes nothing without a practitioner', () => {
    expect(managesSchedule(['ADMIN_CLINICA'], null, null)).toBe(false);
  });

  it.each([
    ['09:00', '14:00', null],
    ['09:00', '09:00', { endsBeforeStart: true }],
    ['14:00', '09:00', { endsBeforeStart: true }],
    ['', '09:00', null],
  ])('checks a slot from %s to %s', (startTime, endTime, expected) => {
    const slot = new FormGroup({
      startTime: new FormControl(startTime),
      endTime: new FormControl(endTime),
    });
    expect(scheduleTimes(slot)).toEqual(expected);
  });

  it('is over only after its last day', () => {
    expect(expired({ validTo: '2027-01-11' }, '2027-01-12')).toBe(true);
    expect(expired({ validTo: '2027-01-12' }, '2027-01-12')).toBe(false);
    expect(expired({ validTo: null as unknown as undefined }, '2027-01-12')).toBe(false);
  });

  it('gives the opening hours of a day in order', () => {
    const hours = [
      { dayOfWeek: 'MONDAY', openingTime: '16:00:00', closingTime: '20:00:00' },
      { dayOfWeek: 'TUESDAY', openingTime: '10:00:00', closingTime: '12:00:00' },
      { dayOfWeek: 'MONDAY', openingTime: '09:00:00', closingTime: '14:00:00' },
    ] as const;
    expect(openingOn(hours, 'MONDAY')).toEqual([
      { opening: '09:00', closing: '14:00' },
      { opening: '16:00', closing: '20:00' },
    ]);
    expect(openingOn(hours, 'SUNDAY')).toEqual([]);
  });
});
