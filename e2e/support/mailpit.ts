import { APIRequestContext, expect } from '@playwright/test';

import { environment } from './env.ts';

interface MessageSummary {
  readonly ID: string;
}

/**
 * The link of the newest email Mailpit holds for an address: the one Keycloak sends with an
 * invitation, which opens its pages to choose a password and configure the OTP.
 *
 * Sending is asynchronous, so it asks Mailpit until the email is there.
 */
export async function invitationLink(request: APIRequestContext, address: string): Promise<string> {
  let id = '';
  await expect
    .poll(
      async () => {
        const response = await request.get(`${environment.mailpitUrl}/api/v1/search`, {
          params: { query: `to:"${address}"`, limit: '1' },
        });
        expect(response.ok()).toBe(true);
        const { messages } = (await response.json()) as { messages: MessageSummary[] };
        id = messages[0]?.ID ?? '';
        return id;
      },
      { message: `an email for ${address} in Mailpit`, timeout: 30_000 },
    )
    .not.toBe('');

  const response = await request.get(`${environment.mailpitUrl}/api/v1/message/${id}`);
  expect(response.ok()).toBe(true);
  const { Text: text } = (await response.json()) as { Text: string };
  // The only link of the email, and it must point to this stack's Keycloak.
  const links = text.match(/https?:\/\/\S+/g) ?? [];
  const link = links.find((candidate) => candidate.startsWith(`${environment.authUrl}/`));
  expect(link, 'a link to Keycloak in the invitation email').toBeDefined();
  return link as string;
}
