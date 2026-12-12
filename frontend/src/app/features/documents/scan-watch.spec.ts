import { SCAN_WATCH_LIMIT_MS, nextScanCheck } from './scan-watch';

describe('nextScanCheck', () => {
  it('waits longer each time, up to its longest wait', () => {
    const delays: number[] = [];
    let waited = 0;
    for (let attempt = 0; attempt < 7; attempt++) {
      const delay = nextScanCheck(attempt, waited)!;
      delays.push(delay);
      waited += delay;
    }
    expect(delays).toEqual([2_000, 4_000, 8_000, 15_000, 30_000, 30_000, 30_000]);
  });

  it('stops once the next check would pass the limit of a few minutes', () => {
    let attempt = 0;
    let waited = 0;
    let delay = nextScanCheck(attempt, waited);
    while (delay !== null) {
      waited += delay;
      attempt++;
      delay = nextScanCheck(attempt, waited);
    }
    expect(waited).toBeLessThanOrEqual(SCAN_WATCH_LIMIT_MS);
    expect(waited).toBeGreaterThan(SCAN_WATCH_LIMIT_MS - 30_000);
  });
});
