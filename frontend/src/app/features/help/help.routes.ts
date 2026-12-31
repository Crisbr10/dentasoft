import { Routes } from '@angular/router';

import { HelpHome } from './help-home';
import { HelpPage } from './help-page';

/** The Help (M00-T25), in one download: from the home, only the guides are left to fetch. */
export const HELP_ROUTES: Routes = [
  { path: '', component: HelpHome },
  { path: ':guia', component: HelpPage },
];
