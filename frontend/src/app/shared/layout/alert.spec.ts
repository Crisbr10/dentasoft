import { ChangeDetectionStrategy, Component, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MatIconTestingModule } from '@angular/material/icon/testing';

import { Alert, AlertKind } from './alert';

@Component({
  imports: [Alert],
  template: `<app-alert><span class="bare"></span></app-alert>`,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Bare {}

@Component({
  imports: [Alert],
  template: `
    <app-alert [kind]="kind()" [title]="title()">
      @if (text(); as text) {
        {{ text }}
      }
    </app-alert>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class Host {
  readonly kind = signal<AlertKind>('info');
  readonly title = signal<string | undefined>(undefined);
  readonly text = signal('Cambios guardados');
}

@Component({
  imports: [Alert],
  template: `<app-alert kind="warning" [live]="false"><span class="bare"></span></app-alert>`,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
class PartOfTheText {}

describe('Alert', () => {
  it('is not announced when it is part of the text of the page', () => {
    const text = TestBed.createComponent(PartOfTheText);
    text.detectChanges();
    const notice = (text.nativeElement as HTMLElement).querySelector('.alert');
    expect(notice?.querySelector('.bare')).not.toBeNull();
    expect(notice?.hasAttribute('role')).toBe(false);
  });

  let fixture: ComponentFixture<Host>;

  beforeEach(async () => {
    TestBed.configureTestingModule({ imports: [MatIconTestingModule] });
    fixture = TestBed.createComponent(Host);
    await fixture.whenStable();
  });

  function alert(): HTMLElement {
    return (fixture.nativeElement as HTMLElement).querySelector('.alert') as HTMLElement;
  }

  function icon(): HTMLElement {
    return (fixture.nativeElement as HTMLElement).querySelector('mat-icon') as HTMLElement;
  }

  async function show(kind: AlertKind): Promise<void> {
    fixture.componentInstance.kind.set(kind);
    await fixture.whenStable();
  }

  it('shows the text the screen projects', () => {
    expect(alert().textContent?.trim()).toBe('Cambios guardados');
  });

  it('is an info notice by default, announced as a status', () => {
    const bare = TestBed.createComponent(Bare);
    bare.detectChanges();
    const notice = (bare.nativeElement as HTMLElement).querySelector('.alert') as HTMLElement;

    expect(notice.classList.contains('alert--info')).toBe(true);
    expect(notice.getAttribute('role')).toBe('status');
  });

  it.each<AlertKind>(['success', 'info', 'warning'])(
    'announces a %s notice as a status',
    async (kind) => {
      await show(kind);

      expect(alert().classList.contains(`alert--${kind}`)).toBe(true);
      expect(alert().getAttribute('role')).toBe('status');
    },
  );

  it('announces an error as an alert', async () => {
    await show('error');

    expect(alert().classList.contains('alert--error')).toBe(true);
    expect(alert().getAttribute('role')).toBe('alert');
  });

  it('shows its title above the text', async () => {
    fixture.componentInstance.title.set('Datos modificados');
    await fixture.whenStable();

    expect(alert().querySelector('.alert__title')?.textContent?.trim()).toBe('Datos modificados');
    expect(alert().textContent).toContain('Cambios guardados');
  });

  it('leaves no box when it has nothing to say, and fills the same live region later', async () => {
    const region = alert();
    fixture.componentInstance.text.set('');
    await fixture.whenStable();

    expect(alert()).toBe(region);
    expect(region.matches(':empty')).toBe(true);
    expect(region.getAttribute('role')).toBe('status');

    fixture.componentInstance.text.set('Gabinete guardado');
    await fixture.whenStable();

    expect(alert()).toBe(region);
    expect(region.textContent?.trim()).toBe('Gabinete guardado');
  });

  it.each<[AlertKind, string]>([
    ['info', 'info'],
    ['warning', 'warning'],
    ['error', 'error'],
    ['success', 'check-circle'],
  ])(
    'shows the %s icon, hidden from screen readers and outside the live region',
    async (kind, name) => {
      await show(kind);

      expect(icon().getAttribute('data-mat-icon-name')).toBe(name);
      expect(icon().getAttribute('aria-hidden')).toBe('true');
      expect(alert().contains(icon())).toBe(false);
      expect(alert().textContent?.trim()).toBe('Cambios guardados');
    },
  );

  it('hides its icon while it has nothing to say', async () => {
    expect(getComputedStyle(icon()).display).not.toBe('none');

    fixture.componentInstance.text.set('');
    await fixture.whenStable();

    expect(getComputedStyle(icon()).display).toBe('none');
  });
});
