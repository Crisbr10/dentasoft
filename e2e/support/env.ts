/** What infra/compose.e2e.yml passes to the tests container. A missing value stops the run at once. */
function required(name: string): string {
  const value = process.env[name];
  if (!value) {
    throw new Error(`${name} is not set: run the tests with infra/e2e/stack.sh.`);
  }
  return value;
}

export const environment = {
  /** Public URL of the frontend, without a trailing slash. */
  get appUrl(): string {
    return required('E2E_URL_APP');
  },
  /** Public URL of Keycloak, without a trailing slash. */
  get authUrl(): string {
    return required('E2E_URL_AUTH');
  },
  /** Mailpit's API, reached inside the stack's network. */
  get mailpitUrl(): string {
    return required('E2E_URL_MAILPIT');
  },
  /** The invented platform administrator of infra/keycloak/local/dentasoft-users-0.json. */
  get platformUser(): string {
    return required('E2E_PLATFORM_USER');
  },
  get platformPassword(): string {
    return required('E2E_PLATFORM_PASSWORD');
  },
};
