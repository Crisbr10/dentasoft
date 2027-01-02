import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { MatIconTestingModule } from '@angular/material/icon/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { stable } from '../../../testing/stable';
import { ApiConfiguration } from '../../api/api-configuration';
import { ClinicLogoState } from '../../api/models/clinic-logo-state';
import { RuntimeConfigStore } from '../../core/config/runtime-config';
import { ClinicLogo, LOGO_TYPES } from './clinic-logo';

const API = 'https://api.dentasoft.test';
const STORAGE = 'https://s3.dentasoft.test';
const LOGO = `${API}/api/v1/clinic/logo`;
const LOGO_URL = `${LOGO}/download-url`;

const IN_USE: ClinicLogoState = { active: { id: 'logo-1', width: 300, height: 120 } };
const SIGNED = `${STORAGE}/documentos/c-1/logo/content-1?X-Amz-Expires=120&X-Amz-Signature=abc`;

describe('ClinicLogo', () => {
  let fixture: ComponentFixture<ClinicLogo>;
  let http: HttpTestingController;
  const texts = es.clinic.logo;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [ClinicLogo, MatIconTestingModule, translocoTesting()],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ApiConfiguration, useValue: { rootUrl: API } },
        {
          provide: RuntimeConfigStore,
          useValue: { config: { apiUrl: API, authUrl: API, storageUrl: `${STORAGE}/` } },
        },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    TestBed.inject(MatDialog).closeAll();
    vi.useRealTimers();
    http.verify();
  });

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function text(): string {
    return root().textContent ?? '';
  }

  async function expectRequest(method: string, url: string): Promise<TestRequest> {
    let found: TestRequest[] = [];
    await vi.waitFor(async () => {
      await fixture.whenStable();
      found = http.match((req) => req.method === method && req.url === url);
      expect(found.length).toBe(1);
    });
    return found[0];
  }

  async function show(state: ClinicLogoState, canEdit: boolean): Promise<void> {
    fixture = TestBed.createComponent(ClinicLogo);
    fixture.componentRef.setInput('canEdit', canEdit);
    fixture.detectChanges();
    (await expectRequest('GET', LOGO)).flush(state);
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().querySelector('app-form-section')?.childElementCount).toBeGreaterThan(0);
      expect(
        root().querySelector('[data-no-logo], [data-logo-pending], [data-logo-refusal], figure'),
      ).not.toBeNull();
    });
  }

  function image(): HTMLImageElement | null {
    return root().querySelector<HTMLImageElement>('[data-logo-image]');
  }

  function button(label: string): HTMLButtonElement | undefined {
    return [...root().querySelectorAll<HTMLButtonElement>('button')].find(
      (candidate) => candidate.textContent?.trim() === label,
    );
  }

  async function dialogButton(selector: string): Promise<HTMLButtonElement> {
    let found: HTMLButtonElement | undefined;
    await vi.waitFor(() => {
      found = [...document.querySelectorAll<HTMLButtonElement>(selector)].at(-1);
      expect(found?.textContent?.trim()).toBeTruthy();
    });
    return found as HTMLButtonElement;
  }

  function pick(file: File): void {
    const picker = root().querySelector<HTMLInputElement>('[data-logo-picker]') as HTMLInputElement;
    Object.defineProperty(picker, 'files', { value: [file], configurable: true });
    picker.dispatchEvent(new Event('change'));
  }

  it('shows the logo in use to every member through a signed URL, with its size and an alt text', async () => {
    await show(IN_USE, false);
    (await expectRequest('POST', LOGO_URL)).flush({
      url: SIGNED,
      expiresAt: '2026-12-15T10:02:00Z',
    });

    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(image()?.getAttribute('src')).toBe(SIGNED);
    });
    expect(image()?.getAttribute('width')).toBe('300');
    expect(image()?.getAttribute('height')).toBe('120');
    expect(image()?.alt).toBe(texts.alt);
    // Viewing only: nothing to upload or remove.
    expect(root().querySelector('[data-logo-picker]')).toBeNull();
    expect(button(texts.remove)).toBeUndefined();
  });

  it('never shows a URL that does not point to the storage', async () => {
    await show(IN_USE, false);
    (await expectRequest('POST', LOGO_URL)).flush({ url: 'https://elsewhere.test/logo.png' });

    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(text()).toContain(texts.imageError);
    });
    expect(image()).toBeNull();
  });

  it('tells the administrator there is no logo and lets them upload one', async () => {
    await show({}, true);

    expect(root().querySelector('[data-no-logo]')?.textContent?.trim()).toBe(texts.none);
    expect(button(texts.upload)).toBeDefined();
    expect(button(texts.remove)).toBeUndefined();
    expect(root().querySelector<HTMLInputElement>('[data-logo-picker]')?.accept).toBe(LOGO_TYPES);
  });

  it('uploads the image as the raw body and watches its checks until the new logo is in use', async () => {
    vi.useFakeTimers({
      toFake: ['setTimeout', 'clearTimeout', 'requestAnimationFrame', 'cancelAnimationFrame'],
    });
    await show(IN_USE, true);
    (await expectRequest('POST', LOGO_URL)).flush({ url: SIGNED });
    const file = new File([new Uint8Array([137, 80, 78, 71])], 'logo.png', { type: 'image/png' });

    pick(file);
    const put = await expectRequest('PUT', LOGO);
    expect(put.request.body).toBe(file);
    expect(put.request.headers.get('Content-Type')).toBe('application/octet-stream');
    put.flush({ ...IN_USE, attempt: 'PENDING_SCAN' });
    await stable(fixture);

    // The logo in use stays while the new one is checked.
    expect(text()).toContain(texts.pendingReplace);
    expect(image()?.getAttribute('src')).toBe(SIGNED);
    // No other one until then: it says why, and is still reached with the keyboard (M00-T30).
    const replace = button(texts.replace)!;
    expect(replace.getAttribute('aria-disabled')).toBe('true');
    expect(replace.disabled).toBe(false);
    const reason = root().querySelector(`[id="${replace.getAttribute('aria-describedby')}"]`);
    expect(reason?.textContent?.trim()).toBe(texts.wait);
    const opened = vi.spyOn(root().querySelector<HTMLInputElement>('[data-logo-picker]')!, 'click');
    replace.click();
    expect(opened).not.toHaveBeenCalled();

    await vi.advanceTimersByTimeAsync(2_000);
    (await expectRequest('GET', LOGO)).flush({ active: { id: 'logo-2', width: 60, height: 40 } });
    const renewed = `${SIGNED}&new=1`;
    (await expectRequest('POST', LOGO_URL)).flush({ url: renewed });

    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(image()?.getAttribute('src')).toBe(renewed);
    });
    expect(root().querySelector('[data-logo-pending]')).toBeNull();
    // It can be used again by itself, without loading the page again.
    expect(replace.getAttribute('aria-disabled')).not.toBe('true');
    expect(replace.getAttribute('aria-describedby')).toBeNull();
    expect(text()).not.toContain(texts.wait);
    replace.click();
    expect(opened).toHaveBeenCalledOnce();
    // Nothing else is asked once the check is over.
    await vi.advanceTimersByTimeAsync(60_000);
  });

  it('explains why the newest upload was refused, with what to do', async () => {
    await show({ attempt: 'INVALID_IMAGE' }, true);

    expect(root().querySelector('[data-logo-refusal]')?.textContent?.trim()).toBe(
      texts.refused.INVALID_IMAGE,
    );
    expect(texts.refused.INVALID_IMAGE).toContain('PNG o JPEG en RGB');
    expect(button(texts.remove)).toBeDefined();
  });

  it("shows the backend's reason when it refuses the file", async () => {
    await show({}, true);

    pick(new File(['<svg/>'], 'logo.svg', { type: 'image/svg+xml' }));
    (await expectRequest('PUT', LOGO)).flush(
      { title: 'Tipo no admitido', detail: 'El logo debe ser una imagen PNG o JPEG.' },
      { status: 415, statusText: 'Unsupported Media Type' },
    );

    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(text()).toContain('El logo debe ser una imagen PNG o JPEG.');
    });
  });

  it('removes the logo after a confirmation', async () => {
    await show(IN_USE, true);
    (await expectRequest('POST', LOGO_URL)).flush({ url: SIGNED });

    button(texts.remove)?.click();
    (await dialogButton('.confirm-dialog__confirm')).click();
    (await expectRequest('DELETE', LOGO)).flush(null, { status: 204, statusText: 'No Content' });

    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().querySelector('[data-no-logo]')).not.toBeNull();
    });
    expect(image()).toBeNull();
  });

  it('ignores a check that was asking when the logo was removed', async () => {
    vi.useFakeTimers({
      toFake: ['setTimeout', 'clearTimeout', 'requestAnimationFrame', 'cancelAnimationFrame'],
    });
    await show({ ...IN_USE, attempt: 'PENDING_SCAN' }, true);
    (await expectRequest('POST', LOGO_URL)).flush({ url: SIGNED });

    await vi.advanceTimersByTimeAsync(2_000);
    const check = await expectRequest('GET', LOGO);
    button(texts.remove)?.click();
    (await dialogButton('.confirm-dialog__confirm')).click();
    (await expectRequest('DELETE', LOGO)).flush(null, { status: 204, statusText: 'No Content' });
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().querySelector('[data-no-logo]')).not.toBeNull();
    });

    // The answer of the check that was already asking arrives after the removal.
    check.flush({ ...IN_USE, attempt: 'PENDING_SCAN' });
    await stable(fixture);

    expect(root().querySelector('[data-no-logo]')).not.toBeNull();
    expect(root().querySelector('[data-logo-pending]')).toBeNull();
    expect(image()).toBeNull();
    // And it does not start watching again, nor ask for the removed logo's URL.
    await vi.advanceTimersByTimeAsync(60_000);
    expect(http.match(() => true)).toEqual([]);
  });

  it('does not watch again when a check that was asking fails after the removal', async () => {
    vi.useFakeTimers({
      toFake: ['setTimeout', 'clearTimeout', 'requestAnimationFrame', 'cancelAnimationFrame'],
    });
    await show({ ...IN_USE, attempt: 'PENDING_SCAN' }, true);
    (await expectRequest('POST', LOGO_URL)).flush({ url: SIGNED });

    await vi.advanceTimersByTimeAsync(2_000);
    const check = await expectRequest('GET', LOGO);
    button(texts.remove)?.click();
    (await dialogButton('.confirm-dialog__confirm')).click();
    (await expectRequest('DELETE', LOGO)).flush(null, { status: 204, statusText: 'No Content' });
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().querySelector('[data-no-logo]')).not.toBeNull();
    });

    check.flush(null, { status: 503, statusText: 'Service Unavailable' });
    await stable(fixture);
    await vi.advanceTimersByTimeAsync(60_000);

    expect(http.match(() => true)).toEqual([]);
    expect(root().querySelector('[data-no-logo]')).not.toBeNull();
  });

  it('keeps a new upload when a check that was asking answers after it', async () => {
    vi.useFakeTimers({
      toFake: ['setTimeout', 'clearTimeout', 'requestAnimationFrame', 'cancelAnimationFrame'],
    });
    await show({ ...IN_USE, attempt: 'INFECTED' }, true);
    (await expectRequest('POST', LOGO_URL)).flush({ url: SIGNED });
    pick(new File([new Uint8Array([137, 80, 78, 71])], 'logo.png', { type: 'image/png' }));
    (await expectRequest('PUT', LOGO)).flush({ ...IN_USE, attempt: 'PENDING_SCAN' });
    await stable(fixture);

    await vi.advanceTimersByTimeAsync(2_000);
    const check = await expectRequest('GET', LOGO);
    // A second upload while that check is asking: its answer is the newer state.
    pick(new File([new Uint8Array([255, 216, 255])], 'logo.jpg', { type: 'image/jpeg' }));
    (await expectRequest('PUT', LOGO)).flush({ ...IN_USE, attempt: 'INVALID_IMAGE' });
    await vi.waitFor(async () => {
      await fixture.whenStable();
      expect(root().querySelector('[data-logo-refusal]')?.textContent?.trim()).toBe(
        texts.refused.INVALID_IMAGE,
      );
    });

    check.flush({ ...IN_USE, attempt: 'PENDING_SCAN' });
    await stable(fixture);
    await vi.advanceTimersByTimeAsync(60_000);

    expect(root().querySelector('[data-logo-refusal]')?.textContent?.trim()).toBe(
      texts.refused.INVALID_IMAGE,
    );
    expect(root().querySelector('[data-logo-pending]')).toBeNull();
    expect(http.match(() => true)).toEqual([]);
  });

  it('keeps the logo when the removal is cancelled', async () => {
    await show(IN_USE, true);
    (await expectRequest('POST', LOGO_URL)).flush({ url: SIGNED });

    button(texts.remove)?.click();
    (await dialogButton('.confirm-dialog__cancel')).click();
    await stable(fixture);

    expect(http.match((req) => req.method === 'DELETE')).toEqual([]);
    expect(image()).not.toBeNull();
  });
});
