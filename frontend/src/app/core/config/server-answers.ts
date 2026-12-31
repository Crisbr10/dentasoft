import { RUNTIME_CONFIG_FILE } from './runtime-config';

/**
 * Whether the server of the application answers now. When it does and one of its files still cannot
 * be downloaded, a new version was deployed with the tab open and the file is gone.
 */
export async function serverAnswers(): Promise<boolean> {
  try {
    return (await fetch(RUNTIME_CONFIG_FILE, { cache: 'no-store' })).ok;
  } catch {
    return false;
  }
}
