import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { ActionBar } from './action-bar';

@Component({
  imports: [ActionBar],
  template: `
    <app-action-bar [labelKey]="labelKey()">
      <button type="button" class="cancel">{{ cancel }}</button>
      <button type="submit" class="save">{{ save }}</button>
    </app-action-bar>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {
  readonly labelKey = signal<string | undefined>(undefined);
  readonly cancel = 'Cancelar';
  readonly save = 'Guardar cambios';
}

describe('ActionBar', () => {
  let fixture: ComponentFixture<Host>;

  beforeEach(async () => {
    TestBed.configureTestingModule({ imports: [translocoTesting()] });
    fixture = TestBed.createComponent(Host);
    await fixture.whenStable();
  });

  function region(): HTMLElement {
    return (fixture.nativeElement as HTMLElement).querySelector('[role="region"]') as HTMLElement;
  }

  it('is a region with a name', () => {
    expect(region().getAttribute('aria-label')).toBe(es.layout.page.actionBar);
  });

  it('takes the name the form gives it', async () => {
    fixture.componentInstance.labelKey.set('layout.page.actions');
    await fixture.whenStable();

    expect(region().getAttribute('aria-label')).toBe(es.layout.page.actions);
  });

  it('keeps the buttons in the order the form wrote them, so the main one comes last', () => {
    const labels = Array.from(region().querySelectorAll('button')).map((button) =>
      button.textContent?.trim(),
    );

    expect(labels).toEqual(['Cancelar', 'Guardar cambios']);
  });
});
