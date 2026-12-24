import { RequestKeys } from './request-keys';

describe('RequestKeys', () => {
  it('repeats the key of the same content, and gives another to a change', () => {
    const keys = new RequestKeys();
    const first = keys.keyOf({ patientId: 'a', reason: 'x' });

    expect(first).toMatch(/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/);
    expect(keys.keyOf({ patientId: 'a', reason: 'x' })).toBe(first);
    expect(keys.keyOf({ patientId: 'a', reason: 'y' })).not.toBe(first);
  });

  it('goes back to the first key with the first content', () => {
    const keys = new RequestKeys();
    const first = keys.keyOf({ reason: 'x' });
    keys.keyOf({ reason: 'y' });

    expect(keys.keyOf({ reason: 'x' })).toBe(first);
  });

  it('never shares a key between two forms', () => {
    expect(new RequestKeys().keyOf({})).not.toBe(new RequestKeys().keyOf({}));
  });
});
