import { Router } from '@angular/router';

/**
 * The route of the screen that is open, with the names of its parameters and not their values:
 * `/pacientes/:id`. It is how the index of the guide calls it (docs/guia/README.md).
 */
export function currentScreen(router: Router): string {
  const parts: string[] = [];
  let route = router.routerState.snapshot.root.firstChild;
  while (route) {
    if (route.routeConfig?.path) {
      parts.push(route.routeConfig.path);
    }
    route = route.firstChild;
  }
  return `/${parts.join('/')}`;
}
