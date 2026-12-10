import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { SplitLayout } from './split-layout';

@Component({
  imports: [SplitLayout],
  template: `
    <app-split-layout [asideLabelKey]="asideLabelKey()">
      <section splitMain class="tabs"></section>
      <div splitAside class="summary"></div>
    </app-split-layout>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {
  readonly asideLabelKey = signal<string | undefined>(undefined);
}

describe('SplitLayout', () => {
  let fixture: ComponentFixture<Host>;

  beforeEach(async () => {
    TestBed.configureTestingModule({ imports: [translocoTesting()] });
    fixture = TestBed.createComponent(Host);
    await fixture.whenStable();
  });

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  it('puts the main content first and the summary second, in the reading order', () => {
    const columns = Array.from(root().querySelector('.split-layout')?.children ?? []);

    expect(columns).toHaveLength(2);
    expect(columns[0].classList.contains('split-layout__main')).toBe(true);
    expect(columns[0].querySelector('.tabs')).not.toBeNull();
    expect(columns[1].classList.contains('split-layout__aside')).toBe(true);
    expect(columns[1].querySelector('.summary')).not.toBeNull();
  });

  it('names the summary as a complementary region', async () => {
    const aside = root().querySelector('aside') as HTMLElement;

    expect(aside.getAttribute('aria-label')).toBe(es.layout.page.summary);

    fixture.componentInstance.asideLabelKey.set('layout.page.actions');
    await fixture.whenStable();

    expect(aside.getAttribute('aria-label')).toBe(es.layout.page.actions);
  });
});
