import { TestBed } from '@angular/core/testing';

import { HelpDownload } from './help-download';

describe('HelpDownload', () => {
  let service: HelpDownload;
  let reload: ReturnType<typeof vi.fn>;
  const failure = new Error('gone');

  beforeEach(() => {
    service = TestBed.inject(HelpDownload);
    reload = vi.fn();
    Object.assign(service, { reload });
  });

  afterEach(() => vi.unstubAllGlobals());

  it('is enough to try again after a cut in the connection', async () => {
    const asked = vi.fn();
    vi.stubGlobal('fetch', asked);

    await expect(service.again(() => Promise.resolve('guide'))).resolves.toBe('guide');
    expect(asked).not.toHaveBeenCalled();
    expect(reload).not.toHaveBeenCalled();
  });

  it('loads the page again when the server answers: there is a new version', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: true }));

    await expect(service.again(() => Promise.reject(failure))).rejects.toBe(failure);
    expect(reload).toHaveBeenCalledTimes(1);
  });

  it('never loads the page again without a connection, which would leave the error of the browser', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')));

    await expect(service.again(() => Promise.reject(failure))).rejects.toBe(failure);
    expect(reload).not.toHaveBeenCalled();
  });
});
