import { expect, test, type APIResponse, type Page } from '@playwright/test';

import { createClinic, inventedClinic, inviteOwner, joinClinic, platformAccount } from '../support/clinic.ts';
import { passKeycloak } from '../support/keycloak.ts';
import { attemptId, inventedAccount } from '../support/people.ts';

// The download of a document (M05-T03, ADR 0034) through the whole chain of the test environment:
// the backend signs the URL for the downloads' hostname, and the browser gets the document from
// SeaweedFS through the proxy (TLS, the Host with its port) and storage-relay. There is no screen
// for documents yet (M05-T05): the API is called with the token the app itself sends, and the
// upload goes from the page, so the browser checks the API's CORS as the screen will (#246).
// Only invented data.

/** A PNG of one pixel: the antivirus finds it clean and the backend detects its type. */
const PNG_BASE64 =
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==';

/** An accented name, and one with a character outside Latin-1: the backend keeps both as they were (ADR 0033). */
const RADIOGRAPH_NAME = 'Radiografía Muñoz 1.jpg';
const REPORT_NAME = 'informe-😀.pdf';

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

  const radiograph = await test.step('the browser uploads two documents, and their names are kept', async () => {
    const documents = await newPatientDocuments(dentist, access, `Inventada ${attempt}`);
    const radiographId = await uploadFromTheBrowser(dentist, access, documents, RADIOGRAPH_NAME);
    const reportId = await uploadFromTheBrowser(dentist, access, documents, REPORT_NAME);

    const listed = await listDocuments(dentist, access, documents);
    expect(listed.find((each) => each.id === radiographId)?.originalName).toBe(RADIOGRAPH_NAME);
    expect(listed.find((each) => each.id === reportId)?.originalName).toBe(REPORT_NAME);
    return { documents, id: radiographId };
  });

  const issued = await test.step('a clean radiograph gets a signed URL, under a neutral name', async () => {
    const issuedUrl = await issueUrl(dentist, access, radiograph.documents, radiograph.id);
    const url = new URL(issuedUrl);
    expect(url.hostname).toBe('s3.dentasoft.test');
    expect(url.searchParams.get('response-content-disposition')).toMatch(
      /^inline; filename="radiografia-\d{4}-\d{2}-\d{2}\.png"$/,
    );
    expect(issuedUrl).not.toContain(encodeURIComponent('Muñoz'));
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

  await test.step('a part of it, as a PDF viewer asks for it, goes through the whole chain', async () => {
    const size = Buffer.from(PNG_BASE64, 'base64').length;
    const part = await dentist.request.get(issued, { headers: { Range: 'bytes=0-9' } });
    expect(part.status()).toBe(206);
    expect(part.headers()['content-range']).toBe(`bytes 0-9/${size}`);
    expect(part.headers()['accept-ranges']).toBe('bytes');
    expect((await part.body()).toString('base64')).toBe(
      Buffer.from(PNG_BASE64, 'base64').subarray(0, 10).toString('base64'),
    );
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

/** Registers a patient and returns the URL of their documents. */
async function newPatientDocuments(page: Page, access: ApiAccess, family: string): Promise<string> {
  const patient = (await (
    await ok(
      await page.request.post(`${access.api}/api/v1/clinic/patients`, {
        headers: headersOf(access),
        data: { givenName: 'Lucía', familyName: family },
      }),
    )
  ).json()) as { id: string };
  return `${access.api}/api/v1/clinic/patients/${patient.id}/documents`;
}

/**
 * Uploads the PNG with this name from the page, as the documents screen will: a cross-origin fetch with
 * X-File-Name, so the browser sends the CORS preflight first. Returns the new document's ID.
 */
async function uploadFromTheBrowser(page: Page, access: ApiAccess, documents: string, name: string): Promise<string> {
  const response = await page.evaluate(
    async ({ url, authorization, clinic, fileName, base64 }) => {
      const sent = await fetch(url, {
        method: 'POST',
        headers: {
          Authorization: authorization,
          'X-Clinic-Id': clinic,
          'Content-Type': 'application/octet-stream',
          'X-File-Name': encodeURIComponent(fileName),
        },
        body: Uint8Array.from(atob(base64), (each) => each.charCodeAt(0)),
      });
      return { status: sent.status, body: await sent.text() };
    },
    {
      url: `${documents}?category=RADIOGRAPH`,
      authorization: access.authorization,
      clinic: access.clinic,
      fileName: name,
      base64: PNG_BASE64,
    },
  );
  expect(response.status, response.body).toBe(201);
  return (JSON.parse(response.body) as { id: string }).id;
}

interface ListedDocument {
  id: string;
  originalName: string;
  scanStatus: string;
}

async function listDocuments(page: Page, access: ApiAccess, documents: string): Promise<ListedDocument[]> {
  return (await (
    await ok(await page.request.get(documents, { headers: headersOf(access) }))
  ).json()) as ListedDocument[];
}

/** Waits for the antivirus to find the document clean and asks for a URL to show it. */
async function issueUrl(page: Page, access: ApiAccess, documents: string, id: string): Promise<string> {
  await expect
    .poll(async () => (await listDocuments(page, access, documents)).find((each) => each.id === id)?.scanStatus, {
      timeout: 90_000,
      intervals: [2_000],
    })
    .toBe('CLEAN');

  const issued = (await (
    await ok(
      await page.request.post(`${documents}/${id}/download-url?disposition=INLINE`, {
        headers: headersOf(access),
      }),
    )
  ).json()) as { url: string };
  return issued.url;
}

function headersOf(access: ApiAccess): Record<string, string> {
  return { Authorization: access.authorization, 'X-Clinic-Id': access.clinic };
}

async function ok(response: APIResponse): Promise<APIResponse> {
  expect(response.status(), response.url()).toBeLessThan(300);
  return response;
}
