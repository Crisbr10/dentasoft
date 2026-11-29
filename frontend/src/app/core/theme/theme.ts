import { Provider } from '@angular/core';
import {
  MAT_RIPPLE_GLOBAL_OPTIONS,
  MATERIAL_ANIMATIONS,
  RippleGlobalOptions,
} from '@angular/material/core';

/**
 * Behaviour of Angular Material required by the design system (DESIGN.md, «Motion &
 * Micro-interaction»): no ripple and no Material animations, so dialogs, menus, panels and
 * snack bars appear without moving. The shapes, colours and density are in styles.scss.
 */
export function provideTheme(): Provider[] {
  return [
    {
      provide: MAT_RIPPLE_GLOBAL_OPTIONS,
      useValue: { disabled: true } satisfies RippleGlobalOptions,
    },
    { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
  ];
}
