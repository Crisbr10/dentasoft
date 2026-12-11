import { AbstractControl, FormArray, FormGroup, FormGroupDirective } from '@angular/forms';

/**
 * Fills a form with what the server sent (M00-T19), instead of `form.reset(value)`, which
 * `design-rules.test.mjs` forbids in `features/`. Like `reset`, the form ends without changes, so
 * leaving it does not ask about unsaved changes. Unlike `reset`, a field whose stored value is no
 * longer valid shows its error at once, without waiting for the user to touch it: it is marked as
 * touched, and so are the fields of a group whose own validator fails. Valid fields stay untouched,
 * and so do empty ones: a new form is filled with empty values too, and a missing required value
 * shows, as usual, once the field is touched or the form is saved.
 *
 * Pass the form's `FormGroupDirective` when a submit with Enter may have happened: a submitted form
 * makes Material mark every invalid field, empty ones too, and `resetForm` clears that.
 */
export function loadForm<F extends AbstractControl>(
  form: F,
  value: Parameters<F['reset']>[0],
  directive?: FormGroupDirective | null,
): void {
  if (directive?.submitted) {
    directive.resetForm(value);
  } else {
    form.reset(value);
  }
  showInvalid(form);
}

function showInvalid(control: AbstractControl): void {
  if (!control.invalid) {
    return;
  }
  if (control instanceof FormGroup || control instanceof FormArray) {
    if (control.errors) {
      control.markAllAsTouched();
    } else {
      Object.values(control.controls).forEach(showInvalid);
    }
  } else if (!isEmpty(control.value)) {
    control.markAsTouched();
  }
}

function isEmpty(value: unknown): boolean {
  return (
    value === null ||
    value === undefined ||
    (typeof value === 'string' && value.trim() === '') ||
    (Array.isArray(value) && value.length === 0)
  );
}
