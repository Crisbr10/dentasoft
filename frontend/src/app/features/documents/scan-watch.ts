/**
 * How the documents tab waits for the antivirus: it asks again after a wait that grows, and gives
 * up after a few minutes, so a scan that never ends does not keep a screen asking forever.
 */
export const SCAN_WATCH_DELAYS_MS: readonly number[] = [2_000, 4_000, 8_000, 15_000, 30_000];

/** How long the tab keeps asking, from the first wait. */
export const SCAN_WATCH_LIMIT_MS = 3 * 60_000;

/**
 * The wait before the next check, or null once the next check would come after the limit.
 *
 * @param attempt how many checks have been made, from 0
 * @param elapsed the time waited so far, in milliseconds
 */
export function nextScanCheck(attempt: number, elapsed: number): number | null {
  const delay = SCAN_WATCH_DELAYS_MS[Math.min(attempt, SCAN_WATCH_DELAYS_MS.length - 1)];
  return elapsed + delay > SCAN_WATCH_LIMIT_MS ? null : delay;
}
