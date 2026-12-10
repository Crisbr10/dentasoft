import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { Page, PageWidth } from './page';

@Component({
  imports: [Page],
  template: `
    <app-page [width]="width()">
      <p class="content">{{ text }}</p>
    </app-page>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {
  readonly width = signal<PageWidth>('full');
  readonly text = 'Contenido de la pantalla';
}

@Component({
  imports: [Page],
  template: `<app-page />`,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class HostWithoutWidth {}

describe('Page', () => {
  let fixture: ComponentFixture<Host>;

  beforeEach(async () => {
    fixture = TestBed.createComponent(Host);
    await fixture.whenStable();
  });

  function page(): HTMLElement {
    return (fixture.nativeElement as HTMLElement).querySelector('app-page') as HTMLElement;
  }

  it('projects the content of the screen', () => {
    expect(page().querySelector('.content')?.textContent).toBe('Contenido de la pantalla');
  });

  it('is full width unless the screen picks another width', () => {
    const bare = TestBed.createComponent(HostWithoutWidth);
    bare.detectChanges();

    expect(
      (bare.nativeElement as HTMLElement).querySelector('app-page')?.getAttribute('data-width'),
    ).toBe('full');
  });

  it.each<PageWidth>(['full', 'wide', 'form'])('marks the %s width variant', async (width) => {
    fixture.componentInstance.width.set(width);
    await fixture.whenStable();

    expect(page().getAttribute('data-width')).toBe(width);
  });

  it('does not render a heading or a landmark of its own', () => {
    expect(page().querySelector('h1, h2, [role], main, nav, section')).toBeNull();
  });
});
