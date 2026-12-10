import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { PageHeader } from './page-header';

@Component({
  imports: [PageHeader],
  template: `
    <app-page-header [title]="title()" [count]="count()">
      <a pageBreadcrumbs href="/pacientes">{{ crumb }}</a>
      <span pageTags class="tag">{{ tag }}</span>
      <p pageMeta class="meta">{{ meta }}</p>
      <button pageActions type="button" class="primary">{{ action }}</button>
    </app-page-header>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {
  readonly title = signal('Ana Pérez');
  readonly count = signal<number | null>(null);
  readonly crumb = 'Pacientes';
  readonly tag = 'Activo';
  readonly meta = '34 años · 612 345 678';
  readonly action = 'Editar';
}

@Component({
  imports: [PageHeader],
  template: `<app-page-header [title]="'Pacientes'" />`,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Bare {}

describe('PageHeader', () => {
  let fixture: ComponentFixture<Host>;

  beforeEach(async () => {
    TestBed.configureTestingModule({ imports: [translocoTesting()] });
    fixture = TestBed.createComponent(Host);
    await fixture.whenStable();
  });

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  it('renders the title as the only h1 of the page', async () => {
    const headings = root().querySelectorAll('h1');

    expect(headings).toHaveLength(1);
    expect(headings[0].textContent?.trim()).toBe('Ana Pérez');

    fixture.componentInstance.title.set('Sofía Gil');
    await fixture.whenStable();

    expect(root().querySelector('h1')?.textContent?.trim()).toBe('Sofía Gil');
  });

  it('shows no count unless the screen gives one', () => {
    expect(root().querySelector('.page-header__count')).toBeNull();
  });

  it.each<[number, string]>([
    [0, '0 resultados'],
    [1, '1 resultado'],
    [12, '12 resultados'],
    [12345, '12.345 resultados'],
  ])('shows %i results next to the title as «%s»', async (count, text) => {
    fixture.componentInstance.count.set(count);
    await fixture.whenStable();

    expect(root().querySelector('.page-header__count')?.textContent?.trim()).toBe(text);
  });

  it('puts the breadcrumbs in a navigation named «Migas de pan»', () => {
    const nav = root().querySelector('nav') as HTMLElement;

    expect(nav.getAttribute('aria-label')).toBe(es.layout.page.breadcrumbs);
    expect(nav.querySelector('a')?.textContent).toBe('Pacientes');
  });

  it('projects the tags and the key data next to the title', () => {
    expect(root().querySelector('.page-header__tags .tag')?.textContent).toBe('Activo');
    expect(root().querySelector('.page-header__meta .meta')?.textContent).toBe(
      '34 años · 612 345 678',
    );
  });

  it('groups the actions on the right under the name «Acciones»', () => {
    const actions = root().querySelector('.page-header__actions') as HTMLElement;

    expect(actions.getAttribute('role')).toBe('group');
    expect(actions.getAttribute('aria-label')).toBe(es.layout.page.actions);
    expect(actions.querySelector('button.primary')?.textContent).toBe('Editar');
  });

  it('leaves the slots nobody fills empty, so that they take no room', () => {
    const bare = TestBed.createComponent(Bare);
    bare.detectChanges();
    const header = bare.nativeElement as HTMLElement;

    for (const slot of [
      'nav',
      '.page-header__tags',
      '.page-header__meta',
      '.page-header__actions',
    ]) {
      expect(header.querySelector(slot)?.matches(':empty'), slot).toBe(true);
    }
    expect(header.querySelectorAll('h1')).toHaveLength(1);
  });
});
