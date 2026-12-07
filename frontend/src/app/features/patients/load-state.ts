import { HttpErrorResponse } from '@angular/common/http';

/**
 * Where loading some data of the record stands. `forbidden` (403) and `notFound` (404) are answers,
 * not failures: the screen explains them and does not offer to try again.
 */
export type LoadState = 'loading' | 'ready' | 'empty' | 'forbidden' | 'notFound' | 'failed';

/** The state a failed request leaves the data in. */
export function failedState(error: unknown): LoadState {
  if (error instanceof HttpErrorResponse) {
    if (error.status === 403) {
      return 'forbidden';
    }
    if (error.status === 404) {
      return 'notFound';
    }
  }
  return 'failed';
}
