import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { EmptyState } from './empty-state';

@Component({
  imports: [EmptyState],
  template: `
    <app-empty-state [messageKey]="messageKey()">
      @if (withAction()) {
        <button type="button" class="add">{{ action }}</button>
      }
    </app-empty-state>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {
  readonly messageKey = signal('states.empty');
  readonly withAction = signal(false);
  readonly action = 'Añadir paciente';
}

describe('EmptyState', () => {
  let fixture: ComponentFixture<Host>;

  beforeEach(async () => {
    TestBed.configureTestingModule({ imports: [translocoTesting()] });
    fixture = TestBed.createComponent(Host);
    await fixture.whenStable();
  });

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  it('says what is missing with the text of its key, announced politely', async () => {
    const message = root().querySelector('[role="status"]') as HTMLElement;

    expect(message.textContent?.trim()).toBe(es.states.empty);

    fixture.componentInstance.messageKey.set('states.notFound');
    await fixture.whenStable();

    expect(message.textContent?.trim()).toBe(es.states.notFound);
  });

  it('offers no action unless the screen projects one', () => {
    expect(root().querySelector('button')).toBeNull();
    expect(root().querySelector('.empty-state__action')?.matches(':empty')).toBe(true);
  });

  it('shows the action the screen projects below the message', async () => {
    fixture.componentInstance.withAction.set(true);
    await fixture.whenStable();

    expect(root().querySelector('.empty-state__action .add')?.textContent).toBe('Añadir paciente');
  });
});
