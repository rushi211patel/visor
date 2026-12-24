import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdirSync, writeFileSync } from 'node:fs';
import test from 'node:test';
import { crc32, gunzipSync } from 'node:zlib';
import { entries, pack } from '../release/pack.mjs';

/** A zip file with stored entries, which is what an APK looks like. */
function zip(files) {
  const parts = [], list = [];
  let at = 0;
  for (const [name, bytes] of Object.entries(files)) {
    const local = Buffer.alloc(30 + name.length), central = Buffer.alloc(46 + name.length);
    local.writeUInt32LE(0x04034b50, 0); local.writeUInt32LE(crc32(bytes), 14); local.writeUInt32LE(bytes.length, 18); local.writeUInt32LE(bytes.length, 22); local.writeUInt16LE(name.length, 26); local.write(name, 30);
    central.writeUInt32LE(0x02014b50, 0); central.writeUInt32LE(crc32(bytes), 16); central.writeUInt32LE(bytes.length, 20); central.writeUInt32LE(bytes.length, 24); central.writeUInt16LE(name.length, 28); central.writeUInt32LE(at, 42); central.write(name, 46);
    parts.push(local, bytes); list.push(central); at += local.length + bytes.length;
  }
  const middle = Buffer.concat(list), end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50, 0); end.writeUInt16LE(list.length, 8); end.writeUInt16LE(list.length, 10); end.writeUInt32LE(middle.length, 12); end.writeUInt32LE(at, 16);
  return Buffer.concat([...parts, middle, end]);
}

function unpack(update, old) {
  const from = gunzipSync(update), out = [];
  for (let at = 0; ;) {
    const kind = from[at++];
    if (kind === 0) return Buffer.concat(out);
    const first = Number(from.readBigInt64BE(at)); at += 8;
    if (kind === 1) { const size = Number(from.readBigInt64BE(at)); at += 8; out.push(old.subarray(first, first + size)); } else { out.push(from.subarray(at, at + first)); at += first; }
  }
}

// The same bytes on every run, but nothing that gzip could make smaller.
const noise = (size, seed) => Buffer.concat(Array.from({ length: Math.ceil(size / 32) }, (_, i) => createHash('sha256').update(seed + i).digest())).subarray(0, size);
const engine = noise(300_000, 'engine');
const old = zip({ 'lib/engine.so': engine, 'classes.dex': noise(9000, 'one'), 'icon.png': noise(700, 'icon') });
const next = zip({ 'classes.dex': noise(9500, 'two'), 'new.xml': noise(40, 'new'), 'lib/engine.so': engine, 'icon.png': noise(700, 'icon') });

test('the contents of an app are found', () => assert.deepEqual(entries(old).map(entry => entry.size), [300_000, 9000, 700]));

test('a small update holds only what changed and gives exactly the new app', () => {
  const small = pack(next, old);
  assert.ok(small.length < 12_000, `${small.length} bytes`);
  assert.ok(unpack(small, old).equals(next));
  // The test of the phone's side reads these.
  const folder = new URL('../app/build/update-test/', import.meta.url);
  mkdirSync(folder, { recursive: true });
  for (const [name, bytes] of Object.entries({ old, next, small, whole: pack(next) })) writeFileSync(new URL(name, folder), bytes);
});

test('the whole update needs no earlier app', () => assert.ok(unpack(pack(next), Buffer.alloc(0)).equals(next)));
