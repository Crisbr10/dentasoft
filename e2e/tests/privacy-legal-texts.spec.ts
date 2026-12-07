import { expect, test } from '@playwright/test';

import { createClinic, inventedClinic, inviteOwner, joinClinic, platformAccount } from '../support/clinic.ts';
import { passKeycloak } from '../support/keycloak.ts';
import { attemptId, inventedAccount } from '../support/people.ts';

// «Privacidad y RGPD» (M04-T07): the administrator of a clinic publishes the legal text of a
// consent purpose and corrects it by publishing the next version, always through a preview and a
// confirmation. A published version is never edited, and a text is shown as text, never as HTML.
// Only invented data; texts are the ones of frontend/src/assets/i18n/es.json.

test('an administrator publishes a legal text and corrects it with a new version', async ({ page, browser }) => {
  // Two people sign up with OTP, and the platform administrator signs in with one.
  test.setTimeout(240_000);
  const attempt = attemptId();
  const clinic = inventedClinic(attempt);
  const owner = inventedAccount('administradora', attempt);
  const first = `Avisos del servicio ${attempt}.\nTe escribiremos solo por cambios en tu cita.`;
  const markup = `<b>Corregido ${attempt}</b><script>window.hacked = true</script>`;

  await test.step('the platform creates a clinic and invites its owner', async () => {
    await page.goto('/');
    await passKeycloak(page, platformAccount());
    await expect(page.getByRole('heading', { name: 'Clínicas', exact: true })).toBeVisible();
    await createClinic(page, clinic);
    await inviteOwner(page, clinic, owner);
  });

  const context = await browser.newContext();
  const admin = await context.newPage();
  await test.step('the owner joins the clinic and opens «Privacidad y RGPD»', async () => {
    await joinClinic(admin, owner, clinic.name, ['Administración de la clínica', 'Odontología']);
    await admin.getByRole('link', { name: 'Configuración', exact: true }).click();
    await admin.getByRole('link', { name: 'Privacidad y RGPD' }).click();
    await expect(admin.getByRole('heading', { name: 'Textos legales' })).toBeVisible();
  });

  const notices = admin.getByRole('article', { name: 'Avisos del servicio' });
  await test.step('publishes the first version after a preview and a confirmation', async () => {
    await expect(notices).toContainText('Todavía no hay ningún texto para esta finalidad');
    await notices.getByRole('button', { name: 'Escribir el primer texto' }).click();
    await notices.getByRole('textbox', { name: 'Texto de la versión 1' }).fill(first);
    await notices.getByRole('button', { name: 'Ver vista previa' }).click();
    await expect(notices.getByText('Vista previa de la versión 1')).toBeVisible();
    await notices.getByRole('button', { name: 'Publicar la versión 1' }).click();

    const dialog = admin.getByRole('alertdialog', { name: 'Publicar el texto legal' });
    await expect(dialog).toContainText('Vas a publicar la versión 1 del texto de «Avisos del servicio»');
    await dialog.getByRole('button', { name: 'Publicar versión' }).click();

    await expect(admin.getByText('Publicada la versión 1 del texto de Avisos del servicio.')).toBeVisible();
    await expect(notices).toContainText('Vigente · versión 1');
    await expect(notices.getByText(`Avisos del servicio ${attempt}.`)).toBeVisible();
  });

  await test.step('corrects it by publishing version 2, shown as plain text', async () => {
    await notices.getByRole('button', { name: 'Corregir (publicar la versión 2)' }).click();
    const body = notices.getByRole('textbox', { name: 'Texto de la versión 2' });
    // The editor starts from the current text, which stays published as it was.
    await expect(body).toHaveValue(first);
    await body.fill(markup);
    await notices.getByRole('button', { name: 'Ver vista previa' }).click();
    await notices.getByRole('button', { name: 'Publicar la versión 2' }).click();
    await admin.getByRole('alertdialog').getByRole('button', { name: 'Publicar versión' }).click();

    await expect(notices).toContainText('Vigente · versión 2');
    // The markup is text: nothing of it is interpreted.
    await expect(notices.getByText(markup)).toBeVisible();
    await expect(notices.locator('b, script')).toHaveCount(0);
    expect(await admin.evaluate(() => (window as { hacked?: boolean }).hacked)).toBeUndefined();
  });

  await test.step('keeps version 1 untouched among the earlier versions', async () => {
    await notices.getByText('Versiones anteriores (1)').click();
    await expect(notices.getByText(`Avisos del servicio ${attempt}.`)).toBeVisible();
  });

  await context.close();
});
