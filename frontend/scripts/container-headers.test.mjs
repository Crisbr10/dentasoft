// The container image (Dockerfile, docker/Caddyfile) and Vercel (vercel.json) serve the same
// app, so they must send the same security headers and fall back to index.html for the same
// paths. These tests read both files and fail when one changes without the other.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { describe, it } from 'node:test';
import { fileURLToPath } from 'node:url';

import { buildMetaCsp } from './csp.mjs';

const ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const CADDYFILE = readFileSync(resolve(ROOT, 'docker', 'Caddyfile'), 'utf8');
const VERCEL = JSON.parse(readFileSync(resolve(ROOT, 'vercel.json'), 'utf8'));

const CONFIG = {
  apiUrl: 'https://api.dentasoft.test',
  authUrl: 'https://auth.dentasoft.test',
  storageUrl: 'https://s3.dentasoft.test',
};
const CONNECT_SRC_VARIABLE = '{$DENTASOFT_CSP_CONNECT_SRC}';
const STORAGE_SRC_VARIABLE = '{$DENTASOFT_CSP_STORAGE_SRC}';
// Only a response header can carry these two directives (see csp.mjs).
const HEADER_ONLY_DIRECTIVES = "; frame-ancestors 'none'; upgrade-insecure-requests";
// Strict-Transport-Security belongs to whoever terminates TLS: the reverse proxy, not this image.
const NOT_IN_THE_IMAGE = ['Content-Security-Policy', 'Strict-Transport-Security'];

/** The headers of the global `header { … }` block of the Caddyfile, as [name, value] pairs. */
function caddyHeaders() {
  const block = /^\theader \{\n([\s\S]*?)^\t\}/m.exec(CADDYFILE);
  assert.ok(block, 'the Caddyfile has a global header block');
  return block[1]
    .split('\n')
    .map((line) => line.trim())
    .filter(Boolean)
    .map((line) => {
      const quoted = /^(\S+) "(.*)"$/.exec(line);
      return quoted ? [quoted[1], quoted[2]] : [line, ''];
    });
}

function vercelHeaders() {
  return VERCEL.headers.find((rule) => rule.source === '/(.*)').headers;
}

describe('frontend image headers', () => {
  it('sends the policy of the build, limited to the origins of the container', () => {
    const policy = new Map(caddyHeaders()).get('Content-Security-Policy');
    assert.ok(policy.includes(`connect-src 'self' ${CONNECT_SRC_VARIABLE};`));
    const origins = `${new URL(CONFIG.apiUrl).origin} ${new URL(CONFIG.authUrl).origin}`;
    assert.equal(
      policy
        .replace(CONNECT_SRC_VARIABLE, origins)
        .replaceAll(STORAGE_SRC_VARIABLE, new URL(CONFIG.storageUrl).origin),
      buildMetaCsp(CONFIG) + HEADER_ONLY_DIRECTIVES,
    );
  });

  it('opens the document downloads in img-src and frame-src only', () => {
    const policy = new Map(caddyHeaders()).get('Content-Security-Policy');
    const withStorage = policy
      .split('; ')
      .filter((directive) => directive.includes(STORAGE_SRC_VARIABLE))
      .map((directive) => directive.split(' ')[0]);
    assert.deepEqual(withStorage, ['img-src', 'frame-src']);
  });

  it('has the same policy as Vercel, where no directive can name the origins', () => {
    const vercelPolicy = vercelHeaders().find(
      (header) => header.key === 'Content-Security-Policy',
    ).value;
    const policy = new Map(caddyHeaders()).get('Content-Security-Policy');
    assert.equal(
      policy.replace(CONNECT_SRC_VARIABLE, 'https:').replaceAll(STORAGE_SRC_VARIABLE, 'https:'),
      vercelPolicy,
    );
  });

  it('sends every other security header of Vercel with the same value', () => {
    const headers = new Map(caddyHeaders());
    const expected = vercelHeaders().filter((header) => !NOT_IN_THE_IMAGE.includes(header.key));
    assert.ok(expected.length >= 6);
    for (const { key, value } of expected) {
      assert.equal(headers.get(key), value, key);
    }
  });

  it('leaves Strict-Transport-Security to the reverse proxy and hides the server software', () => {
    const headers = new Map(caddyHeaders());
    assert.equal(headers.has('Strict-Transport-Security'), false);
    assert.equal(headers.has('-Server'), true);
  });

  it('answers index.html for the same paths as Vercel', () => {
    const extensions = (pattern) => /\\\.\(\?:([^)]+)\)\$/.exec(pattern)?.[1];
    const vercel = extensions(VERCEL.rewrites[0].source);
    const caddy = extensions(/^\t@asset path_regexp (.+)$/m.exec(CADDYFILE)[1]);
    assert.ok(vercel);
    assert.equal(caddy, vercel);
  });

  it('caches the hashed files like Vercel and never config.json', () => {
    const immutable = VERCEL.headers
      .filter((rule) => rule.headers.some((header) => header.value.includes('immutable')))
      .flatMap((rule) => rule.headers.map((header) => header.value));
    assert.deepEqual([...new Set(immutable)], ['public, max-age=31536000, immutable']);
    assert.match(
      CADDYFILE,
      /header @immutable Cache-Control "public, max-age=31536000, immutable"/,
    );
    assert.match(
      CADDYFILE,
      /handle \/config\.json \{[^}]*header Cache-Control "no-cache"[^}]*respond/,
    );
  });

  it('takes every value from the container, never from a domain written in the file', () => {
    assert.doesNotMatch(CADDYFILE, /https?:\/\//);
    assert.match(CADDYFILE, /"apiUrl":"\{\$DENTASOFT_CONFIG_API_URL\}"/);
    assert.match(CADDYFILE, /"authUrl":"\{\$DENTASOFT_CONFIG_AUTH_URL\}"/);
    assert.match(CADDYFILE, /"storageUrl":"\{\$DENTASOFT_CONFIG_STORAGE_URL\}"/);
  });
});
