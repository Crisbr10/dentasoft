import { expect, test } from '@playwright/test';

import { Authenticator, base32Decode, codeOf, periodOf } from './totp.ts';

// The test vectors of RFC 6238 (appendix B, SHA-1) use this ASCII text as the shared value. It is
// encoded here, as Keycloak would show it, instead of being written down in Base32.
const RFC_TEXT = '12345678901234567890';
const RFC_SECRET = base32Encode(Buffer.from(RFC_TEXT, 'ascii'));

/** RFC 4648, without padding. Only these tests need to encode. */
function base32Encode(bytes: Buffer): string {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
  const bits = [...bytes].map((byte) => byte.toString(2).padStart(8, '0')).join('');
  const groups = bits.match(/.{1,5}/g) ?? [];
  return groups.map((group) => alphabet.charAt(parseInt(group.padEnd(5, '0'), 2))).join('');
}

test('decodes a Base32 secret whatever its spaces, case and padding', () => {
  // The examples of RFC 4648 (section 10).
  expect(base32Decode('MZXW6===').toString('ascii')).toBe('foo');
  expect(base32Decode('MZXW6YTBOI======').toString('ascii')).toBe('foobar');
  expect(base32Decode('mzxw 6ytb oi').toString('ascii')).toBe('foobar');
  expect(base32Decode(RFC_SECRET).toString('ascii')).toBe(RFC_TEXT);
  expect(() => base32Decode('not-base32!')).toThrow('The secret is not Base32.');
});

test('gives the codes of RFC 6238, cut to the six digits of the realm', () => {
  const secret = base32Decode(RFC_SECRET);
  // The RFC lists eight digits: 94287082, 07081804, 89005924 and 69279037.
  expect(codeOf(secret, periodOf(59_000))).toBe('287082');
  expect(codeOf(secret, periodOf(1_111_111_109_000))).toBe('081804');
  expect(codeOf(secret, periodOf(1_234_567_890_000))).toBe('005924');
  expect(codeOf(secret, periodOf(2_000_000_000_000))).toBe('279037');
});

test('waits for the next period before it gives a second code of the same secret', async () => {
  // A clock that moves ten seconds every time it is read: 39 s, 49 s and 59 s are one period.
  let clock = 29_000;
  const reads: number[] = [];
  const now = () => {
    clock += 10_000;
    reads.push(clock);
    return clock;
  };
  const authenticator = new Authenticator(RFC_SECRET, -1, now);

  const first = await authenticator.code();
  const second = await authenticator.code();

  expect(first).toBe('287082');
  expect(second).toBe(codeOf(base32Decode(RFC_SECRET), periodOf(69_000)));
  expect(second).not.toBe(first);
  // The second code was not given at 49 s or 59 s, still inside the period of the first one.
  expect(reads).toEqual([39_000, 49_000, 59_000, 69_000]);
  expect(authenticator.lastPeriod).toBe(periodOf(69_000));
});

test('continues after the period another run already used', async () => {
  const authenticator = new Authenticator(RFC_SECRET, periodOf(59_000), () => 89_000);

  expect(await authenticator.code()).toBe(codeOf(base32Decode(RFC_SECRET), periodOf(89_000)));
});
