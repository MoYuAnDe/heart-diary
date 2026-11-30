import {DatabaseSync} from 'node:sqlite';
import test from 'node:test';import assert from 'node:assert/strict';import fs from 'node:fs';import os from 'node:os';import path from 'node:path';import {openMedia} from '../src/media/read.mjs';import {sha} from '../src/media/publish.mjs';import {backupModule} from '../src/backup/modules.mjs';
import {photoProjectionMatches} from '../src/entries/photo-projection.mjs';
let favorite={};try{favorite=await import('../src/entries/favorite.mjs')}catch(e){if(e.code!=='ERR_MODULE_NOT_FOUND')throw e}
const native=()=>({apiVersion:2,id:'entry-a',owner_role:'peng',authorRole:'peng',author:0,date:'2026-10-22',time:'12:30',text:'synthetic',why:'reason',mood:null,moodOptionId:null,stickerId:null,favorite:false,memorial:false,photos:[],orderRevision:1,legacyOrder:3,legacyMetadata:{keep:7}});
test('ready catalog images are readable by both roles, including retained disabled stickers, without opening unrelated admin/staged assets',()=>{
 const root=fs.mkdtempSync(path.join(os.tmpdir(),'m2-sticker-'));
 const db=new DatabaseSync(':memory:');
 try {
  db.exec(fs.readFileSync(new URL('../src/db/schema.sql',import.meta.url),'utf8'));
  const bytes=Buffer.from('synthetic-image'),digest=sha(bytes);
  fs.writeFileSync(path.join(root,'image'),bytes);
  db.prepare('INSERT INTO diary VALUES (?,?,0)').run('couple-lab','{"entries":[]}');
  db.prepare('INSERT INTO media_assets VALUES (?,?,?,?,?,?,1,1,?,?,1,?,1)')
   .run('asset-sticker-seed','admin','image',bytes.length,digest,'image/png','sticker-upload',digest,'verified');
  db.prepare('INSERT INTO stickers VALUES (?,?,?,1,?,0)').run('sticker-seed','Synthetic','asset-sticker-seed','ready');
  for(const role of ['peng','ping'])assert.equal(openMedia(db,{role},root,'asset-sticker-seed','original',{}).status,200);
  db.exec('UPDATE stickers SET enabled=0');
  db.prepare('UPDATE diary SET payload=?').run(JSON.stringify({entries:[{id:'shared-entry',owner_role:'peng',date:'2020-01-01',stickerId:'sticker-seed'}]}));
  assert.equal(openMedia(db,{role:'ping'},root,'asset-sticker-seed','original',{}).status,200);
  db.prepare('UPDATE diary SET payload=?').run('{"entries":[]}');
  assert.throws(()=>openMedia(db,{role:'ping'},root,'asset-sticker-seed','original',{}),/FORBIDDEN/);
  db.exec('DELETE FROM stickers');
  assert.throws(()=>openMedia(db,{role:'peng'},root,'asset-sticker-seed','original',{}),/FORBIDDEN/);
  db.prepare('INSERT INTO stickers VALUES (?,?,?,1,?,0)').run('sticker-seed','Synthetic','asset-sticker-seed','ready');
  db.exec("UPDATE media_assets SET state='uploading'");
  assert.throws(()=>openMedia(db,{role:'peng'},root,'asset-sticker-seed','original',{}),/MEDIA_NOT_READY|FORBIDDEN/);
 } finally {db.close();fs.rmSync(root,{recursive:true});}
});
test('favorite-only command permits the partner with CAS and preserves every other field; rejects combined writes and inherited discriminators',()=>{
 assert.equal(typeof favorite.parseFavoriteCommand,'function');const input={apiVersion:2,operationId:'op-favorite',deviceId:'device-a',datasetEpoch:'epoch-a',expectedRevision:4,payload:{entryId:'entry-a',favorite:true,expectedOrderRevision:1}};
 const before=native(),after=favorite.favoritePatch({role:'ping'},before,favorite.parseFavoriteCommand(input),4,1);assert.deepEqual(after,{...before,favorite:true,orderRevision:2});assert.equal(before.favorite,false);
 assert.throws(()=>favorite.favoritePatch({role:'ping'},before,input,5,1),/REVISION_CONFLICT/);assert.throws(()=>favorite.favoritePatch({role:'ping'},before,input,4,2),/REVISION_CONFLICT/);assert.throws(()=>favorite.parseFavoriteCommand({...input,payload:{...input.payload,text:'partner overwrite'}}),/INVALID_FAVORITE/);assert.throws(()=>favorite.parseFavoriteCommand(Object.assign(Object.create({apiVersion:2}),{...input,apiVersion:undefined})),/INVALID_FAVORITE/);
});
test('D10 backup validation rejects photo/alias mismatch, removal and unsupported multi-photo records; exact linked projection is required',()=>{
 const entry={...native(),photos:[{attachmentId:'att-a',assetId:'asset-a',sortOrder:0}],assetId:'asset-a'},validate=backupModule('entries',1).validate;
 assert.equal(validate([entry]),true);for(const changed of [{...entry,assetId:'asset-b'},{...entry,photos:[]},{...entry,assetId:undefined},{...entry,photos:[...entry.photos,{attachmentId:'att-b',assetId:'asset-b',sortOrder:1}]}])assert.equal(validate([changed]),false);
 assert.equal(photoProjectionMatches(entry,[{asset_id:'asset-a',sort_order:0}]),true);assert.equal(photoProjectionMatches(entry,[{asset_id:'asset-b',sort_order:0}]),false);assert.equal(photoProjectionMatches(entry,[]),false);assert.equal(photoProjectionMatches(entry,[{asset_id:'asset-a',sort_order:1}]),false);
});
