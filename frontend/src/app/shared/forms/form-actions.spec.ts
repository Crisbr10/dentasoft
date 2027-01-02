import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import {
  AbstractControl,
  FormControl,
  FormGroup,
  ReactiveFormsModule,
  Validators,
} from '@angular/forms';

import { es, translocoTesting } from '../../../testing/i18n';
import { FormActions } from './form-actions';
import { SaveFailure } from './save-failure';
import { UnsavedChanges } from './unsaved-changes';

@Component({
  imports: [FormActions, ReactiveFormsModule],
  template: `
    <form [formGroup]="form">
      <input formControlName="name" />
      <fieldset>
        <input class="from" [attr.data-form-error]="form.errors ? '' : null" />
        <input formControlName="code" />
      </fieldset>
      <app-form-actions
        [form]="form"
        [saving]="saving()"
        [failure]="failure()"
        [saveKey]="saveKey()"
        (save)="save()"
        (discard)="form.reset({ name: 'Clínica Norte', code: 'A' })"
      />
    </form>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {
  readonly form = new FormGroup(
    {
      name: new FormControl('Clínica Norte', Validators.required),
      code: new FormControl('A', Validators.required),
    },
    // A rule of the form as a whole, not of one field.
    { validators: (form: AbstractControl) => (form.value.name === 'mal' ? { whole: true } : null) },
  );
  readonly saving = signal(false);
  readonly failure = signal<SaveFailure | null>(null);
  readonly saveKey = signal<string | undefined>(undefined);
  saved = 0;
  /** As the forms do: saving starts in the handler, before the screen is drawn again. */
  savesAtOnce = false;

  save(): void {
    this.saved++;
    this.saving.set(this.savesAtOnce);
  }
}

describe('FormActions', () => {
  let fixture: ComponentFixture<Host>;

  beforeEach(async () => {
    TestBed.configureTestingModule({
      imports: [Host, translocoTesting()],
      providers: [UnsavedChanges],
    });
    fixture = TestBed.createComponent(Host);
    await fixture.whenStable();
  });

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function button(name: 'save' | 'discard'): HTMLButtonElement {
    return root().querySelector(`.form-actions__${name}`) as HTMLButtonElement;
  }

  async function type(value: string): Promise<void> {
    const input = root().querySelector('input') as HTMLInputElement;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    await fixture.whenStable();
  }

  function status(): string {
    return root().querySelector('.form-actions__unchanged')?.textContent?.trim() ?? '';
  }

  function alertText(): string {
    return root().querySelector('[role="alert"]')?.textContent?.trim() ?? '';
  }

  async function press(): Promise<void> {
    button('save').focus();
    button('save').click();
    await fixture.whenStable();
  }

  it('says there is nothing to save, and sends nothing, while nothing changed', async () => {
    expect(button('save').disabled).toBe(false);
    expect(button('discard')).toBeNull();
    expect(status()).toBe('');

    await press();

    expect(fixture.componentInstance.saved).toBe(0);
    expect(status()).toBe(es.forms.unchanged);
    expect(alertText()).toBe('');
    expect(document.activeElement).toBe(button('save'));

    await type('Clínica Sur');
    expect(status()).toBe('');
  });

  it('labels the save button with the default text, or with the one the form gives', async () => {
    expect(button('save').textContent?.trim()).toBe(es.forms.save);

    fixture.componentInstance.saveKey.set('dialogs.cancel');
    await fixture.whenStable();

    expect(button('save').textContent?.trim()).toBe(es.dialogs.cancel);
  });

  it('saves the changes', async () => {
    await type('Clínica Sur');

    button('save').click();

    expect(button('save').disabled).toBe(false);
    expect(fixture.componentInstance.saved).toBe(1);
  });

  it('discards the changes', async () => {
    await type('Clínica Sur');

    button('discard').click();
    await fixture.whenStable();

    expect(fixture.componentInstance.form.value).toEqual({ name: 'Clínica Norte', code: 'A' });
    // Its button is gone: the focus stays in the bar.
    expect(button('discard')).toBeNull();
    expect(document.activeElement).toBe(button('save'));
  });

  it('does not send twice while saving, and keeps the focus', async () => {
    await type('Clínica Sur');
    await press();
    fixture.componentInstance.saving.set(true);
    await fixture.whenStable();

    expect(button('save').getAttribute('aria-disabled')).toBe('true');
    expect(button('save').textContent).toContain(es.forms.saving);
    expect(button('discard').getAttribute('aria-disabled')).toBe('true');
    expect(document.activeElement).toBe(button('save'));

    await press();
    button('discard').click();
    await fixture.whenStable();

    expect(fixture.componentInstance.saved).toBe(1);
    expect(fixture.componentInstance.form.value.name).toBe('Clínica Sur');
  });

  it('does not send twice when it is pressed twice at once', async () => {
    await type('Clínica Sur');
    fixture.componentInstance.savesAtOnce = true;

    button('save').click();
    button('save').click();
    await fixture.whenStable();

    expect(fixture.componentInstance.saved).toBe(1);
  });

  it.each<[SaveFailure, string[]]>([
    [{ kind: 'validation' }, [es.forms.invalid]],
    [
      {
        kind: 'problem',
        title: 'Datos modificados por otra persona',
        detail: 'Vuelve a cargarlos.',
      },
      ['Datos modificados por otra persona', 'Vuelve a cargarlos.'],
    ],
    [{ kind: 'problem', title: null, detail: null }, [es.forms.unexpected]],
    [{ kind: 'unexpected' }, [es.forms.unexpected]],
  ])('explains why saving failed: %j', async (failure, texts) => {
    fixture.componentInstance.failure.set(failure);
    await fixture.whenStable();

    const alert = root().querySelector('[role="alert"]');
    for (const text of texts) {
      expect(alert?.textContent).toContain(text);
    }
  });

  it('sends nothing with errors: marks them all, says so and goes to the first', async () => {
    const { form } = fixture.componentInstance;
    form.reset({ name: '', code: '' });
    await fixture.whenStable();

    await press();

    expect(fixture.componentInstance.saved).toBe(0);
    expect(form.controls.name.touched).toBe(true);
    expect(form.controls.code.touched).toBe(true);
    expect(alertText()).toBe(es.forms.invalid);
    expect(document.activeElement).toBe(root().querySelector('[formcontrolname="name"]'));

    await type('Clínica Sur');
    await press();
    expect(document.activeElement).toBe(root().querySelector('[formcontrolname="code"]'));

    form.controls.code.setValue('B');
    await fixture.whenStable();
    expect(alertText()).toBe('');

    await press();
    expect(fixture.componentInstance.saved).toBe(1);
  });

  it('goes to the field that shows an error of the form as a whole', async () => {
    await type('mal');

    await press();

    expect(fixture.componentInstance.saved).toBe(0);
    expect(alertText()).toBe(es.forms.invalid);
    expect(document.activeElement).toBe(root().querySelector('.from'));
  });

  it('replaces the reason of the last failure with what is wrong now', async () => {
    await type('Clínica Sur');
    fixture.componentInstance.failure.set({ kind: 'unexpected' });
    await type('');
    await press();

    expect(alertText()).toBe(es.forms.invalid);

    await type('Clínica Sur');
    expect(alertText()).toBe('');
  });

  it('is a bar at the end of its block, not fixed to the screen', () => {
    const bar = root().querySelector('app-action-bar')!;

    expect(getComputedStyle(bar).position).toBe('static');
    expect(bar.contains(button('save'))).toBe(true);
  });

  it('tells the page it has unsaved changes until they are saved or discarded', async () => {
    const changes = TestBed.inject(UnsavedChanges);
    expect(changes.pending()).toBe(false);

    await type('Clínica Sur');
    expect(changes.pending()).toBe(true);

    button('discard').click();
    await fixture.whenStable();
    expect(changes.pending()).toBe(false);

    await type('Clínica Sur');
    fixture.destroy();
    expect(changes.pending()).toBe(false);
  });
});
