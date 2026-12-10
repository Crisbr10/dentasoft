import { ComponentFixture, TestBed } from '@angular/core/testing';

import { es, translocoTesting } from '../../../testing/i18n';
import { VersionConflictNotice } from './version-conflict-notice';

describe('VersionConflictNotice', () => {
  let fixture: ComponentFixture<VersionConflictNotice>;
  let reloads: number;

  beforeEach(async () => {
    TestBed.configureTestingModule({ imports: [VersionConflictNotice, translocoTesting()] });
    fixture = TestBed.createComponent(VersionConflictNotice);
    reloads = 0;
    fixture.componentInstance.reload.subscribe(() => reloads++);
    await fixture.whenStable();
  });

  function root(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function button(): HTMLButtonElement {
    return root().querySelector('button') as HTMLButtonElement;
  }

  it('is an error: role="alert", so it is announced at once, with its title and what to do', () => {
    const notice = root().querySelector('app-alert [role="alert"]') as HTMLElement;

    expect(notice).not.toBeNull();
    expect(root().querySelector('[role="status"]')).toBeNull();
    expect(notice.textContent).toContain(es.patients.conflict.title);
    expect(notice.textContent).toContain(es.patients.conflict.detail);
  });

  it('asks to reload with its button, which waits while the reload is going on', async () => {
    expect(button().textContent?.trim()).toBe(es.patients.conflict.reload);
    expect(button().type).toBe('button');
    expect(button().disabled).toBe(false);

    button().click();
    expect(reloads).toBe(1);

    fixture.componentRef.setInput('reloading', true);
    await fixture.whenStable();
    expect(button().disabled).toBe(true);
  });
});
