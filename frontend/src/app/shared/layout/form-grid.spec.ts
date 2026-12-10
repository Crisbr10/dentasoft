import { ChangeDetectionStrategy, Component } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { FormGrid } from './form-grid';
import { FormSpan } from './form-span';

@Component({
  imports: [FormGrid, FormSpan],
  template: `
    <app-form-grid>
      <div [span]="'s'" class="postal-code"></div>
      <div [span]="'m'" class="name"></div>
      <div [span]="'l'" class="street"></div>
      <div [span]="'full'" class="notes"></div>
    </app-form-grid>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {}

describe('FormGrid', () => {
  let fixture: ComponentFixture<Host>;

  beforeEach(async () => {
    fixture = TestBed.createComponent(Host);
    await fixture.whenStable();
  });

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function field(name: string): HTMLElement {
    return root().querySelector(`.${name}`) as HTMLElement;
  }

  it('lays its fields out in a grid of 12 columns', () => {
    const grid = root().querySelector('.form-grid') as HTMLElement;

    expect(grid).not.toBeNull();
    expect(grid.contains(field('name'))).toBe(true);
    expect(getComputedStyle(grid).getPropertyValue('--form-span-s')).toBe('3');
  });

  it('keeps each field as tall as its own content, not as its tallest neighbour', () => {
    const grid = root().querySelector('.form-grid') as HTMLElement;

    expect(getComputedStyle(grid).alignItems).toBe('start');
  });

  it.each<[string, string, string]>([
    ['postal-code', 's', '3'],
    ['name', 'm', '6'],
    ['street', 'l', '9'],
    ['notes', 'full', '12'],
  ])('gives the field %s, of span %s, %s of 12 columns', (name, span, columns) => {
    const grid = root().querySelector('.form-grid') as HTMLElement;

    expect(field(name).getAttribute('data-span')).toBe(span);
    expect(getComputedStyle(grid).getPropertyValue(`--form-span-${span}`)).toBe(columns);
    expect(field(name).style.gridColumn).toBe(`span var(--form-span-${span})`);
  });
});
