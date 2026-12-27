// The browser engine loads the finder anew only when the number in its manifest goes up. A change to its files without
// that reaches nobody who has Visor already. This notes the files as they were for the number that they have.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync, readdirSync } from 'node:fs';

const folder = new URL('../app/src/main/assets/finder/', import.meta.url);
const noted = JSON.parse(readFileSync(new URL('finder-version.json', import.meta.url), 'utf8'));

test('a change to the finder comes with a new version number', () => {
  const hash = createHash('sha256');
  // Line ends differ from computer to computer and are no change.
  for (const name of readdirSync(folder).sort()) if (name !== 'manifest.json') hash.update(name + '\n' + readFileSync(new URL(name, folder), 'utf8').replace(/\r\n/g, '\n'));
  const { version } = JSON.parse(readFileSync(new URL('manifest.json', folder), 'utf8'));
  const now = { version, files: hash.digest('hex').slice(0, 16) };
  const advice = `Raise "version" in the finder's manifest.json, then write ${JSON.stringify(now)} into tests/finder-version.json.`;
  if (now.files !== noted.files) assert.notEqual(now.version, noted.version, advice);
  assert.deepEqual(now, noted, advice);
});
