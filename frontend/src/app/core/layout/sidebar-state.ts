import { Injectable, signal } from '@angular/core';

/** Where the choice is kept: a flag of the interface, with nothing of the user or the clinic. */
export const SIDEBAR_COLLAPSED_KEY = 'dentasoft.sidebarCollapsed';

/**
 * Whether the side menu is folded into the bar of icons (DESIGN.md «Maquetación», «Marco»). The
 * choice is remembered on this device in localStorage: it is a preference of the screen and holds
 * no personal data. A browser that refuses the storage only loses the memory.
 */
@Injectable({ providedIn: 'root' })
export class SidebarState {
  private readonly state = signal(this.read());
  readonly collapsed = this.state.asReadonly();

  toggle(): void {
    const collapsed = !this.state();
    this.state.set(collapsed);
    try {
      localStorage.setItem(SIDEBAR_COLLAPSED_KEY, String(collapsed));
    } catch {
      // Storage refused or full: the menu still changes, it just is not remembered.
    }
  }

  private read(): boolean {
    try {
      return localStorage.getItem(SIDEBAR_COLLAPSED_KEY) === 'true';
    } catch {
      return false;
    }
  }
}
