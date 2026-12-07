import { bootstrapApplication } from '@angular/platform-browser';

import { App } from './app/app';
import { appConfig } from './app/app.config';

// A failed start happens before any patient data is loaded: the whole error helps to fix it.
// eslint-disable-next-line no-console -- startup errors only, never data the app has read.
bootstrapApplication(App, appConfig).catch((err: unknown) => console.error(err));
