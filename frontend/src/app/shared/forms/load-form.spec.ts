import {
  AbstractControl,
  FormArray,
  FormControl,
  FormGroup,
  FormGroupDirective,
  ValidationErrors,
  Validators,
} from '@angular/forms';

import { loadForm } from './load-form';

function clinicForm(): FormGroup {
  return new FormGroup({
    name: new FormControl('', { nonNullable: true, validators: [Validators.required] }),
    email: new FormControl('', { nonNullable: true, validators: [Validators.email] }),
  });
}

/** Both fields or none, like a professional licence: the error belongs to the group. */
function bothOrNone(group: AbstractControl): ValidationErrors | null {
  const { province, number } = (group as FormGroup).controls;
  return !province.value === !number.value ? null : { incomplete: true };
}

describe('loadForm', () => {
  it('shows at once the error of a field the server sent invalid, and only that one', () => {
    const form = clinicForm();

    loadForm(form, { name: 'Clínica Norte', email: 'no-es-un-email' });

    expect(form.value).toEqual({ name: 'Clínica Norte', email: 'no-es-un-email' });
    expect(form.controls['email'].touched).toBe(true);
    expect(form.controls['name'].touched).toBe(false);
  });

  it('leaves the form without changes, so leaving does not ask about unsaved changes', () => {
    const form = clinicForm();
    form.markAsDirty();

    loadForm(form, { name: 'Clínica Norte', email: 'no-es-un-email' });

    expect(form.invalid).toBe(true);
    expect(form.dirty).toBe(false);
    expect(form.controls['email'].dirty).toBe(false);
  });

  it('shows no error when the server data is valid', () => {
    const form = clinicForm();
    form.markAllAsTouched();

    loadForm(form, { name: 'Clínica Norte', email: 'recepcion@clinica.test' });

    expect(form.valid).toBe(true);
    expect(form.touched).toBe(false);
  });

  it('shows no error on a new empty form until a field is touched', () => {
    const form = clinicForm();

    loadForm(form, { name: '', email: '' });

    expect(form.invalid).toBe(true);
    expect(form.touched).toBe(false);
  });

  it('leaves an empty required field for the save to mark, as on a new form', () => {
    const form = clinicForm();

    loadForm(form, { name: '', email: 'no-es-un-email' });

    expect(form.controls['name'].invalid).toBe(true);
    expect(form.controls['name'].touched).toBe(false);
    expect(form.controls['email'].touched).toBe(true);
  });

  it('shows the errors inside nested groups and arrays', () => {
    const form = new FormGroup({
      slots: new FormArray([
        new FormControl('09:00', { validators: [Validators.required] }),
        new FormControl('14:00', { validators: [Validators.required] }),
      ]),
    });

    form.controls.slots.at(0).addValidators(Validators.pattern(/^\d\d:\d\d$/));

    loadForm(form, { slots: ['9h', '14:00'] });

    expect(form.controls.slots.at(0).touched).toBe(true);
    expect(form.controls.slots.at(1).touched).toBe(false);
  });

  it('shows an error of a whole group on its fields, which display it', () => {
    const form = new FormGroup(
      { province: new FormControl<string | null>(null), number: new FormControl('') },
      { validators: [bothOrNone] },
    );

    loadForm(form, { province: '28', number: '' });

    expect(form.errors).toEqual({ incomplete: true });
    expect(form.controls.province.touched).toBe(true);
    expect(form.controls.number.touched).toBe(true);
  });

  it('clears a previous submit of its form directive, which would mark every empty field', () => {
    const form = clinicForm();
    const directive = new FormGroupDirective([], []);
    directive.form = form;
    directive.onSubmit(new Event('submit'));

    loadForm(form, { name: 'Clínica Norte', email: 'no-es-un-email' }, directive);

    expect(directive.submitted).toBe(false);
    expect(form.controls['email'].touched).toBe(true);
    expect(form.controls['name'].touched).toBe(false);
  });
});
