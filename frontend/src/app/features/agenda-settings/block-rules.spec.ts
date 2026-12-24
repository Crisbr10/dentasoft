import { managesAllBlocks, managesBlock } from './block-rules';

const MINE = { scope: 'PRACTITIONER', practitionerRoleId: 'p-1' } as const;
const THEIRS = { scope: 'PRACTITIONER', practitionerRoleId: 'p-2' } as const;
const ROOM = { scope: 'ROOM', locationId: 'l-1' } as const;
const CLINIC = { scope: 'CLINIC' } as const;

describe('block rules', () => {
  it.each(['ADMIN_CLINICA', 'RECEPCION'] as const)('lets %s manage every block', (role) => {
    expect(managesAllBlocks([role])).toBe(true);
    for (const block of [MINE, THEIRS, ROOM, CLINIC]) {
      expect(managesBlock([role], null, block)).toBe(true);
    }
  });

  it.each(['ODONTOLOGO', 'HIGIENISTA'] as const)('lets %s manage only their own', (role) => {
    expect(managesAllBlocks([role])).toBe(false);
    expect(managesBlock([role], 'p-1', MINE)).toBe(true);
    for (const block of [THEIRS, ROOM, CLINIC]) {
      expect(managesBlock([role], 'p-1', block)).toBe(false);
    }
    expect(managesBlock([role], null, MINE)).toBe(false);
  });
});
