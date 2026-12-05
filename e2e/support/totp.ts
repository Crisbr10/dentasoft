import { createHmac } from 'node:crypto';

import { expect } from '@playwright/test';

// The OTP policy of the realm (infra/keycloak/realm-dentasoft.json): TOTP, SHA-1, 6 digits, 30 s.
const PERIOD_SECONDS = 30;
const DIGITS = 6;
const BASE32 = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';

/** Decodes the secret as an authenticator app reads it: spaces, case and padding do not matter. */
export function base32Decode(text: string): Buffer {
  const bytes: number[] = [];
  let buffer = 0;
  let bits = 0;
  for (const character of text.replace(/[\s=]/g, '').toUpperCase()) {
    const value = BASE32.indexOf(character);
    if (value < 0) {
      throw new Error('The secret is not Base32.');
    }
    buffer = (buffer << 5) | value;
    bits += 5;
    if (bits >= 8) {
      bits -= 8;
      bytes.push((buffer >> bits) & 0xff);
    }
  }
  return Buffer.from(bytes);
}

/** The period a moment belongs to: the counter of RFC 6238. */
export function periodOf(milliseconds: number): number {
  return Math.floor(milliseconds / 1000 / PERIOD_SECONDS);
}

/** The code of one period (RFC 4226 with the counter of RFC 6238). */
export function codeOf(secret: Buffer, period: number): string {
  const counter = Buffer.alloc(8);
  counter.writeBigUInt64BE(BigInt(period));
  const digest = createHmac('sha1', secret).update(counter).digest();
  const offset = digest.readUInt8(digest.length - 1) & 0x0f;
  const binary = digest.readUInt32BE(offset) & 0x7fffffff;
  return String(binary % 10 ** DIGITS).padStart(DIGITS, '0');
}

/**
 * The authenticator app of one invented user.
 *
 * Keycloak rejects a code it has already accepted, so a secret gives one code per period: asking
 * for another one waits until the next period has started. It waits for that condition (the clock
 * reaching a later period), never for a fixed time.
 */
export class Authenticator {
  /** The Base32 secret, as Keycloak showed it. */
  readonly secret: string;
  readonly #key: Buffer;
  readonly #now: () => number;
  #lastPeriod: number;

  /**
   * @param secret the Base32 secret Keycloak shows when the user configures the OTP
   * @param lastPeriod the period of the last code this secret gave, when another run already used it
   * @param now the clock; only the helper's own tests replace it
   */
  constructor(secret: string, lastPeriod = -1, now: () => number = Date.now) {
    this.secret = secret;
    this.#key = base32Decode(secret);
    this.#lastPeriod = lastPeriod;
    this.#now = now;
  }

  /** The period of the last code given, to continue from it in a later run. */
  get lastPeriod(): number {
    return this.#lastPeriod;
  }

  /** A code Keycloak has not seen from this secret yet. */
  async code(): Promise<string> {
    // The clock is read once per attempt: the period that passes the check is the one of the code.
    let period = this.#lastPeriod;
    await expect
      .poll(() => (period = periodOf(this.#now())), {
        message: 'a TOTP period this secret has not used yet',
        intervals: [250],
        timeout: (PERIOD_SECONDS + 5) * 1000,
      })
      .toBeGreaterThan(this.#lastPeriod);
    this.#lastPeriod = period;
    return codeOf(this.#key, this.#lastPeriod);
  }
}
