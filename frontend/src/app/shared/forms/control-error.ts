import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { AbstractControl, ValidationErrors } from '@angular/forms';
import { TranslocoPipe } from '@jsverse/transloco';
import { map, startWith, switchMap } from 'rxjs';

/**
 * The message of a field's first error, inside its `<mat-error>`: the server's own text first
 * (`server`, see `toSaveFailure`), then a date that cannot be read or is out of range (the
 * datepicker's errors), required, maxlength, email and taxId. An error it does not know
 * still has a text (M00-T28): no field is marked without saying why. Material shows the
 * `<mat-error>` once the field is touched and links it to the input with aria-describedby.
 */
@Component({
  selector: 'app-control-error',
  imports: [DatePipe, TranslocoPipe],
  template: `
    @if (errors(); as errors) {
      @if (errors['server']) {
        {{ serverText(errors['server']) ?? ('forms.invalid' | transloco) }}
      } @else if (errors['matDatepickerParse']) {
        {{ 'forms.errors.date' | transloco }}
      } @else if (errors['matDatepickerMin']) {
        {{
          'forms.errors.minDate'
            | transloco: { date: errors['matDatepickerMin'].min | date: 'dd/MM/yyyy' }
        }}
      } @else if (errors['matDatepickerMax']) {
        {{
          'forms.errors.maxDate'
            | transloco: { date: errors['matDatepickerMax'].max | date: 'dd/MM/yyyy' }
        }}
      } @else if (errors['required']) {
        {{ 'forms.errors.required' | transloco }}
      } @else if (errors['maxlength']) {
        {{ 'forms.errors.maxlength' | transloco: { max: errors['maxlength'].requiredLength } }}
      } @else if (errors['email']) {
        {{ 'forms.errors.email' | transloco }}
      } @else if (errors['taxId']) {
        {{ 'forms.errors.taxId' | transloco }}
      } @else {
        {{ 'forms.errors.other' | transloco }}
      }
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ControlError {
  readonly control = input.required<AbstractControl>();

  protected readonly errors = toSignal(
    toObservable(this.control).pipe(
      switchMap((control) =>
        control.events.pipe(
          startWith(null),
          map((): ValidationErrors | null => control.errors),
        ),
      ),
    ),
    { initialValue: null },
  );

  protected serverText(value: unknown): string | null {
    return typeof value === 'string' ? value : null;
  }
}
