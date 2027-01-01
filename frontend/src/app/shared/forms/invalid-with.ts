import { AbstractControl, FormGroupDirective, NgForm } from '@angular/forms';
import { ErrorStateMatcher } from '@angular/material/core';

/**
 * Marks a field as invalid, once touched, also while a group or a list it is in has one of
 * `errors`: a rule of several fields (M00-T28), such as a slot that closes before it opens, is an
 * error of none of them, and Material would leave them all unmarked. The message goes next to the
 * fields, which name it with `aria-describedby`.
 */
export function invalidWith(...errors: readonly string[]): ErrorStateMatcher {
  return {
    isErrorState(control: AbstractControl | null, form: FormGroupDirective | NgForm | null) {
      if (!control || !(control.touched || form?.submitted)) {
        return false;
      }
      for (let group: AbstractControl | null = control.parent; group; group = group.parent) {
        if (errors.some((error) => group?.errors?.[error])) {
          return true;
        }
      }
      return control.invalid;
    },
  };
}
