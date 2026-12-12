import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Locator, type Page } from '@playwright/test';

import { createClinic, inventedClinic, inviteOwner, joinClinic, platformAccount } from '../support/clinic.ts';
import { passKeycloak } from '../support/keycloak.ts';
import { attemptId, inventedAccount, inventedTaxId } from '../support/people.ts';

// The documents tab of a patient's record (M05-T05) in the browser, against the whole chain of the
// test environment: an upload by dragging a file and one by choosing it, the antivirus' answer
// arriving on its own, the viewer for an image and for a PDF of several pages on signed URLs of the
// storage, with no CSP violation, a download, and the accessibility check of the tab and the viewer.
// Only invented data. Texts are the ones of frontend/src/assets/i18n/es.json.

/** A PNG of one pixel: the antivirus finds it clean and the backend detects its type. */
const PNG_BASE64 =
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==';
const IMAGE_NAME = 'Foto intraoral 1.png';
const PDF_NAME = 'Informe de varias páginas.pdf';
const PDF_PAGES = 3;

test('a dentist uploads, views and saves documents from the patient record', async ({ page, browser }) => {
  // Two people sign up with OTP, the platform administrator signs in, and the antivirus scans.
  test.setTimeout(300_000);
  const attempt = attemptId();
  const clinic = inventedClinic(attempt);
  const owner = inventedAccount('odontologa', attempt);
  const patient = { given: 'Lucía', family: `Inventada ${attempt}`, nationalId: inventedTaxId() };

  await test.step('the platform creates a clinic and invites its owner dentist', async () => {
    await page.goto('/');
    await passKeycloak(page, platformAccount());
    await expect(page.getByRole('heading', { name: 'Clínicas', exact: true })).toBeVisible();
    await createClinic(page, clinic);
    await inviteOwner(page, clinic, owner);
  });

  const context = await browser.newContext();
  const dentist = await context.newPage();
  const violations = await watchCsp(dentist);
  await test.step('the owner joins the clinic and registers an invented patient', async () => {
    await joinClinic(dentist, owner, clinic.name, ['Administración de la clínica', 'Odontología']);
    await dentist.goto('/pacientes/nuevo');
    const form = dentist.getByRole('form', { name: 'Datos del nuevo paciente' });
    await form.locator('[formcontrolname=givenName]').fill(patient.given);
    await form.locator('[formcontrolname=familyName]').fill(patient.family);
    await form.locator('[formcontrolname=birthDate]').fill('06/05/1990');
    await form.locator('[formcontrolname=nationalId]').fill(patient.nationalId);
    await form.getByRole('button', { name: 'Dar de alta' }).click();
    await expect(dentist).toHaveURL(/\/pacientes\/[0-9a-f-]{36}$/);
  });

  const tab = await test.step('the documents tab starts empty', async () => {
    await dentist.getByRole('tab', { name: 'Documentos' }).click();
    const panel = dentist.getByRole('tabpanel', { name: 'Documentos' });
    await expect(panel.getByText('Este paciente no tiene documentos.')).toBeVisible();
    return panel;
  });

  await test.step('an image dragged onto the tab and a PDF chosen from the disk are uploaded', async () => {
    await chooseCategory(dentist, tab, 'Foto');
    await dropFile(tab.locator('[data-drop-zone]'), IMAGE_NAME, 'image/png', PNG_BASE64);
    await expect(row(tab, IMAGE_NAME)).toBeVisible();

    await chooseCategory(dentist, tab, 'Informe');
    await tab.locator('[data-file-picker]').setInputFiles({
      name: PDF_NAME,
      mimeType: 'application/pdf',
      buffer: multiPagePdf(PDF_PAGES),
    });
    await expect(row(tab, PDF_NAME)).toBeVisible();
  });

  await test.step('the antivirus answer reaches the tab on its own', async () => {
    // The tab asks again with longer and longer waits: nothing is reloaded by hand.
    for (const name of [IMAGE_NAME, PDF_NAME]) {
      await expect(row(tab, name)).toContainText('Disponible', { timeout: 120_000 });
    }
  });

  await test.step('the tab passes the accessibility check', async () => {
    expect(await blockingViolations(dentist)).toEqual([]);
  });

  await test.step('the viewer shows the image from the storage', async () => {
    const before = dentist.url();
    await row(tab, IMAGE_NAME).getByRole('button', { name: `Ver ${IMAGE_NAME}` }).click();
    const viewer = dentist.getByRole('dialog', { name: IMAGE_NAME });
    const image = viewer.locator('[data-viewer-image]');
    await expect(image).toBeVisible();
    await expect.poll(() => image.evaluate((each: HTMLImageElement) => each.naturalWidth)).toBe(1);
    expect(new URL((await image.getAttribute('src')) ?? '').hostname).toBe('s3.dentasoft.test');
    expect(await blockingViolations(dentist)).toEqual([]);
    await viewer.getByRole('button', { name: 'Cerrar' }).click();
    await expect(viewer).toBeHidden();
    // The signed URL never reaches the address or the history.
    expect(dentist.url()).toBe(before);
  });

  await test.step('the viewer shows the PDF in the browser viewer, whole', async () => {
    const response = dentist.waitForResponse((each) => new URL(each.url()).hostname === 's3.dentasoft.test');
    await row(tab, PDF_NAME).getByRole('button', { name: `Ver ${PDF_NAME}` }).click();
    const viewer = dentist.getByRole('dialog', { name: PDF_NAME });
    await expect(viewer.locator('[data-viewer-frame]')).toBeVisible();
    const served = await response;
    expect([200, 206]).toContain(served.status());
    expect(served.headers()['content-type']).toBe('application/pdf');
    expect(served.headers()['content-disposition']).toMatch(/^inline;/);
    expect(new URL(served.url()).searchParams.get('X-Amz-Expires')).toBe('300');
    // Whatever part the viewer asked for, the document is the one uploaded, with all its pages.
    const whole = await dentist.request.get(served.url());
    expect(whole.status()).toBe(200);
    expect(pageCount(await whole.body())).toBe(PDF_PAGES);
    await viewer.getByRole('button', { name: 'Cerrar' }).click();
    await expect(viewer).toBeHidden();
  });

  await test.step('saving the PDF downloads it under a neutral name, without leaving the tab', async () => {
    const before = dentist.url();
    const download = dentist.waitForEvent('download');
    await row(tab, PDF_NAME).getByRole('button', { name: `Descargar ${PDF_NAME}` }).click();
    const saved = await download;
    expect(saved.suggestedFilename()).toMatch(/^informe-\d{4}-\d{2}-\d{2}\.pdf$/);
    expect(new URL(saved.url()).hostname).toBe('s3.dentasoft.test');
    expect(dentist.url()).toBe(before);
    await expect(tab).toBeVisible();
  });

  await test.step('nothing broke the CSP', () => {
    expect(violations).toEqual([]);
  });

  await context.close();
});

/** Collects every CSP violation of the page and its frames, from the console and the DOM event. */
async function watchCsp(page: Page): Promise<string[]> {
  const violations: string[] = [];
  page.on('console', (message) => {
    if (/Content Security Policy/i.test(message.text())) violations.push(message.text());
  });
  await page.exposeFunction('reportCspViolation', (text: string) => violations.push(text));
  await page.addInitScript(() => {
    document.addEventListener('securitypolicyviolation', (event) => {
      const report = (window as unknown as { reportCspViolation: (text: string) => void }).reportCspViolation;
      void report(`${event.violatedDirective} ${event.blockedURI}`);
    });
  });
  return violations;
}

async function chooseCategory(page: Page, tab: Locator, category: string): Promise<void> {
  await tab.locator('[data-upload-category]').click();
  await page.getByRole('option', { name: category, exact: true }).click();
}

/** Drops a file on the zone as the browser does when it is dragged from the desktop. */
async function dropFile(zone: Locator, name: string, type: string, base64: string): Promise<void> {
  const transfer = await zone.page().evaluateHandle(
    ({ fileName, fileType, content }) => {
      const data = new DataTransfer();
      const bytes = Uint8Array.from(atob(content), (each) => each.charCodeAt(0));
      data.items.add(new File([bytes], fileName, { type: fileType }));
      return data;
    },
    { fileName: name, fileType: type, content: base64 },
  );
  await zone.dispatchEvent('dragenter', { dataTransfer: transfer });
  await zone.dispatchEvent('dragover', { dataTransfer: transfer });
  await zone.dispatchEvent('drop', { dataTransfer: transfer });
}

function row(tab: Locator, name: string): Locator {
  return tab.getByRole('row').filter({ hasText: name });
}

async function blockingViolations(page: Page): Promise<string[]> {
  const results = await new AxeBuilder({ page }).analyze();
  return results.violations
    .filter((each) => each.impact === 'critical' || each.impact === 'serious')
    .map((each) => `${each.id}: ${each.nodes[0]?.target.join(' ') ?? ''}`);
}

/** A valid PDF with one line of invented text on each of its pages. */
function multiPagePdf(pages: number): Buffer {
  const objects: string[] = [];
  const pageIds = Array.from({ length: pages }, (_, index) => 4 + index * 2);
  objects[1] = '<< /Type /Catalog /Pages 2 0 R >>';
  objects[2] = `<< /Type /Pages /Kids [${pageIds.map((id) => `${id} 0 R`).join(' ')}] /Count ${pages} >>`;
  objects[3] = '<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>';
  pageIds.forEach((id, index) => {
    const text = `BT /F1 24 Tf 72 720 Td (Pagina ${index + 1} de ${pages}) Tj ET`;
    objects[id] =
      '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] ' +
      `/Resources << /Font << /F1 3 0 R >> >> /Contents ${id + 1} 0 R >>`;
    objects[id + 1] = `<< /Length ${text.length} >>\nstream\n${text}\nendstream`;
  });
  let pdf = '%PDF-1.4\n';
  const offsets: number[] = [];
  for (let id = 1; id < objects.length; id++) {
    offsets[id] = pdf.length;
    pdf += `${id} 0 obj\n${objects[id]}\nendobj\n`;
  }
  const xref = pdf.length;
  pdf += `xref\n0 ${objects.length}\n0000000000 65535 f \n`;
  for (let id = 1; id < objects.length; id++) {
    pdf += `${String(offsets[id]).padStart(10, '0')} 00000 n \n`;
  }
  pdf += `trailer\n<< /Size ${objects.length} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`;
  return Buffer.from(pdf, 'latin1');
}

function pageCount(pdf: Buffer): number {
  return pdf.toString('latin1').match(/\/Type \/Page\b(?!s)/g)?.length ?? 0;
}
