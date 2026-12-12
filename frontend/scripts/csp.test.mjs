import assert from 'node:assert/strict';
import { describe, it } from 'node:test';

import { buildMetaCsp, injectMetaCsp } from './csp.mjs';

const CONFIG = {
  apiUrl: 'https://api.dentasoft.test/base',
  authUrl: 'https://auth.dentasoft.test',
  storageUrl: 'https://s3.dentasoft.test:8443/bucket',
};

/** The policy as a map of directive name to its sources. */
function directives(policy) {
  return new Map(
    policy.split('; ').map((directive) => {
      const [name, ...sources] = directive.split(' ');
      return [name, sources];
    }),
  );
}

const INDEX = `<!doctype html>
<html lang="es">
<head>
  <meta charset="utf-8">
  <link rel="stylesheet" href="styles.css">
</head>
<body><script src="main.js" type="module"></script></body>
</html>`;

describe('buildMetaCsp', () => {
  it('limits connect-src to the origins of this build', () => {
    const policy = buildMetaCsp(CONFIG);
    assert.match(
      policy,
      /connect-src 'self' https:\/\/api\.dentasoft\.test https:\/\/auth\.dentasoft\.test;/,
    );
    assert.match(policy, /script-src 'self';/);
    assert.match(policy, /object-src 'none';/);
  });

  it('allows frames only from the document downloads: the PDF viewer', () => {
    assert.deepEqual(directives(buildMetaCsp(CONFIG)).get('frame-src'), [
      'https://s3.dentasoft.test:8443',
    ]);
  });

  it('allows images from the document downloads, besides its own and data: URLs', () => {
    assert.deepEqual(directives(buildMetaCsp(CONFIG)).get('img-src'), [
      "'self'",
      'data:',
      'https://s3.dentasoft.test:8443',
    ]);
  });

  it('names the document downloads in img-src and frame-src only, as an origin', () => {
    const policy = directives(buildMetaCsp(CONFIG));
    const withStorage = [...policy]
      .filter(([, sources]) => sources.some((source) => source.includes('s3.dentasoft.test')))
      .map(([name]) => name);
    assert.deepEqual(withStorage, ['img-src', 'frame-src']);
    assert.deepEqual(policy.get('default-src'), ["'self'"]);
    assert.deepEqual(policy.get('object-src'), ["'none'"]);
    assert.doesNotMatch(buildMetaCsp(CONFIG), /\/bucket/);
  });

  it('adds the document downloads to img-src and frame-src only, even on the API origin', () => {
    // The origin is also in connect-src then, because it is the API's, never because of the downloads.
    const policy = directives(
      buildMetaCsp({
        apiUrl: 'https://dentasoft.test/api',
        authUrl: 'https://auth.dentasoft.test',
        storageUrl: 'https://dentasoft.test/s3',
      }),
    );
    assert.deepEqual(policy.get('connect-src'), [
      "'self'",
      'https://dentasoft.test',
      'https://auth.dentasoft.test',
    ]);
    assert.deepEqual(policy.get('img-src'), ["'self'", 'data:', 'https://dentasoft.test']);
    assert.deepEqual(policy.get('frame-src'), ['https://dentasoft.test']);
  });

  it('lists a shared origin once', () => {
    const policy = buildMetaCsp({
      apiUrl: 'https://dentasoft.test/api',
      authUrl: 'https://dentasoft.test/auth',
      storageUrl: 'https://s3.dentasoft.test',
    });
    assert.match(policy, /connect-src 'self' https:\/\/dentasoft\.test;/);
  });

  it('changes with the variables of the build', () => {
    const policy = buildMetaCsp({
      apiUrl: 'https://api.other.test',
      authUrl: 'https://auth.other.test',
      storageUrl: 'https://files.other.test',
    });
    assert.match(
      policy,
      /connect-src 'self' https:\/\/api\.other\.test https:\/\/auth\.other\.test;/,
    );
    assert.match(policy, /frame-src https:\/\/files\.other\.test;/);
    assert.doesNotMatch(policy, /dentasoft\.test/);
  });
});

describe('injectMetaCsp', () => {
  it('puts the policy first in <head>, before any <script> or <link>', () => {
    const html = injectMetaCsp(INDEX, buildMetaCsp(CONFIG));
    const head = html.slice(html.indexOf('<head>') + '<head>'.length);
    assert.match(head.trimStart(), /^<meta http-equiv="Content-Security-Policy" content="[^"]+">/);
    assert.ok(html.indexOf('Content-Security-Policy') < html.indexOf('<link'));
    assert.ok(html.indexOf('Content-Security-Policy') < html.indexOf('<script'));
  });

  it('refuses to add a second policy', () => {
    const html = injectMetaCsp(INDEX, buildMetaCsp(CONFIG));
    assert.throws(() => injectMetaCsp(html, buildMetaCsp(CONFIG)), /already has/);
  });

  it('escapes the policy so it cannot close the content attribute', () => {
    const html = injectMetaCsp(INDEX, `default-src 'self' "x" &y`);
    assert.match(html, /content="default-src 'self' &quot;x&quot; &amp;y">/);
  });

  it('fails when there is no <head>', () => {
    assert.throws(() => injectMetaCsp('<html></html>', 'default-src'), /no <head>/);
  });
});
