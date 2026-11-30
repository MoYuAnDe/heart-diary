import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import {spawnSync} from 'node:child_process';
import {openDatabase} from '../../src/db/worker.mjs';
import {checkSchema} from '../../src/backup/policy.mjs';
export {uid, sha, evidence, asUser, inlineAsUser, modulePath, monthlyRows, savedResultFixture} from './monthly-trigger-backup.mjs';
import {uid, sha} from './monthly-trigger-backup.mjs';

// A separate schema15 producer. Never mutate another experiment's publication
// or reuse its populated root; the consumer receives only this export bundle.
export function seedCatalogProducer() {
  assert.equal(process.getuid(), 0);
  for (const path of ['/publication/current.json', '/publication/bootstrap.json', '/runtime/control/current.json', '/runtime/roots/business-b']) {
    assert.equal(fs.existsSync(path), false, 'fresh producer volume required: ' + path);
  }
  process.umask(0o027);
  process.setgroups([20000]);
  for (const directory of ['/runtime', '/runtime/roots', '/publication']) {
    fs.mkdirSync(directory, {recursive: true, mode: 0o2750});
    fs.chownSync(directory, 0, 20000);
    fs.chmodSync(directory, 0o2750);
  }
  fs.mkdirSync('/vault', {recursive: true});
  fs.chownSync('/vault', 10002, 10003);
  fs.chmodSync('/vault', 0o750);
  const publication = {
    protocolVersion: 1, publicationId: uid('pub-catalog'), parentPublicationId: null,
    dataRootId: 'business-b', datasetEpoch: uid('epoch-catalog'), authGeneration: uid('auth-catalog'),
    dbRelativePath: 'roots/business-b/db/main.sqlite', mediaRelativePath: 'roots/business-b/media',
    schemaVersion: 15, rootManifestSha256: 'a'.repeat(64),
  };
  const db = openDatabase(publication);
  try {
    assert.equal(checkSchema(db), 15);
    assert.deepEqual(JSON.parse(db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get().payload).entries, []);
    assert.equal(db.prepare('SELECT count(*) n FROM media_assets').get().n, 0);
  } finally { db.close(); }
  fs.mkdirSync('/runtime/' + publication.mediaRelativePath, {recursive: true});
  function own(directory) {
    for (const entry of fs.readdirSync(directory, {withFileTypes: true})) {
      const file = directory + '/' + entry.name;
      if (entry.isDirectory()) own(file);
      else { fs.chownSync(file, 10001, 20000); fs.chmodSync(file, 0o640); }
    }
    fs.chownSync(directory, 10001, 20000);
    fs.chmodSync(directory, 0o2750);
  }
  own('/runtime/roots/business-b');
  const passwords = Object.fromEntries(['peng', 'ping', 'admin'].map(role => [role, crypto.randomBytes(32).toString('hex')]));
  for (const [name, value] of [['current.json', publication], ['bootstrap.json', passwords]]) {
    const file = '/publication/' + name;
    fs.writeFileSync(file, JSON.stringify(value), {flag: 'wx', mode: 0o640});
    fs.chownSync(file, 0, 20000);
  }
  return publication;
}

export const catalogRows = db => Object.fromEntries(['entry_moods', 'stickers', 'catalog_meta', 'catalog_item_meta']
  .map(table => [table, db.prepare('SELECT * FROM ' + table + ' ORDER BY ' + (table === 'catalog_item_meta' ? 'kind,id' : 'id')).all()]));

function python(source, input) {
  const result = spawnSync('python3', ['-c', source], {input: JSON.stringify(input), encoding: 'utf8',
    env: {PATH: process.env.PATH, PYTHONPATH: '/opt/python'}, timeout: 15000, maxBuffer: 4 * 1024 * 1024});
  assert.equal(result.status, 0, result.stderr);
  return JSON.parse(result.stdout);
}

// Three tiny synthetic images are generated in memory. No fixture/source-media
// mount is available to either producer or independent consumer.
export function tinyCatalogImages() {
  const images = python(`import io,json,base64,random
from PIL import Image,ImageDraw
output=[]
for fmt,mime,alpha in [('PNG','image/png',True),('JPEG','image/jpeg',False),('WEBP','image/webp',True)]:
 if fmt=='PNG':
  im=Image.frombytes('RGBA',(512,512),random.Random(1022).randbytes(512*512*4))
 else:
  im=Image.new('RGBA' if alpha else 'RGB',(48,32),(0,0,0,0) if alpha else (245,220,180))
  ImageDraw.Draw(im).rectangle((12,8,35,23),fill=(220,70,90,180) if alpha else (210,60,80))
 b=io.BytesIO();im.save(b,format=fmt,**({'lossless':True} if fmt=='WEBP' else {}))
 output.append({'format':fmt,'mime':mime,'alpha':alpha,'width':im.width,'height':im.height,'forceWebPPreview':fmt=='PNG','base64':base64.b64encode(b.getvalue()).decode()})
print(json.dumps(output))`, null);
  return images.map(image => ({...image, bytes: Buffer.from(image.base64, 'base64'), assetId: uid('catalog-asset'), id: crypto.randomUUID(),
    sha256: sha(Buffer.from(image.base64, 'base64'))}));
}

export function imageFacts(bytes) {
  return python(`import io,json,base64,sys
from PIL import Image
im=Image.open(io.BytesIO(base64.b64decode(json.load(sys.stdin))))
im.load();alpha=im.getchannel('A').getextrema() if 'A' in im.getbands() else None
print(json.dumps({'format':im.format,'width':im.width,'height':im.height,'frames':getattr(im,'n_frames',1),'alpha':alpha}))`, Buffer.from(bytes).toString('base64'));
}

export async function uploadCatalogImage(lab, session, image) {
  const started = await lab.request('POST', '/api/v2/admin/sticker-uploads', {
    deviceId: session.deviceId, datasetEpoch: session.datasetEpoch, assetId: image.assetId,
    sha256: image.sha256, bytes: image.bytes.length, mime: image.mime,
  }, session);
  assert.equal(started.status, 200, JSON.stringify(started.data));
  const content = await lab.raw('PUT', '/api/v1/uploads/' + started.data.uploadId + '/content', image.bytes, session,
    {'content-type': 'application/octet-stream', 'x-m1-device-id': session.deviceId, 'x-m1-dataset-epoch': session.datasetEpoch});
  assert.equal(content.status, 200, await content.text());
  const completed = await lab.request('POST', '/api/v1/uploads/' + started.data.uploadId + '/complete', {
    deviceId: session.deviceId, datasetEpoch: session.datasetEpoch,
  }, session);
  assert.equal(completed.status, 200, JSON.stringify(completed.data));
  return completed.data;
}

export async function readCatalogImage(baseUrl, session, image, variant) {
  const response = await fetch(baseUrl + '/api/v1/media/' + image.assetId + '/' + variant,
    {headers: {authorization: 'Bearer ' + session.token}});
  assert.equal(response.status, 200, image.format + '/' + variant);
  const bytes = Buffer.from(await response.arrayBuffer()), facts = imageFacts(bytes);
  assert.equal(facts.frames, 1);
  const edge = variant === 'original' ? Math.max(image.width, image.height) : variant === 'preview' ? 512 : 160;
  const scale = Math.min(1, edge / Math.max(image.width, image.height));
  assert.equal(facts.width, Math.round(image.width * scale));
  assert.equal(facts.height, Math.round(image.height * scale));
  if (variant === 'original') {
    assert.equal(sha(bytes), image.sha256);
    assert.equal(response.headers.get('content-type'), image.mime);
    assert.equal(facts.format, image.format);
  } else {
    assert.ok(['PNG', 'WEBP'].includes(facts.format));
    assert.equal(response.headers.get('content-type'), facts.format === 'PNG' ? 'image/png' : 'image/webp');
    assert.ok(bytes.length <= (variant === 'preview' ? 524288 : 131072));
    if (image.forceWebPPreview && variant === 'preview') assert.equal(facts.format, 'WEBP', 'complex transparent source must exercise the actual WebP derivative path');
  }
  if (image.alpha) {
    assert.ok(facts.alpha !== null && facts.alpha[0] < 255, 'transparent source/derived pixels must retain alpha');
    if (!image.forceWebPPreview) assert.deepEqual(facts.alpha, [0, 180]);
  }
  return {variant, sha256: sha(bytes), bytes: bytes.length, facts};
}
