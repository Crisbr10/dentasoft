import { ChangeDetectionStrategy, Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { MatButton } from '@angular/material/button';
import { MAT_RIPPLE_GLOBAL_OPTIONS, MATERIAL_ANIMATIONS } from '@angular/material/core';
import { MatFormField, MatLabel } from '@angular/material/form-field';
import { MatInput } from '@angular/material/input';

import { provideTheme } from './theme';

@Component({
  imports: [MatButton],
  template: `<button mat-flat-button type="button" [attr.aria-label]="label"></button>`,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class ButtonHost {
  protected readonly label = 'Test';
}

@Component({
  imports: [MatFormField, MatLabel, MatInput],
  template: `<mat-form-field
    ><mat-label>{{ label }}</mat-label
    ><input matInput
  /></mat-form-field>`,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class FieldHost {
  protected readonly label = 'Test';
}

/** Presses the button of the host and returns the ripple elements Material drew for it. */
function pressButton(): NodeListOf<Element> {
  const fixture = TestBed.createComponent(ButtonHost);
  fixture.detectChanges();
  const button: HTMLElement = fixture.nativeElement.querySelector('button');
  // The ripple is created lazily on the first pointer interaction, and a mousedown without a
  // pressed button or a click count (detail) looks like a screen reader's, which never ripples.
  button.dispatchEvent(new MouseEvent('mouseenter', { bubbles: true }));
  button.dispatchEvent(
    new MouseEvent('mousedown', { bubbles: true, buttons: 1, detail: 1, clientX: 5, clientY: 5 }),
  );
  fixture.detectChanges();
  return fixture.nativeElement.querySelectorAll('.mat-ripple-element');
}

describe('provideTheme', () => {
  it('turns off the ripple and the Material animations globally', () => {
    TestBed.configureTestingModule({ providers: [provideTheme()] });

    expect(TestBed.inject(MAT_RIPPLE_GLOBAL_OPTIONS).disabled).toBe(true);
    expect(TestBed.inject(MATERIAL_ANIMATIONS).animationsDisabled).toBe(true);
  });

  it('leaves buttons without a ripple when pressed', () => {
    TestBed.configureTestingModule({ providers: [provideTheme()] });

    expect(pressButton().length).toBe(0);
  });

  it('is what removes the ripple: without it, a pressed button draws one', () => {
    expect(pressButton().length).toBeGreaterThan(0);
  });

  it('draws form fields outlined unless a field says otherwise', () => {
    TestBed.configureTestingModule({ providers: [provideTheme()] });
    const fixture = TestBed.createComponent(FieldHost);
    fixture.detectChanges();
    const field: HTMLElement = fixture.nativeElement.querySelector('mat-form-field');

    expect(field.classList).toContain('mat-form-field-appearance-outline');
  });
});
