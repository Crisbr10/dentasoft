import { ChangeDetectionStrategy, Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { es, translocoTesting } from '../../../testing/i18n';
import { HELP_ROUTE } from '../../core/auth/routes';
import { HelpFrame } from './help-frame';

@Component({
  imports: [HelpFrame],
  template: `<app-help-frame><main tabindex="-1"></main></app-help-frame>`,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {}

describe('HelpFrame', () => {
  it('jumps over the bar to the content, and links to the home of the Help', async () => {
    TestBed.configureTestingModule({
      imports: [Host, translocoTesting()],
      providers: [provideRouter([])],
    });
    const fixture = TestBed.createComponent(Host);
    const root = fixture.nativeElement as HTMLElement;
    document.body.append(root);
    await fixture.whenStable();

    const skip = root.querySelector('button');
    expect(skip?.textContent?.trim()).toBe(es.help.skip);
    skip?.click();
    expect(document.activeElement).toBe(root.querySelector('main'));
    expect(root.querySelector('.help-frame__home')?.getAttribute('href')).toBe(HELP_ROUTE);
    root.remove();
  });
});
