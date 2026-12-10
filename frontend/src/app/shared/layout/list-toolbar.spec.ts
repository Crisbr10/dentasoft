import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { ListToolbar } from './list-toolbar';

@Component({
  imports: [ListToolbar],
  template: `
    <app-list-toolbar [labelKey]="labelKey()">
      <input toolbarSearch type="search" class="search" />
      <select toolbarFilters class="filter"></select>
    </app-list-toolbar>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {
  readonly labelKey = signal<string | undefined>(undefined);
}

describe('ListToolbar', () => {
  let fixture: ComponentFixture<Host>;

  beforeEach(async () => {
    TestBed.configureTestingModule({ imports: [translocoTesting()] });
    fixture = TestBed.createComponent(Host);
    await fixture.whenStable();
  });

  function search(): HTMLElement {
    return (fixture.nativeElement as HTMLElement).querySelector('[role="search"]') as HTMLElement;
  }

  it('is a search landmark with a name', () => {
    expect(search().getAttribute('aria-label')).toBe(es.layout.page.search);
  });

  it('takes the name the screen gives it', async () => {
    fixture.componentInstance.labelKey.set('layout.page.actions');
    await fixture.whenStable();

    expect(search().getAttribute('aria-label')).toBe(es.layout.page.actions);
  });

  it('holds the search field, then the filters, in their own places', () => {
    expect(search().querySelector('.list-toolbar__search .search')).not.toBeNull();
    expect(search().querySelector('.list-toolbar__filters .filter')).not.toBeNull();
  });
});
