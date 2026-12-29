import { Directive, input, output, signal } from '@angular/core';

/**
 * One part of a page with several, such as a tab of the patient's record (#296). The question
 * about unsaved changes names the ones that have them, and staying shows the first
 * (`sectionReveal`). What is inside finds it by injection (`trackUnsaved`, `app-form-actions`).
 */
@Directive({ selector: '[appUnsavedSection]' })
export class UnsavedSection {
  /** The translation key of its name. */
  readonly appUnsavedSection = input.required<string>();
  /** Whether it is the one on the screen. */
  readonly sectionActive = input(true);
  readonly sectionReveal = output<void>();

  private readonly attention = signal(false);
  /** Something failed here while the user was in another section, and they have not seen it. */
  readonly unseenFailure = this.attention.asReadonly();

  show(): void {
    this.sectionReveal.emit();
  }

  needsAttention(): void {
    if (!this.sectionActive()) {
      this.attention.set(true);
    }
  }

  /** The user leaves the section after seeing it. */
  seen(): void {
    this.attention.set(false);
  }
}
