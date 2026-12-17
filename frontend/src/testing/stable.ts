import { ComponentFixture } from '@angular/core/testing';

/**
 * Waits for the view, also with a fake `setTimeout`. Angular schedules change detection with a
 * timer that races an animation frame; when the timer is fake and no real frame comes, as in the
 * CI, a bare `whenStable` never ends. So a test that fakes `setTimeout` fakes
 * `requestAnimationFrame` and `cancelAnimationFrame` too, and waits with this function, which runs
 * the timers already due. The clock stays still, so a test can measure its waits to the millisecond.
 */
export async function stable(fixture: ComponentFixture<unknown>): Promise<void> {
  let done = false;
  const view = fixture.whenStable().then(() => (done = true));
  if (vi.isFakeTimers()) {
    for (let turn = 0; !done && turn < 30; turn++) {
      await vi.advanceTimersByTimeAsync(0);
    }
    if (!done) {
      throw new Error('The view was not stable after 30 turns');
    }
  }
  await view;
}
