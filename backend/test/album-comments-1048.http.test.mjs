import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import crypto from 'node:crypto';
import Database from '../../tools/runtime/database.mjs';
import {publication, startBusiness} from './support/business-lab.mjs';
import {importAlbumPhotos} from '../src/db/migrations/012-album.mjs';

const photo = 'legacy:1048';
const otherPhoto = 'second:1048';
const asset = 'shared-original-1048';
const original = Buffer.from('1048 isolated test asset');
const sha = crypto.createHash('sha256').update(original).digest('hex');
const legacy = {id:photo, fileKey:'album/legacy-1048.jpg', caption:' 旧说明\n原样保留 ', uploaderRole:'unknown', createdAt:null, updatedAt:null};
const second = {id:otherPhoto, fileKey:'album/legacy-1048.jpg', caption:''};
const route = '/api/v2/album/'+encodeURIComponent(photo)+'/comments';
const otherRoute = '/api/v2/album/'+encodeURIComponent(otherPhoto)+'/comments';
const albumRoute = '/api/v2/album/'+encodeURIComponent(photo);
const path = '/runtime/'+publication.dbRelativePath;
function seedPhotos(){
 const d=new Database(path);try{
  const media='/runtime/'+publication.mediaRelativePath+'/originals/'+asset;
  fs.mkdirSync(media,{recursive:true});fs.writeFileSync(media+'/'+sha,original);
  d.prepare('INSERT INTO media_assets VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)').run(asset,'peng','originals/'+asset+'/'+sha,original.length,sha,'image/jpeg',1,1,'upload',sha,1,'verified',0);
  assert.equal(importAlbumPhotos(d,{albumPhotos:[legacy,second]},{keyMap:{[legacy.fileKey]:{assetId:asset,hasOriginal:true}}}).imported,2);
 }finally{d.close()}
}
const expect=(r,status,code)=>{assert.equal(r.status,status);if(code)assert.equal(r.data.code,code);return r.data};

test('album photo comments use the real authorized HTTP path and leave legacy captions intact',async()=>{
 const lab=await startBusiness();
 try{
  seedPhotos();
  const peng=await lab.login('peng'),ping=await lab.login('ping'),admin=await lab.login('admin');
  const request=(method,url,body,session)=>lab.request(method,url,body,session);
  assert.equal(expect(await request('GET',albumRoute,undefined,ping),200).caption,legacy.caption);
  expect(await request('GET',route,undefined),401,'UNAUTHENTICATED');
  if(publication.schemaVersion===17){
   expect(await request('GET',route,undefined,peng),426,'SCHEMA_UPGRADE_REQUIRED');
   return;
  }
  assert.equal(publication.schemaVersion,18);
  expect(await request('GET',route,undefined,admin),403,'FORBIDDEN');
  const legacyComments=expect(await request('GET',route,undefined,ping),200);
  assert.deepEqual(legacyComments.comments,[]);
  assert.equal(legacyComments.captionComment.content,legacy.caption);
  assert.equal(legacyComments.captionComment.canEdit,false);
  const id=crypto.randomUUID(),reply=crypto.randomUUID(),mine=route+'/'+id;
  const create=lab.command(peng,{commentId:id,content:' 首条留言 '});
  const committed=expect(await request('POST',route,create,peng),200);
  assert.deepEqual(committed.result,{kind:'album_comment',id,photoId:photo,revision:1});
  assert.equal(expect(await request('POST',route,create,peng),200).replayed,true);
  const receipt='/api/v1/operations/'+create.operationId;
  assert.deepEqual(expect(await request('GET',receipt,undefined,peng),200).result,committed.result);
  expect(await request('GET',receipt,undefined,ping),404,'NOT_FOUND');
  const partnerRead=await request('GET',route,undefined,ping);
  const received=expect(partnerRead,200).comments,etag=partnerRead.headers.get('etag');
  assert.equal(received.length,1);
  assert.deepEqual([received[0].role,received[0].content,received[0].canEdit,received[0].canDelete],['peng','首条留言',false,false]);
  assert.ok(etag);
  const unchangedRead=await lab.raw('GET',route,undefined,ping,{'if-none-match':etag});
  assert.equal(unchangedRead.status,304);
  assert.equal(await unchangedRead.text(),'');
  const selfRead=await lab.raw('GET',route,undefined,peng,{'if-none-match':etag});
  assert.equal(selfRead.status,200);
  assert.equal((await selfRead.json()).comments[0].canEdit,true);
  assert.deepEqual(expect(await request('GET',otherRoute,undefined,ping),200).comments,[]);
  expect(await request('GET',otherRoute+'/'+id,undefined,ping),404,'NOT_FOUND');
  expect(await request('PATCH',mine,lab.command(ping,{content:'other edit'},1),ping),403,'FORBIDDEN');
  expect(await request('DELETE',mine,lab.command(ping,{confirm:'这个操作无法撤销。'},1),ping),403,'FORBIDDEN');
  expect(await request('PATCH',mine,lab.command(admin,{content:'admin edit'},1),admin),403,'FORBIDDEN');
  expect(await request('PATCH',mine,{...lab.command(peng,{content:'other device'},1),deviceId:'other'},peng),403,'DEVICE_MISMATCH');
  expect(await request('PATCH',mine,{...lab.command(peng,{content:'old epoch'},1),datasetEpoch:'previous'},peng),409,'DATASET_CHANGED');
  expect(await request('POST',route,{...create,payload:{commentId:id,content:'changed payload'}},peng),409,'IDEMPOTENCY_MISMATCH');
  expect(await request('POST',route,lab.command(peng,{commentId:crypto.randomUUID(),content:'😀'.repeat(201)}),peng),400,'INVALID_COMMENT');
  expect(await request('POST',route,lab.command(ping,{commentId:reply,content:'回复'}),ping),200);
  const editing=lab.command(peng,{content:'修改后的留言'},1);
  await lab.control('failTransaction');
  expect(await request('PATCH',mine,editing,peng),503,'TRANSACTION_ABORTED');
  assert.equal(expect(await request('GET',mine,undefined,ping),200).revision,1);
  expect(await request('GET','/api/v1/operations/'+editing.operationId,undefined,peng),404,'NOT_FOUND');
  assert.equal(expect(await request('PATCH',mine,editing,peng),200).result.revision,2);
  assert.equal(expect(await request('GET',mine,undefined,ping),200).content,'修改后的留言');
  const changedRead=await lab.raw('GET',route,undefined,ping,{'if-none-match':etag});
  assert.equal(changedRead.status,200);
  assert.notEqual(changedRead.headers.get('etag'),etag);
  assert.ok((await changedRead.json()).comments.some(r=>r.content==='修改后的留言'));
  expect(await request('PATCH',mine,lab.command(peng,{content:'stale'},1),peng),409,'REVISION_CONFLICT');
  await lab.kill();await lab.restart();
  const back=expect(await request('GET',route,undefined,peng),200).comments;
  assert.deepEqual(new Set(back.map(r=>r.id)),new Set([id,reply]));
  assert.equal(back.find(r=>r.id===reply).content,'回复');
  assert.equal(back.find(r=>r.id===id).canEdit,true);
  expect(await request('PATCH',route+'/'+reply,lab.command(ping,{content:'修改回复'},1),ping),200);
  assert.equal(expect(await request('GET',route+'/'+reply,undefined,peng),200).content,'修改回复');
  const deletion=lab.command(peng,{confirm:'这个操作无法撤销。'},2);
  assert.equal(expect(await request('DELETE',mine,deletion,peng),200).result.revision,3);
  assert.equal(expect(await request('DELETE',mine,deletion,peng),200).replayed,true);
  assert.equal(expect(await request('GET',mine,undefined,ping),200).content,null);
  expect(await request('POST',route,lab.command(peng,{commentId:id,content:'try to resurrect'}),peng),409,'COMMENT_DELETED');
  assert.deepEqual(expect(await request('GET',route,undefined,ping),200).comments.map(r=>r.id),[reply]);
  expect(await request('DELETE',route+'/'+reply,lab.command(ping,{confirm:'这个操作无法撤销。'},2),ping),200);
  assert.deepEqual(expect(await request('GET',route,undefined,peng),200).comments,[]);
  const unchanged=expect(await request('GET',albumRoute,undefined,ping),200);
  assert.deepEqual([unchanged.caption,unchanged.uploaderRole,unchanged.createdAt,unchanged.updatedAt],[legacy.caption,null,null,null]);
  expect(await request('DELETE',albumRoute,lab.command(admin,{albumId:photo,confirm:true},1),admin),200);
  expect(await request('GET',route,undefined,peng),404,'NOT_FOUND');
  expect(await request('POST',route,lab.command(ping,{commentId:crypto.randomUUID(),content:'deleted photo'}),ping),404,'NOT_FOUND');
 }finally{await lab.stop()}
});
