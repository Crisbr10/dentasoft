import { Provider } from '@angular/core';
import {
  MAT_RIPPLE_GLOBAL_OPTIONS,
  MATERIAL_ANIMATIONS,
  RippleGlobalOptions,
} from '@angular/material/core';
import {
  MAT_FORM_FIELD_DEFAULT_OPTIONS,
  MatFormFieldDefaultOptions,
} from '@angular/material/form-field';

/**
 * Behaviour of Angular Material required by the design system (DESIGN.md): no ripple and no
 * Material animations («Motion & Micro-interaction»), so dialogs, menus, panels and snack bars
 * appear without moving, and outlined form fields («Components»). The shapes, colours and density
 * are in styles.scss.
 */
export function provideTheme(): Provider[] {
  return [
    {
      provide: MAT_RIPPLE_GLOBAL_OPTIONS,
      useValue: { disabled: true } satisfies RippleGlobalOptions,
    },
    { provide: MATERIAL_ANIMATIONS, useValue: { animationsDisabled: true } },
    {
      provide: MAT_FORM_FIELD_DEFAULT_OPTIONS,
      useValue: { appearance: 'outline' } satisfies MatFormFieldDefaultOptions,
    },
  ];
}
