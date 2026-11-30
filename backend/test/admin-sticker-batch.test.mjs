import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
import {setTimeout as delay} from 'node:timers/promises';
import test from 'node:test';
import {AdminApiError} from '../../admin-web/src/api.mjs';
import {seedCredentials} from '../src/auth/sessions.mjs';
import {migrateCatalogs} from '../src/db/migrations/014-catalog-admin.mjs';
import {contractHttp, fixtureNow, roleDevice} from './support/arch-01-http.mjs';

test('sticker queue limits media concurrency and preserves file order through partial failures and exact retry', async () => {
  const {createStickerBatch} = await import('../../admin-web/src/sticker-batch.mjs');
  const png = [137,80,78,71,13,10,26,10];
  const image = (name, pixel) => new File([Uint8Array.from([...png, pixel])], name, {type:'image/png'});
  const input = [image('same.png',1), image('same.png',2), image('duplicate.png',1),
    new File(['GIF89a'], 'fake.png', {type:'image/png'}), image('commit.png',5), image('last.png',6)];
  const uploads = new Map();
  const rows = [{id:'existing-a'}, {id:'existing-b'}];
  const receipts = new Map();
  const committed = new Map();
  let writes = 0;
  let revision = 1;
  let active = 0;
  let maxActive = 0;
  let losePut = true;
  let loseRegistration = true;
  let lost;
  let firstPut;
  let lostAsset;
  async function request(path, {method = 'GET',body,binary} = {}) {
    if (path === '/catalogs') {
      if (method === 'GET') return {revision,stickers:structuredClone(rows)};
      writes++;
      if (receipts.has(body.operationId)) {
        assert.deepEqual(body, lost);
        return {...receipts.get(body.operationId),replayed:true};
      }
      if (body.expectedRevision !== revision) throw new AdminApiError(409,'REVISION_CONFLICT');
      const {id,assetId,beforeId,label} = body.payload;
      assert.match(label, /^表情包 [a-f0-9-]+$/);
      const index = beforeId === undefined ? rows.length : rows.findIndex(row => row.id === beforeId);
      assert.ok(index >= 0 && !rows.some(row => row.id === id));
      rows.splice(index,0,{id,asset_id:assetId});
      const receipt = {kind:'catalog',id,revision:++revision,replayed:false};
      receipts.set(body.operationId,receipt);
      committed.set(assetId,id);
      if (assetId === lostAsset && loseRegistration) {
        loseRegistration = false;
        lost = structuredClone(body);
        throw new AdminApiError(0,'NETWORK_ERROR');
      }
      return receipt;
    }
    if (path === '/sticker-uploads') {
      const previous = uploads.get(body.assetId);
      const row = previous ?? {assetId:body.assetId,uploadId:randomUUID(),state:'uploading',puts:0};
      uploads.set(body.assetId,row);
      return {...row};
    }
    const [,uploadId,action] = /^\/sticker-uploads\/([^/]+)\/(bytes|complete)$/.exec(path);
    const row = [...uploads.values()].find(row => row.uploadId === uploadId);
    if (action === 'bytes') {
      row.puts++;
      const pixel = new Uint8Array(await binary.arrayBuffer()).at(-1);
      row.pixel = pixel;
      active++;
      maxActive = Math.max(maxActive,active);
      await delay(pixel === 1 ? 40 : 2);
      active--;
      row.received = true;
      if (pixel === 2 && losePut) {
        losePut = false;
        firstPut = row.assetId;
        throw new AdminApiError(0,'NETWORK_ERROR');
      }
      if (pixel === 5) lostAsset = row.assetId;
      return {uploadId,state:'received'};
    }
    if (!row.received) throw new AdminApiError(409,'UPLOAD_NOT_RECEIVED');
    row.state = 'verified';
    return {assetId:row.assetId,state:'verified'};
  }
  const batch = createStickerBatch({request,isCurrent:() => true});
  const entries = batch.add(input);
  await Promise.all([batch.start(),batch.start()]);
  assert.equal(maxActive,2);
  assert.deepEqual(entries.map(row => row.status),['success','failed','duplicate','failed','failed','success']);
  assert.equal(uploads.size,4);
  assert.equal(entries[1].assetId,firstPut);
  assert.equal(batch.unconfirmed,true);
  assert.equal(batch.cancel(entries[4]),false);
  await batch.retry(entries[1]);
  await batch.retry(entries[4]);
  assert.equal(batch.unconfirmed,false);
  assert.deepEqual(rows.map(row => row.id),['existing-a','existing-b',...[0,1,4,5].map(i => committed.get(entries[i].assetId))]);
  assert.equal(writes,5);
  assert.equal(uploads.get(firstPut).puts,1,'received bytes are recovered through the original completion call');
  assert.equal(uploads.get(lostAsset).puts,1,'an uncertain catalog receipt only retries registration');
  assert.equal(batch.cancel(entries[3]),true);
  assert.equal(entries[3].status,'cancelled');
});

test('Web sticker create can insert a verified retry before its later batch item without changing old order', async t => {
  const origin = 'https://admin.test';
  const prefix = '/api/admin/v1';
  const password = 'synthetic-sticker-batch-password';
  const {db,request} = contractHttp(t,{schemaVersion:20,services:{config:{adminOrigin:origin}}});
  seedCredentials(db,{admin:password,peng:'synthetic-peng',ping:'synthetic-ping'});
  migrateCatalogs(db);
  const login = await request('POST',prefix + '/login',{device:null,body:{password},headers:{origin}});
  assert.equal(login.status,200);
  const headers = {origin,cookie:login.headers['set-cookie'].split(';')[0],'x-admin-csrf':login.body.csrfToken};
  const admin = (method,body,extra) => request(method,prefix + '/catalogs',{device:null,body,headers:{...headers,...extra}});
  function verifiedAsset() {
    const id = randomUUID();
    const sha = 'a'.repeat(64);
    db.prepare('INSERT INTO media_assets VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)')
      .run(id,'admin','originals/' + id,1,sha,'image/png',1,1,'sticker-upload',sha,1,'verified',fixtureNow);
    for (const variant of ['preview','thumb']) db.prepare('INSERT INTO media_variants VALUES (?,?,?,?,?,?,?,?,?)')
      .run(id,variant,'sticker-Pillow-13.0.0',variant + '/' + id,1,sha,1,1,'ready');
    return id;
  }
  const create = (revision, extra) => ({operationId:randomUUID(),expectedRevision:revision,payload:{
    kind:'sticker',action:'create',id:randomUUID(),label:'表情包 ' + randomUUID(),assetId:verifiedAsset(),...extra,
  }});
  const first = create((await admin('GET')).body.revision);
  const later = create(first.expectedRevision + 1);
  assert.equal((await admin('PUT',first)).status,200);
  assert.equal((await admin('PUT',later)).status,200);
  const before = (await admin('GET')).body;
  const earlier = create(before.revision,{beforeId:later.payload.id});
  assert.equal((await request('PUT',prefix + '/catalogs',{device:roleDevice('ping'),body:earlier})).status,403);
  assert.equal((await admin('PUT',earlier,{'x-admin-csrf':'wrong'})).body.code,'ADMIN_CSRF_INVALID');
  assert.equal((await admin('PUT',earlier)).status,200);
  assert.equal((await admin('PUT',earlier)).body.replayed,true);
  const after = (await admin('GET')).body;
  assert.deepEqual(after.stickers.map(item => item.id),[first.payload.id,earlier.payload.id,later.payload.id]);
  const invalid = create(after.revision,{beforeId:'missing-anchor'});
  assert.equal((await admin('PUT',invalid)).body.code,'CATALOG_ORDER_CONFLICT');
  assert.equal((await admin('GET')).body.revision,after.revision);
  const missing = create(after.revision,{beforeId:later.payload.id,assetId:'unverified'});
  assert.equal((await admin('PUT',missing)).body.code,'STICKER_MEDIA_NOT_READY');
  assert.deepEqual((await admin('GET')).body.stickers,after.stickers);
});
