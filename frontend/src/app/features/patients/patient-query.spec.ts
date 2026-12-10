import { classifyPatientQuery } from './patient-query';

describe('classifyPatientQuery', () => {
  it('asks for nothing when nothing is typed', () => {
    expect(classifyPatientQuery('')).toEqual({});
    expect(classifyPatientQuery('   ')).toEqual({});
  });

  describe('a DNI or NIE with the right letter', () => {
    it.each([
      ['12345678Z', '12345678Z'],
      ['12345678z', '12345678Z'],
      [' 1234-5678 z ', '12345678Z'],
      ['X1234567L', 'X1234567L'],
      ['y-1234567-x', 'Y1234567X'],
    ])('%j is a document, sent as %j', (text, nationalId) => {
      expect(classifyPatientQuery(text)).toEqual({ nationalId });
    });

    it('is a name when the letter is wrong, as no document matches it', () => {
      expect(classifyPatientQuery('12345678A')).toEqual({ name: '12345678A' });
    });

    it('is a name when it is a CIF: patients are people', () => {
      expect(classifyPatientQuery('B12345674')).toEqual({ name: 'B12345674' });
    });
  });

  describe('a Spanish telephone', () => {
    it.each([
      ['612345678', '612345678'],
      ['612 34 56 78', '612345678'],
      ['612-345-678', '612345678'],
      ['912.345.678', '912345678'],
      ['+34 612 345 678', '+34612345678'],
      ['+34612345678', '+34612345678'],
      ['0034 712 345 678', '0034712345678'],
      ['(+34) 812 345 678', '+34812345678'],
    ])('%j is a telephone, sent as %j', (text, phone) => {
      expect(classifyPatientQuery(text)).toEqual({ phone });
    });
  });

  describe('another number', () => {
    it.each([
      ['1', 1],
      ['42', 42],
      ['007', 7],
      // Eight digits: a DNI without its letter is not a document, so it is a record number.
      ['12345678', 12345678],
      // Nine digits that no Spanish telephone starts with.
      ['512345678', 512345678],
      // The prefix without + or 00 makes another number, as for the backend.
      ['34612345678', 34612345678],
      // Ten digits are too many for a telephone.
      ['6123456789', 6123456789],
      ['  13  ', 13],
    ])('%j is a record number, sent as %j', (text, recordNumber) => {
      expect(classifyPatientQuery(text)).toEqual({ recordNumber });
    });

    it.each(['0', '000', '99999999999999999999'])(
      '%j is a name, as no record has that number',
      (text) => {
        expect(classifyPatientQuery(text)).toEqual({ name: text });
      },
    );

    it('is a name when its digits are split, as a record number never is', () => {
      expect(classifyPatientQuery('12 34')).toEqual({ name: '12 34' });
    });
  });

  describe('the rest', () => {
    it.each([
      ['Ana', 'Ana'],
      ['  María  José ', 'María  José'],
      ['García 12', 'García 12'],
      // A prefix in front of a number no Spanish telephone starts with.
      ['+34 512 345 678', '+34 512 345 678'],
    ])('%j is searched by name, as %j', (text, name) => {
      expect(classifyPatientQuery(text)).toEqual({ name });
    });
  });
});
