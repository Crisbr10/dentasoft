import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

import { Authenticator } from './totp.ts';

// A volume of the stack (infra/compose.e2e.yml), so it outlives a retry and a later run against
// the same stack. `stack.sh down` removes it together with Keycloak's own data.
const DIRECTORY = process.env['E2E_STATE_DIR'] ?? '/var/lib/e2e';

interface StoredAuthenticator {
  readonly secret: string;
  readonly lastPeriod: number;
}

/**
 * The OTP of the platform administrator. Keycloak only shows its secret once, when it is
 * configured, and that user is the same in every run against one stack: without the secret a
 * second run, or the retry of a failed one, could not sign in.
 */
export const platformAuthenticator = {
  load(): Authenticator | null {
    const file = join(DIRECTORY, 'platform-authenticator.json');
    if (!existsSync(file)) {
      return null;
    }
    const stored = JSON.parse(readFileSync(file, 'utf8')) as StoredAuthenticator;
    return new Authenticator(stored.secret, stored.lastPeriod);
  },

  save(authenticator: Authenticator): void {
    const stored: StoredAuthenticator = {
      secret: authenticator.secret,
      lastPeriod: authenticator.lastPeriod,
    };
    writeFileSync(join(DIRECTORY, 'platform-authenticator.json'), JSON.stringify(stored), {
      mode: 0o600,
    });
  },
};
