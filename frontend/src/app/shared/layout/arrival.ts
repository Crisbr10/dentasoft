import { ElementRef, Injector, afterNextRender, inject } from '@angular/core';
import { Router } from '@angular/router';

/** Moves the focus to a title, which takes it only from here and never with the keyboard. */
export function focusTitle(title: HTMLElement | null): void {
  title?.setAttribute('tabindex', '-1');
  title?.focus({ preventScroll: true });
}

/** Goes to a block of the page: to its title, past the blocks above it. */
export function goToBlock(block: HTMLElement): void {
  focusTitle(block.querySelector<HTMLElement>('h3'));
  block.scrollIntoView();
}

/**
 * For a block of a page that links point at with a fragment: to its title, past the blocks above
 * it. To be called while the component is created; it returns what to call once the block has its
 * content, which does nothing when the address has another fragment or none.
 */
export function arrivalAt(fragment: string): () => void {
  const router = inject(Router);
  const host = inject<ElementRef<HTMLElement>>(ElementRef);
  const injector = inject(Injector);
  return () => {
    if (router.parseUrl(router.url).fragment !== fragment) {
      return;
    }
    afterNextRender(
      () => {
        goToBlock(host.nativeElement);
      },
      { injector },
    );
  };
}
