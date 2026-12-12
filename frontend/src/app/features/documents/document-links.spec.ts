import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';

import { ApiConfiguration } from '../../api/api-configuration';
import { DocumentDetails } from '../../api/models/document-details';
import { RuntimeConfigStore } from '../../core/config/runtime-config';
import { DocumentLinks } from './document-links';

const API = 'https://api.dentasoft.test';
const STORAGE = 'https://s3.dentasoft.test:8443';
const PDF: DocumentDetails = { id: 'd-1', mediaType: 'application/pdf' };
const PNG: DocumentDetails = { id: 'd-2', mediaType: 'image/png' };

describe('DocumentLinks', () => {
  let http: HttpTestingController;
  let links: DocumentLinks;

  beforeEach(() => {
    TestBed.configureTestingModule({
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
    links = TestBed.inject(DocumentLinks);
  });

  afterEach(() => {
    vi.restoreAllMocks();
    http.verify();
  });

  function answer(id: string, url: string): ReturnType<HttpTestingController['expectOne']> {
    const request = http.expectOne(
      (req) => req.url === `${API}/api/v1/clinic/patients/p-1/documents/${id}/download-url`,
    );
    request.flush({ url, expiresAt: '2026-12-12T10:05:00Z' });
    return request;
  }

  it('asks the longest lifetime for a PDF in the viewer', async () => {
    const link = links.inline('p-1', PDF);
    const request = answer('d-1', `${STORAGE}/bucket/x?X-Amz-Signature=1`);

    expect(request.request.method).toBe('POST');
    expect(request.request.params.get('disposition')).toBe('INLINE');
    expect(request.request.params.get('lifetime')).toBe('MAXIMUM');
    await expect(link).resolves.toEqual({
      url: `${STORAGE}/bucket/x?X-Amz-Signature=1`,
      expiresAt: Date.parse('2026-12-12T10:05:00Z'),
    });
  });

  it('asks the usual lifetime for an image in the viewer, and for a file to save', async () => {
    const image = links.inline('p-1', PNG);
    const imageRequest = answer('d-2', `${STORAGE}/bucket/y`);
    const file = links.attachment('p-1', PDF);
    const fileRequest = answer('d-1', `${STORAGE}/bucket/x`);

    await Promise.all([image, file]);
    expect(imageRequest.request.params.get('lifetime')).toBe('DEFAULT');
    expect(fileRequest.request.params.get('disposition')).toBe('ATTACHMENT');
    expect(fileRequest.request.params.get('lifetime')).toBe('DEFAULT');
  });

  it('refuses a URL that does not point to the storage', async () => {
    const other = links.inline('p-1', PDF);
    answer('d-1', 'https://evil.test/x');
    await expect(other).rejects.toThrow('does not point to the storage');

    const sameHostOtherPort = links.inline('p-1', PDF);
    answer('d-1', 'https://s3.dentasoft.test/x');
    await expect(sameHostOtherPort).rejects.toThrow();
  });

  it('saves a file by handing its URL to the browser, without keeping it', async () => {
    const clicked: string[] = [];
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
      this: HTMLAnchorElement,
    ) {
      clicked.push(this.href);
    });
    const before = { href: location.href, length: history.length };

    const saving = links.download('p-1', PDF);
    answer('d-1', `${STORAGE}/bucket/x`);
    await saving;

    expect(clicked).toEqual([`${STORAGE}/bucket/x`]);
    expect(location.href).toBe(before.href);
    expect(history.length).toBe(before.length);
    expect(document.querySelector(`a[href^="${STORAGE}"]`)).toBeNull();
  });
});
