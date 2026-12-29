import { Signal, effect, untracked } from '@angular/core';

/**
 * Runs `action` each time a part of the page is shown again after being hidden, never the first
 * time. To be called while the component is created.
 */
export function onReturn(active: Signal<boolean>, action: () => void): void {
  let hidden = false;
  effect(() => {
    if (!active()) {
      hidden = true;
    } else if (hidden) {
      hidden = false;
      untracked(action);
    }
  });
}
