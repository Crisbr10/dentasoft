import { HttpClient } from '@angular/common/http';
import { EnvironmentProviders, Injectable, inject, provideAppInitializer } from '@angular/core';
import { firstValueFrom } from 'rxjs';

/**
 * Public URLs of this deployment. They are never written in the code: the build writes
 * them to config.json from DENTASOFT_URLS_API, DENTASOFT_URLS_AUTH and
 * DENTASOFT_S3_PUBLIC_ENDPOINT (ADR 0006, ADR 0034).
 */
export interface RuntimeConfig {
  readonly apiUrl: string;
  readonly authUrl: string;
  /** Where documents are downloaded from: the only origin the document viewer shows. */
  readonly storageUrl: string;
}

export const RUNTIME_CONFIG_FILE = 'config.json';

@Injectable({ providedIn: 'root' })
export class RuntimeConfigStore {
  private readonly http = inject(HttpClient);
  // Set once at startup and never changed afterwards, so it is a plain field.
  private current: RuntimeConfig | null = null;

  /** The loaded configuration. Available once the app has started. */
  get config(): RuntimeConfig {
    if (!this.current) {
      throw new Error('Runtime configuration is not loaded');
    }
    return this.current;
  }

  /** The configuration, or null while config.json is still being read. */
  peek(): RuntimeConfig | null {
    return this.current;
  }

  private loading: Promise<RuntimeConfig> | null = null;

  /** Reads config.json once; later calls, such as the login setup's, wait for the same read. */
  load(): Promise<RuntimeConfig> {
    this.loading ??= firstValueFrom(this.http.get<unknown>(RUNTIME_CONFIG_FILE)).then((raw) => {
      this.current = parseRuntimeConfig(raw);
      return this.current;
    });
    return this.loading;
  }
}

export function parseRuntimeConfig(raw: unknown): RuntimeConfig {
  if (typeof raw !== 'object' || raw === null) {
    throw new Error(`${RUNTIME_CONFIG_FILE} is not a JSON object`);
  }
  const values = raw as Record<string, unknown>;
  return {
    apiUrl: requireUrl(values, 'apiUrl'),
    authUrl: requireUrl(values, 'authUrl'),
    storageUrl: requireUrl(values, 'storageUrl'),
  };
}

function requireUrl(values: Record<string, unknown>, key: keyof RuntimeConfig): string {
  const value = values[key];
  const url = typeof value === 'string' && URL.canParse(value) ? new URL(value) : null;
  if (!url || (url.protocol !== 'https:' && url.protocol !== 'http:')) {
    throw new Error(`${RUNTIME_CONFIG_FILE}: ${key} must be an absolute http(s) URL`);
  }
  return (value as string).replace(/\/+$/, '');
}

/** Loads config.json before the app starts; the app does not start without it. */
export function provideRuntimeConfig(): EnvironmentProviders {
  return provideAppInitializer(async () => {
    await inject(RuntimeConfigStore).load();
  });
}
