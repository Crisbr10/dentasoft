import { randomBytes, randomInt } from 'node:crypto';

import { Account } from './keycloak.ts';

/** Everything here is invented for one attempt: no real person, clinic or tax number. */

/** A different text for each attempt, so a retry never meets what the first attempt created. */
export function attemptId(): string {
  return randomBytes(4).toString('hex');
}

/** A password the realm accepts: twelve characters or more, and not the email. */
export function inventedPassword(): string {
  return `Prueba-${randomBytes(12).toString('hex')}`;
}

/** An account in a reserved domain (RFC 6761): no email can leave Mailpit, and none would arrive. */
export function inventedAccount(role: string, attempt: string): Account {
  return {
    email: `${role}-${attempt}@clinica-e2e.test`,
    password: inventedPassword(),
    authenticator: null,
  };
}

/** A well-formed Spanish NIF: eight random digits and the control letter they give. */
export function inventedTaxId(): string {
  const digits = randomInt(0, 100_000_000);
  return `${String(digits).padStart(8, '0')}${'TRWAGMYFPDXBNJZSQVHLCKE'.charAt(digits % 23)}`;
}
