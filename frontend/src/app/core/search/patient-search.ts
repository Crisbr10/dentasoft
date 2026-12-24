import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  effect,
  inject,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import {
  MatAutocompleteModule,
  MatAutocompleteSelectedEvent,
} from '@angular/material/autocomplete';
import { MatIconModule } from '@angular/material/icon';
import { Router } from '@angular/router';
import { TranslocoPipe } from '@jsverse/transloco';
import { map } from 'rxjs';

import { PatientSummary } from '../../api/models/patient-summary';
import { ActiveClinic } from '../clinic/active-clinic';
import { IDLE, LookupState, MAX_LENGTH, MIN_SEARCH_CHARS, PatientLookup } from './patient-lookup';

let nextId = 0;

/** Whether the keyboard of this device has ⌘ rather than Ctrl (a Mac, an iPad). */
export function isApplePlatform(): boolean {
  const browser = navigator as Navigator & { userAgentData?: { platform?: string } };
  return /mac|iphone|ipad|ipod/i.test(browser.userAgentData?.platform ?? browser.platform ?? '');
}

/**
 * The patient search of the top bar (DESIGN.md «Maquetación», «Marco»): a field that finds a
 * patient by name from anywhere and opens their record; Ctrl+K (⌘K on a Mac) jumps to it.
 *
 * It asks as little as possible (see `PatientLookup`), and from 3 characters. The text is never in
 * the address of the screen, in the console or anywhere else: it is a patient's name.
 * Opening a patient goes to /pacientes/:id, which holds nothing but the id.
 */
@Component({
  selector: 'app-patient-search',
  imports: [MatAutocompleteModule, MatIconModule, ReactiveFormsModule, TranslocoPipe],
  templateUrl: './patient-search.html',
  styleUrl: './patient-search.scss',
  host: { '(document:keydown)': 'onShortcut($event)' },
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PatientSearch {
  private readonly lookup = inject(PatientLookup);
  private readonly router = inject(Router);
  private readonly clinic = inject(ActiveClinic);
  private readonly field = viewChild.required<ElementRef<HTMLInputElement>>('field');

  /** What is typed; it holds the chosen patient for an instant when an option is picked. */
  protected readonly control = new FormControl<string | PatientSummary>('', { nonNullable: true });
  protected readonly state = signal<LookupState>(IDLE);
  protected readonly maxLength = MAX_LENGTH;
  protected readonly hintId = `patient-search-hint-${nextId++}`;
  protected readonly shortcutKey = isApplePlatform()
    ? 'layout.search.shortcutMeta'
    : 'layout.search.shortcutCtrl';
  protected readonly shortcutKeys = 'Control+K Meta+K';

  constructor() {
    this.lookup
      .results(
        this.control.valueChanges.pipe(
          map((value) => (typeof value === 'string' ? value.trim() : '')),
        ),
        (text) => (text.length < MIN_SEARCH_CHARS ? null : { name: text }),
      )
      .pipe(takeUntilDestroyed())
      .subscribe((state) => this.state.set(state));

    // Results of one clinic are not for another one.
    effect(() => {
      this.clinic.id();
      untracked(() => this.control.setValue(''));
    });
  }

  protected displayNothing(): string {
    return '';
  }

  protected open(event: MatAutocompleteSelectedEvent): void {
    const patient = event.option.value as PatientSummary | null;
    this.control.setValue('');
    if (patient?.id) {
      void this.router.navigate(['/pacientes', patient.id]);
    }
  }

  protected onShortcut(event: KeyboardEvent): void {
    if (
      (event.ctrlKey || event.metaKey) &&
      !event.altKey &&
      !event.shiftKey &&
      event.key.toLowerCase() === 'k'
    ) {
      // Browsers use Ctrl+K for their own search bar.
      event.preventDefault();
      const input = this.field().nativeElement;
      input.focus();
      input.select();
    }
  }
}
