import test from 'node:test';
import assert from 'node:assert/strict';
import {createHash, randomUUID} from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {Readable} from 'node:stream';
import {spawnSync} from 'node:child_process';
import Database from '../src/db/sqlite.mjs';
import {openDatabase} from '../src/db/worker.mjs';
import {createMediaService} from '../src/media/upload.mjs';
import {openMedia} from '../src/media/read.mjs';
import * as catalog from '../src/catalogs/admin.mjs';
import {readCatalogSnapshot} from '../src/catalogs/read.mjs';
import {closure} from '../src/backup/closure.mjs';
import {digests} from '../src/backup/policy.mjs';
import {copyBusinessDatabase} from '../src/backup/snapshot.mjs';

const publication = {schemaVersion:25,dataRootId:'sticker-test',dbRelativePath:'main.sqlite',
  datasetEpoch:'sticker-epoch',mediaRelativePath:'media'};
const now = 1_800_000_000_000;
const identity = ctx => ({deviceId:ctx.deviceId,datasetEpoch:ctx.datasetEpoch});

function fixture(t) {
  const base = fs.mkdtempSync(path.join(os.tmpdir(),'member-stickers-'));
  const db = openDatabase(publication,base);
  t.after(() => { db.close(); fs.rmSync(base,{recursive:true,force:true}); });
  const media = createMediaService(db,publication,async()=>{},base);
  function actor(role, deviceId, state = 'bound') {
    db.prepare('INSERT INTO devices VALUES (?,?,?,?,?)').run(deviceId,role,deviceId,'active',now);
    db.prepare(`INSERT INTO auth_installations
      (installation_id,registration_number,public_key,device_name,state,current_device_id,binding_generation,created_at)
      VALUES (?,?,?,?,?,?,1,?)`)
      .run(deviceId,deviceId,deviceId,deviceId,state,state==='bound'?deviceId:null,now);
    return {role, deviceId, datasetEpoch:publication.datasetEpoch};
  }
  return {db,base,media,peng:actor('peng','peng-device'),ping:actor('ping','ping-device'),
    secondary:actor('peng','peng-second'),unbound:actor('peng','old-device','pending'),
    admin:{role:'admin',deviceId:'admin',datasetEpoch:publication.datasetEpoch}};
}

function transparentPng() {
  const result = spawnSync('python3',['-c',
    "from PIL import Image; import sys; Image.new('RGBA',(48,24),(12,34,56,78)).save(sys.stdout.buffer,format='PNG')"]);
  assert.equal(result.status,0,result.stderr?.toString());
  return result.stdout;
}

function uploadInput(ctx, bytes, assetId = randomUUID()) {
  return {...identity(ctx),assetId,bytes:bytes.length,sha256:createHash('sha256').update(bytes).digest('hex'),mime:'image/png'};
}

function receive(media,ctx,uploadId,bytes,recheck=()=>ctx) {
  const stream = Readable.from([bytes]);
  stream.headers = {'x-m1-device-id':ctx.deviceId,'x-m1-dataset-epoch':ctx.datasetEpoch};
  return media.receive(ctx,uploadId,stream,recheck);
}

function command(ctx,assetId) {
  return {...identity(ctx),operationId:randomUUID(),id:randomUUID(),assetId,label:'合成透明表情'};
}

test('member sticker upload requires binding at start and during transfer, and can retry identical bytes', async t => {
  const {db,media,peng,ping,secondary,unbound,admin} = fixture(t);
  const bytes = transparentPng();
  for (const [actor,code] of [[unbound,'DEVICE_BINDING_REQUIRED'],[admin,'FORBIDDEN']]) {
    assert.throws(() => media.begin(actor,uploadInput(actor,bytes),now,'member-sticker'),{status:403,code});
  }
  const input = uploadInput(peng,bytes);
  const begun = media.begin(peng,input,now,'member-sticker');
  assert.equal(begun.state,'uploading');
  assert.throws(() => media.begin(ping,{...input,...identity(ping)},now,'member-sticker'),{code:'FORBIDDEN'});
  assert.throws(() => media.begin(secondary,{...input,...identity(secondary)},now,'member-sticker'),{code:'DEVICE_MISMATCH'});
  await assert.rejects(receive(media,peng,begun.uploadId,Buffer.from('interrupted')),{code:'CONTENT_IDENTITY_MISMATCH'});
  assert.deepEqual(media.begin(peng,input,now,'member-sticker'),begun);
  await receive(media,peng,begun.uploadId,bytes);
  db.prepare("UPDATE auth_installations SET state='unbound',current_device_id=NULL WHERE installation_id=?").run(peng.deviceId);
  await assert.rejects(media.complete(peng,begun.uploadId,identity(peng),()=>peng),{code:'DEVICE_BINDING_REQUIRED'});
});

test('both members can append verified own-device stickers with idempotent receipts and unchanged archive shape', async t => {
  const {db,base,media,peng,ping,secondary,unbound,admin} = fixture(t);
  const bytes = transparentPng();
  const first = media.begin(peng,uploadInput(peng,bytes),now,'member-sticker');
  const firstCommand = command(peng,first.assetId);
  const add = (ctx,request,abort) => catalog.addMemberSticker(db,ctx,request,now,abort);
  assert.throws(() => add(unbound,command(unbound,first.assetId)),{code:'DEVICE_BINDING_REQUIRED'});
  assert.throws(() => add(peng,firstCommand),{code:'STICKER_MEDIA_NOT_READY'});
  await receive(media,peng,first.uploadId,bytes);
  assert.deepEqual(await media.complete(peng,first.uploadId,identity(peng),()=>peng),{assetId:first.assetId,state:'verified'});
  assert.throws(() => openMedia(db,peng,media.root,first.assetId,'thumb',{}),{code:'FORBIDDEN'});
  assert.throws(() => add(ping,command(ping,first.assetId)),{code:'STICKER_MEDIA_NOT_READY'});
  assert.throws(() => add(secondary,command(secondary,first.assetId)),{code:'STICKER_MEDIA_NOT_READY'});
  assert.throws(() => add(peng,{...firstCommand,enabled:false}),{code:'INVALID_CATALOG'});
  assert.throws(() => add(peng,firstCommand,()=>true),{code:'TRANSACTION_ABORTED'});

  const second = media.begin(ping,uploadInput(ping,bytes),now,'member-sticker');
  const secondCommand = command(ping,second.assetId);
  await receive(media,ping,second.uploadId,bytes);
  await media.complete(ping,second.uploadId,identity(ping),()=>ping);
  const completed = await Promise.all([[peng,firstCommand],[ping,secondCommand]].map(([ctx,request]) =>
    Promise.resolve().then(()=>add(ctx,request))));
  assert.deepEqual(completed.map(r=>r.result.revision),[2,3]);
  assert.deepEqual(add(peng,firstCommand),{...completed[0],replayed:true});
  assert.throws(() => add(peng,{...firstCommand,label:'changed'}),{code:'IDEMPOTENCY_MISMATCH'});
  assert.throws(() => add(peng,command(peng,first.assetId)),{code:'CATALOG_ASSET_EXISTS'});

  for (const ctx of [peng,ping]) {
    const snapshot = readCatalogSnapshot(db,ctx);
    assert.equal(snapshot.catalogRevision,3);
    assert.deepEqual(snapshot.stickers.map(s=>s.id),[firstCommand.id,secondCommand.id]);
    assert.deepEqual(Object.keys(snapshot.stickerMedia).sort(),[first.assetId,second.assetId].sort());
    assert.equal(openMedia(db,ctx,media.root,first.assetId,'thumb',{}).headers['content-type'],'image/png');
  }
  catalog.executeCatalogCommand(db,admin,{...identity(admin),operationId:randomUUID(),expectedRevision:3,
    payload:{kind:'sticker',action:'update',id:firstCommand.id,label:'管理员改名'}},now);
  assert.equal(catalog.readAdminCatalogs(db,admin).stickers[0].label,'管理员改名');

  const included = closure(db);
  assert.deepEqual(included.assets.map(a=>a.asset_id).sort(),[first.assetId,second.assetId].sort());
  const filename = path.join(base,'business.sqlite');
  copyBusinessDatabase(db,filename,25,digests(db),included);
  const archive = new Database(filename,{readonly:true});
  try {
    assert.deepEqual(readCatalogSnapshot(archive,ping).stickers.map(s=>s.id),[firstCommand.id,secondCommand.id]);
    assert.equal(archive.prepare('SELECT count(*) n FROM upload_intents').get().n,0);
  } finally { archive.close(); }
});
