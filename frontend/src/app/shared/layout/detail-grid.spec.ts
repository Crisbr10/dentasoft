import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { DetailGrid, DetailGridColumns } from './detail-grid';
import { DetailItem } from './detail-item';

@Component({
  imports: [DetailGrid],
  template: `<app-detail-grid />`,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Bare {}

@Component({
  imports: [DetailGrid, DetailItem],
  template: `
    <app-detail-grid [columns]="columns()">
      <div app-detail-item [labelKey]="'platform.fields.taxId'">{{ phone }}</div>
      <div app-detail-item [labelKey]="'platform.fields.email'">
        <a href="mailto:ana@example.test">{{ email }}</a>
      </div>
    </app-detail-grid>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {
  readonly columns = signal<DetailGridColumns>(2);
  readonly phone = '612 345 678';
  readonly email = 'ana@example.test';
}

describe('DetailGrid', () => {
  let fixture: ComponentFixture<Host>;

  beforeEach(async () => {
    TestBed.configureTestingModule({ imports: [translocoTesting()] });
    fixture = TestBed.createComponent(Host);
    await fixture.whenStable();
  });

  function list(): HTMLElement {
    return (fixture.nativeElement as HTMLElement).querySelector('dl') as HTMLElement;
  }

  it('is a description list, so that each value is announced with its label', () => {
    const items = Array.from(list().children);

    expect(items).toHaveLength(2);
    for (const item of items) {
      expect(item.tagName).toBe('DIV');
      expect(Array.from(item.children).map((child) => child.tagName)).toEqual(['DT', 'DD']);
    }
  });

  it('pairs every label with its value', () => {
    const [first, second] = Array.from(list().children);

    expect(first.querySelector('dt')?.textContent?.trim()).toBe(es.platform.fields.taxId);
    expect(first.querySelector('dd')?.textContent?.trim()).toBe('612 345 678');
    expect(second.querySelector('dt')?.textContent?.trim()).toBe(es.platform.fields.email);
    expect(second.querySelector('dd a')?.textContent?.trim()).toBe('ana@example.test');
  });

  it('has two columns unless the screen asks for three', async () => {
    const bare = TestBed.createComponent(Bare);
    bare.detectChanges();
    expect(
      (bare.nativeElement as HTMLElement).querySelector('dl')?.getAttribute('data-columns'),
    ).toBe('2');

    fixture.componentInstance.columns.set(3);
    await fixture.whenStable();

    expect(list().getAttribute('data-columns')).toBe('3');
  });
});
