// The documents screen checks a file's size before uploading it, with MAX_UPLOAD_MEGABYTES
// (src/app/features/documents/document-rules.ts). The backend refuses anything larger than
// dentasoft.documents.max-size (backend application.yml). This test fails when the two differ, so
// the screen never refuses what the backend accepts, nor sends what it refuses.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { describe, it } from 'node:test';
import { fileURLToPath } from 'node:url';

const FRONTEND = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const RULES = readFileSync(
  resolve(FRONTEND, 'src', 'app', 'features', 'documents', 'document-rules.ts'),
  'utf8',
);
const APPLICATION = readFileSync(
  resolve(FRONTEND, '..', 'backend', 'src', 'main', 'resources', 'application.yml'),
  'utf8',
);

describe('largest document', () => {
  it('is the same in the documents screen and in the backend', () => {
    const screen = /export const MAX_UPLOAD_MEGABYTES = (\d+);/.exec(RULES);
    const backend = /^\s+max-size: \$\{DENTASOFT_DOCUMENTS_MAX_SIZE:(\d+)MB\}$/m.exec(APPLICATION);
    assert.ok(screen, 'document-rules.ts declares MAX_UPLOAD_MEGABYTES as a number');
    assert.ok(backend, 'application.yml sets dentasoft.documents.max-size in MB');
    assert.equal(Number(screen[1]), Number(backend[1]));
  });
});
