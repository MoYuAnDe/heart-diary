// Fresh Linux test container only. The runtime and publication are tmpfs.
import assert from 'node:assert/strict';
import {randomBytes, createHash} from 'node:crypto';
import fs from 'node:fs';
import {openDatabase} from '../../src/db/worker.mjs';
import {generateVariants} from '../../src/media/variants.mjs';

const schemaVersion = Number(process.argv[2]);
assert.ok([1, 6, 10, 19].includes(schemaVersion));
assert.equal(process.getuid(), 0);
assert.equal(fs.readdirSync('/publication').length, 0);
assert.equal(fs.readdirSync('/runtime').length, 0);
const base = '/runtime/roots/business-b';
const publication = {
  protocolVersion: 1, publicationId: 'arch03-test', parentPublicationId: null, dataRootId: 'business-b',
  datasetEpoch: 'arch03-epoch', authGeneration: 'arch03-auth', schemaVersion,
  dbRelativePath: 'roots/business-b/db/main.sqlite', mediaRelativePath: 'roots/business-b/media',
  rootManifestSha256: 'a'.repeat(64),
};
const db = openDatabase(publication);
try {
  if (schemaVersion === 19) {
    const prior = {id: 'synthetic-unrelated-B', owner_role: 'peng', date: '2026-10-22',
      time: '12:30', text: 'B-original', why: 'B-why', legacyOrder: 7, legacyMetadata: {knownBusiness: 'preserve'}};
    const payload = {entries: [prior], wishes: [{id: 'wish-synthetic', entry: prior.id}],
      events: [{id: 'event-synthetic', date: prior.date}], classifiedExtension: {classification: 'business', value: [1, 2, 3]}};
    db.prepare("UPDATE diary SET payload=? WHERE id='couple-lab'").run(JSON.stringify(payload));
    db.prepare('INSERT INTO entity_versions VALUES (?,?,?,?,?)').run('couple-lab', 'entry', prior.id, 1, 0);
  }
  if (schemaVersion >= 2) {
    const bytes = fs.readFileSync('/tmp/arch03-media/known-grid.png');
    const hash = createHash('sha256').update(bytes).digest('hex');
    const asset = {asset_id: 'sticker-seed', relative_key: 'originals/sticker-seed/' + hash, mime: 'image/png'};
    fs.mkdirSync(base + '/media/originals/sticker-seed', {recursive: true});
    fs.writeFileSync(base + '/media/' + asset.relative_key, bytes);
    db.prepare('INSERT INTO media_assets VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)')
      .run(asset.asset_id, 'admin', asset.relative_key, bytes.length, hash, asset.mime, 4096, 3072, 'synthetic', hash, 1, 'verified', Date.now());
    const {variants} = generateVariants(base + '/media', asset);
    for (const v of variants) {
      db.prepare('INSERT INTO media_variants VALUES (?,?,?,?,?,?,?,?,?)')
        .run(asset.asset_id, v.variant, 'Pillow', v.relative_key, v.bytes, v.sha256, v.width, v.height, 'ready');
    }
    db.prepare("INSERT INTO stickers VALUES ('sticker-heart','合成表情',?,1,'ready',0)").run(asset.asset_id);
  }
} finally {
  db.close();
}
for (const entry of fs.readdirSync(base, {recursive: true, withFileTypes: true})) {
  fs.chownSync(entry.parentPath + '/' + entry.name, 10001, 20000);
}
fs.chownSync(base, 10001, 20000);
fs.chownSync('/runtime/roots', 0, 20000);
fs.chmodSync('/runtime/roots', 0o750);
for (const [file, value] of [
  ['current.json', publication],
  ['bootstrap.json', Object.fromEntries(['peng', 'ping', 'admin'].map(role => [role, randomBytes(32).toString('hex')]))],
]) {
  fs.writeFileSync('/publication/' + file, JSON.stringify(value), {mode: 0o440, flag: 'wx'});
  fs.chownSync('/publication/' + file, 0, 20000);
}
console.log(JSON.stringify({schemaVersion, synthetic: true, freshRuntime: true}));
