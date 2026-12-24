// Makes the files that Visor on the phone looks for: version.json, the whole app, and one small file for each
// earlier version that holds only what changed. Updates.kt reads them.
//
// The files are named after the app: visor-whole.update for Visor.apk.
//
//   node release/pack.mjs <Visor.apk> <code> <name> <folder for the files> <notes.txt> [<code>=<earlier.apk> ...]
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';
import { basename, join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { gzipSync } from 'node:zlib';

const [END, KEEP, NEW] = [0, 1, 2];
const SMALLEST_MATCH = 64;

/** The contents of an APK, which is a zip file: where the bytes of each entry are. */
export function entries(apk) {
  let end = apk.length - 22;
  while (end >= 0 && apk.readUInt32LE(end) !== 0x06054b50) end--;
  if (end < 0) return [];
  const list = [];
  for (let count = apk.readUInt16LE(end + 10), at = apk.readUInt32LE(end + 16); count > 0; count--) {
    const [crc, size] = [apk.readUInt32LE(at + 16), apk.readUInt32LE(at + 20)];
    const local = apk.readUInt32LE(at + 42);
    const start = local + 30 + apk.readUInt16LE(local + 26) + apk.readUInt16LE(local + 28);
    list.push({ key: crc + ':' + size, start, size });
    at += 46 + apk.readUInt16LE(at + 28) + apk.readUInt16LE(at + 30) + apk.readUInt16LE(at + 32);
  }
  return list.sort((a, b) => a.start - b.start);
}

const long = value => { const bytes = Buffer.alloc(8); bytes.writeBigInt64BE(BigInt(value)); return bytes; };

/** Everything in [next] that [old] does not have, and where to find the rest. Without [old], all of it. */
export function pack(next, old = Buffer.alloc(0)) {
  const known = new Map(old.length ? entries(old).map(entry => [entry.key, entry]) : []);
  const pieces = [];
  let done = 0;
  const add = until => { if (until > done) pieces.push(Buffer.of(NEW), long(until - done), next.subarray(done, until)); done = until; };
  for (const { key, start, size } of known.size ? entries(next) : []) {
    const same = known.get(key);
    if (!same || size < SMALLEST_MATCH || start < done || next.compare(old, same.start, same.start + size, start, start + size) !== 0) continue;
    add(start);
    pieces.push(Buffer.of(KEEP), long(same.start), long(size));
    done = start + size;
  }
  add(next.length);
  pieces.push(Buffer.of(END));
  return gzipSync(Buffer.concat(pieces), { level: 9 });
}

function main([apkFile, code, name, folder, notesFile, ...earlier]) {
  const apk = readFileSync(apkFile), app = basename(apkFile, '.apk').toLowerCase();
  const save = (file, bytes) => { writeFileSync(join(folder, file), bytes); return { file, size: bytes.length }; };
  const version = {
    code: Number(code), name, size: apk.length, sha256: createHash('sha256').update(apk).digest('hex'),
    notes: readFileSync(notesFile, 'utf8').split('\n').map(line => line.trim()).filter(Boolean),
    whole: save(`${app}-whole.update`, pack(apk)), from: {},
  };
  for (const [from, file] of earlier.map(value => value.split('='))) {
    const small = pack(apk, readFileSync(file));
    // A small file that is not small gains nothing.
    if (small.length < version.whole.size * 0.8) version.from[from] = save(`${app}-from-${from}.update`, small);
  }
  writeFileSync(join(folder, 'version.json'), JSON.stringify(version, null, 2));
  console.log(JSON.stringify(version, null, 2));
}

if (import.meta.url === pathToFileURL(process.argv[1]).href) main(process.argv.slice(2));
