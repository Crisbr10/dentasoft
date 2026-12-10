import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { FormSection, FormSectionLevel } from './form-section';

@Component({
  imports: [FormSection],
  template: `
    <app-form-section [title]="'Datos personales'" [level]="level()">
      <input class="name" />
    </app-form-section>
    <app-form-section [title]="'Dirección'">
      <input class="street" />
    </app-form-section>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {
  readonly level = signal<FormSectionLevel>(2);
}

describe('FormSection', () => {
  let fixture: ComponentFixture<Host>;

  beforeEach(async () => {
    fixture = TestBed.createComponent(Host);
    await fixture.whenStable();
  });

  function sections(): HTMLElement[] {
    return Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('section'));
  }

  it('projects its fields', () => {
    const [section, other] = sections();

    expect(section.querySelector('input.name')).not.toBeNull();
    expect(other.querySelector('input.street')).not.toBeNull();
  });

  it('is an h2 unless the form lowers it', () => {
    const [, section] = sections();

    expect(section.querySelector('h2')?.textContent?.trim()).toBe('Dirección');
  });

  it.each<FormSectionLevel>([2, 3, 4])('renders the title as an h%i when asked', async (level) => {
    fixture.componentInstance.level.set(level);
    await fixture.whenStable();

    const [section] = sections();
    expect(section.querySelector(`h${level}`)?.textContent?.trim()).toBe('Datos personales');
    expect(section.querySelectorAll('h2, h3, h4')).toHaveLength(1);
  });

  it('is a region named by its own heading', () => {
    for (const section of sections()) {
      const heading = section.querySelector('h2') as HTMLElement;

      expect(heading.id).not.toBe('');
      expect(section.getAttribute('aria-labelledby')).toBe(heading.id);
    }
  });

  it('gives every section its own heading id', () => {
    const ids = sections().map((section) => section.querySelector('h2')?.id);

    expect(new Set(ids).size).toBe(2);
  });

  it('never renders an h1', () => {
    expect((fixture.nativeElement as HTMLElement).querySelector('h1')).toBeNull();
  });
});
