import { ChangeDetectionStrategy, Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { SettingsLayout } from './settings-layout';

@Component({
  imports: [SettingsLayout],
  template: `
    <app-settings-layout>
      <nav settingsMenu [attr.aria-label]="menuName">{{ menu }}</nav>
      <h2>{{ section }}</h2>
    </app-settings-layout>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {
  readonly menuName = 'Secciones';
  readonly menu = 'Menú';
  readonly section = 'Clínica';
}

describe('SettingsLayout', () => {
  function render(): HTMLElement {
    const fixture = TestBed.createComponent(Host);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('puts the menu of sections first and the open section after it', () => {
    const page = render();
    const menu = page.querySelector('.settings__menu')!;
    const content = page.querySelector('.settings__content')!;

    expect(menu.querySelector('nav')?.getAttribute('aria-label')).toBe('Secciones');
    expect(content.querySelector('h2')?.textContent).toBe('Clínica');
    expect(menu.compareDocumentPosition(content) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it('adds no heading or landmark of its own', () => {
    const page = render();

    expect(page.querySelectorAll('h1, h2, [role]')).toHaveLength(1);
    expect(page.querySelectorAll('nav, main, section, aside')).toHaveLength(1);
  });
});
