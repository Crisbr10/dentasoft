import { expect, test, type APIResponse, type Page } from '@playwright/test';

import { createClinic, inventedClinic, inviteOwner, joinClinic, platformAccount } from '../support/clinic.ts';
import { passKeycloak } from '../support/keycloak.ts';
import { attemptId, inventedAccount } from '../support/people.ts';

// The download of a document (M05-T03, ADR 0034) through the whole chain of the test environment:
// the backend signs the URL for the downloads' hostname, and the browser gets the document from
// SeaweedFS through the proxy (TLS, the Host with its port) and storage-relay. There is no screen
// for documents yet (M05-T05): the API is called with the token the app itself sends.
// Only invented data.

/** A PNG of one pixel: the antivirus finds it clean and the backend detects its type. */
const PNG_BASE64 =
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==';

interface ApiAccess {
  api: string;
  authorization: string;
  clinic: string;
}

test('a dentist downloads a document straight from the storage, and nothing else gets through', async ({
  page,
  browser,
}) => {
  // Two people sign up with OTP, the platform administrator signs in, and the antivirus scans.
  test.setTimeout(240_000);
  const attempt = attemptId();
  const clinic = inventedClinic(attempt);
  const owner = inventedAccount('odontologo', attempt);

  await test.step('the platform creates a clinic and invites its owner dentist', async () => {
    await page.goto('/');
    await passKeycloak(page, platformAccount());
    await expect(page.getByRole('heading', { name: 'Clínicas', exact: true })).toBeVisible();
    await createClinic(page, clinic);
    await inviteOwner(page, clinic, owner);
  });

  const context = await browser.newContext();
  const dentist = await context.newPage();
  await test.step('the owner joins the clinic', async () => {
    await joinClinic(dentist, owner, clinic.name, ['Administración de la clínica', 'Odontología']);
  });

  const access = await test.step('the app calls the API of the clinic', () => apiAccess(dentist));

  const issued = await test.step('a clean radiograph gets a signed URL, under a neutral name', async () => {
    const issuedUrl = await issueUrl(dentist, access, `Inventada ${attempt}`);
    const url = new URL(issuedUrl);
    expect(url.hostname).toBe('s3.dentasoft.test');
    expect(url.searchParams.get('response-content-disposition')).toMatch(
      /^inline; filename="radiografia-\d{4}-\d{2}-\d{2}\.png"$/,
    );
    expect(issuedUrl).not.toContain('Inventada');
    return issuedUrl;
  });

  await test.step('the browser gets it from the storage, with the headers of a download', async () => {
    const response = await dentist.goto(issued);
    expect(response?.status()).toBe(200);
    const headers = response?.headers() ?? {};
    expect(headers['content-type']).toBe('image/png');
    expect(headers['referrer-policy']).toBe('no-referrer');
    expect(headers['x-content-type-options']).toBe('nosniff');
    expect(headers['cache-control']).toBe('private, no-store');
    expect(headers['content-security-policy']).toBe("default-src 'none'; style-src 'unsafe-inline'; sandbox");
    expect((await response?.body())?.toString('base64')).toBe(PNG_BASE64);
  });

  await test.step('SeaweedFS refuses another signature, and the relay anything but a signed download', async () => {
    const forged = issued.replace(/X-Amz-Signature=[0-9a-f]{64}$/, `X-Amz-Signature=${'0'.repeat(64)}`);
    expect(forged).not.toBe(issued);
    expect((await dentist.goto(forged))?.status()).toBe(403);

    const storage = new URL(issued);
    const bucket = storage.pathname.split('/')[1];
    expect((await dentist.goto(`${storage.origin}/${bucket}/`))?.status()).toBe(404);
    expect((await dentist.goto(`${storage.origin}/${bucket}?list-type=2`))?.status()).toBe(404);
    expect((await dentist.goto(`${storage.origin}${storage.pathname}`))?.status()).toBe(404);
  });

  await context.close();
});

/** The API's origin and the headers the app sends to it, taken from one of its requests. */
async function apiAccess(page: Page): Promise<ApiAccess> {
  const request = page.waitForRequest(
    (sent) => sent.url().includes('/api/v1/clinic/') && sent.headers()['x-clinic-id'] !== undefined,
  );
  await page.getByRole('link', { name: 'Pacientes', exact: true }).click();
  const sent = await request;
  const headers = sent.headers();
  return {
    api: new URL(sent.url()).origin,
    authorization: headers['authorization'] ?? '',
    clinic: headers['x-clinic-id'] ?? '',
  };
}

/**
 * Registers a patient, uploads the radiograph, waits for the antivirus to find it clean and asks for a URL to show
 * it. From Playwright's side, with the app's token: the browser cannot send X-File-Name yet (#246).
 */
async function issueUrl(page: Page, access: ApiAccess, family: string): Promise<string> {
  const headers = { Authorization: access.authorization, 'X-Clinic-Id': access.clinic };
  const ok = async (response: APIResponse): Promise<APIResponse> => {
    expect(response.status(), response.url()).toBeLessThan(300);
    return response;
  };

  const patient = (await (
    await ok(
      await page.request.post(`${access.api}/api/v1/clinic/patients`, {
        headers,
        data: { givenName: 'Lucía', familyName: family },
      }),
    )
  ).json()) as { id: string };
  const documents = `${access.api}/api/v1/clinic/patients/${patient.id}/documents`;

  const document = (await (
    await ok(
      await page.request.post(`${documents}?category=RADIOGRAPH`, {
        headers: {
          ...headers,
          'Content-Type': 'application/octet-stream',
          'X-File-Name': encodeURIComponent(`radiografía de ${family}.png`),
        },
        data: Buffer.from(PNG_BASE64, 'base64'),
      }),
    )
  ).json()) as { id: string };

  await expect
    .poll(
      async () => {
        const listed = (await (await ok(await page.request.get(documents, { headers }))).json()) as {
          id: string;
          scanStatus: string;
        }[];
        return listed.find((each) => each.id === document.id)?.scanStatus;
      },
      { timeout: 90_000, intervals: [2_000] },
    )
    .toBe('CLEAN');

  const issued = (await (
    await ok(await page.request.post(`${documents}/${document.id}/download-url?disposition=INLINE`, { headers }))
  ).json()) as { url: string };
  return issued.url;
}
