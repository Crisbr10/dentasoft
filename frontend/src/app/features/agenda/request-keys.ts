/**
 * The `Idempotency-Key` of each content an open form sends (ADR 0042). Sending the same again, after
 * an answer that never came, repeats its key, so the backend gives no second appointment; any change
 * takes a new one. Going back to a content already sent goes back to its key too: that first request
 * may have been the one that gave the appointment.
 *
 * It lives as long as the form, in memory only: the contents hold personal data.
 */
export class RequestKeys {
  private readonly keys = new Map<string, string>();

  keyOf(content: unknown): string {
    const text = JSON.stringify(content);
    const known = this.keys.get(text);
    if (known !== undefined) {
      return known;
    }
    const key = crypto.randomUUID();
    this.keys.set(text, key);
    return key;
  }
}
