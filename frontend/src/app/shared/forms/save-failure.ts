import { HttpErrorResponse } from '@angular/common/http';
import { AbstractControl, FormGroup } from '@angular/forms';

/**
 * Why saving a form failed, as the form shows it:
 * - validation: the server refused some fields; their messages are on the controls (`server` error);
 * - problem: the server explained it in a ProblemDetail (a version conflict, a repeated name…);
 * - unexpected: anything else (network, 5xx); the form shows a generic message.
 */
export type SaveFailure =
  | { readonly kind: 'validation' }
  | { readonly kind: 'problem'; readonly title: string | null; readonly detail: string | null }
  | { readonly kind: 'unexpected' };

interface InvalidField {
  readonly field?: unknown;
  readonly message?: unknown;
}

/** Someone changed the data since the client read it (any version conflict of the API). */
export const VERSION_CONFLICT = 'urn:dentasoft:problem:version-conflict';

/** A new patient has the document of a deactivated one. */
export const DEACTIVATED_PATIENT_EXISTS = 'urn:dentasoft:problem:deactivated-patient-exists';

interface Problem {
  readonly type?: unknown;
  readonly title?: unknown;
  readonly detail?: unknown;
  readonly errors?: unknown;
}

/**
 * Reads a failed save. A 400 with the backend's `errors` ([{field, message}], never the value
 * typed) puts each message on its control as the `server` error and marks it as touched; editing
 * the control runs its validators again and clears it. Fields the form does not have are not lost:
 * the ProblemDetail is shown instead.
 */
export function toSaveFailure(form: AbstractControl, error: unknown): SaveFailure {
  if (!(error instanceof HttpErrorResponse) || error.status === 0 || error.status >= 500) {
    return { kind: 'unexpected' };
  }
  const problem = problemOf(error.error);
  if (error.status === 400 && Array.isArray(problem.errors) && problem.errors.length > 0) {
    const fields = problem.errors as InvalidField[];
    // Every field gets its message, even after one the form does not have.
    const placed = fields.map((field) => placeOnControl(form, field));
    if (placed.every(Boolean)) {
      return { kind: 'validation' };
    }
  }
  return { kind: 'problem', title: text(problem.title), detail: text(problem.detail) };
}

/**
 * Reads a failed action that is not a form (suspending a clinic, resending an invitation…): the
 * server's ProblemDetail, or `unexpected` for the network and 5xx. Field errors, which an action
 * has no controls for, are shown as the ProblemDetail.
 */
export function toActionFailure(error: unknown): SaveFailure {
  return toSaveFailure(new FormGroup({}), error);
}

/**
 * The stable `type` of a failed request's ProblemDetail, such as {@link VERSION_CONFLICT}: what
 * a screen reads to react to one conflict and not to the others, never the translated title. The
 * backend gives one to every 409 (`urn:dentasoft:problem:<code>`); none for anything else.
 */
export function problemType(error: unknown): string | null {
  return error instanceof HttpErrorResponse ? text(problemOf(error.error).type) : null;
}

/**
 * The ProblemDetail of an error response. The generated client reads the answers of endpoints
 * with no body (202, 204) as text, so theirs arrives as a JSON string; a body that is not a JSON
 * object gives an empty problem.
 */
function problemOf(body: unknown): Problem {
  let value = body;
  if (typeof value === 'string') {
    try {
      value = JSON.parse(value);
    } catch {
      return {};
    }
  }
  return typeof value === 'object' && value !== null && !Array.isArray(value)
    ? (value as Problem)
    : {};
}

/** `hours[0].opens` from Spring is `hours.0.opens` for Angular forms. */
function placeOnControl(form: AbstractControl, field: InvalidField): boolean {
  if (typeof field.field !== 'string') {
    return false;
  }
  const control = form.get(field.field.replace(/\[(\d+)\]/g, '.$1'));
  if (!control) {
    return false;
  }
  control.setErrors({ ...control.errors, server: text(field.message) ?? true });
  control.markAsTouched();
  return true;
}

function text(value: unknown): string | null {
  return typeof value === 'string' && value.trim() !== '' ? value : null;
}
