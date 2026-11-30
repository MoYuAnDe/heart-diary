import test from 'node:test';import assert from 'node:assert/strict';import fs from 'node:fs';import crypto from 'node:crypto';
import Database from '../../tools/runtime/database.mjs';
import {startBusiness,publication,uid,evidence} from './support/business-lab.mjs';
const call=(l,s,method,path,body)=>l.request(method,path,body,s);
const command=(s,payload,expectedRevision=null,operationId=uid('profile-op'))=>({operationId,deviceId:s.deviceId,datasetEpoch:s.datasetEpoch,expectedRevision,payload});
async function get(l,s){const r=await call(l,s,'GET','/api/v2/couple');assert.equal(r.status,200);return r.data}
async function upload(l,s,mime){
 const db=new Database('/runtime/'+publication.dbRelativePath,{readonly:true,fileMustExist:true});let asset;try{asset=db.prepare("SELECT * FROM media_assets WHERE mime=? AND state='verified' ORDER BY asset_id LIMIT 1").get(mime)}finally{db.close()}
 assert.ok(asset,'synthetic original must be present');const bytes=fs.readFileSync('/runtime/'+publication.mediaRelativePath+'/'+asset.relative_key),sha256=crypto.createHash('sha256').update(bytes).digest('hex'),assetId=uid('avatar');
 const b=await call(l,s,'POST','/api/v1/uploads',{deviceId:s.deviceId,datasetEpoch:s.datasetEpoch,assetId,sha256,bytes:bytes.length,mime});assert.equal(b.status,200);
 const put=await l.raw('PUT','/api/v1/uploads/'+b.data.uploadId+'/content',bytes,s,{'content-type':'application/octet-stream','x-m1-device-id':s.deviceId,'x-m1-dataset-epoch':s.datasetEpoch});assert.equal(put.status,200);
 const c=await call(l,s,'POST','/api/v1/uploads/'+b.data.uploadId+'/complete',{deviceId:s.deviceId,datasetEpoch:s.datasetEpoch});assert.equal(c.status,200);
 return{assetId,sha256,bytes:bytes.length,mime};
}
test('real profile API: permissions, CAS, durable idempotency, rollback, avatars and truthful home',async()=>{
 const l=await startBusiness({managed:true});try{
  const peng=await l.login('peng'),ping=await l.login('ping'),admin=await l.login('admin');
  assert.equal((await l.request('GET','/api/v2/couple')).status,401);
  const before=await get(l,peng),beforeEntries=(await call(l,peng,'GET','/api/v2/entries')).data;
  const a=await upload(l,peng,'image/png'),b=await upload(l,ping,'image/jpeg');
  const current=role=>before.profiles.find(p=>p.role===role).revision;
  const denied=command(peng,{name:'不应改对方',avatarAssetId:null},current('ping'));assert.equal((await call(l,peng,'PUT','/api/v2/profiles/ping',denied)).status,403);
  const p=command(peng,{name:'示例成员甲',avatarAssetId:a.assetId},current('peng'));const first=await call(l,peng,'PUT','/api/v2/profiles/peng',p);assert.equal(first.status,200);
  assert.equal((await call(l,peng,'PUT','/api/v2/profiles/peng',p)).data.replayed,true);
  assert.equal((await call(l,peng,'PUT','/api/v2/profiles/peng',{...p,payload:{...p.payload,name:'不同内容'}})).status,409);
  assert.equal((await call(l,peng,'PUT','/api/v2/profiles/peng',{...p,deviceId:'wrong-device'})).status,403);
  assert.equal((await call(l,peng,'PUT','/api/v2/profiles/peng',{...p,datasetEpoch:'old-epoch'})).status,409);
  assert.equal((await call(l,peng,'PUT','/api/v2/profiles/peng',command(peng,{name:'不读新版本',avatarAssetId:null},current('peng')))).status,409);
  const pRev=first.data.result.revision;
  assert.equal((await call(l,peng,'PUT','/api/v2/profiles/peng',command(peng,{name:'误用头像',avatarAssetId:b.assetId},pRev))).status,403);
  assert.equal((await call(l,ping,'PUT','/api/v2/profiles/ping',command(ping,{name:'示例成员乙',avatarAssetId:b.assetId},current('ping')))).status,200);
  const start=command(peng,{date:'2026-10-01'},before.start.revision);assert.equal((await call(l,peng,'PUT','/api/v2/start',start)).status,403);
  assert.equal((await call(l,admin,'PUT','/api/v2/start',command(admin,{date:'2026-10-01'},before.start.revision))).status,200);
  const saved=await get(l,peng),rollback=command(peng,{name:'事务应回退',avatarAssetId:null},saved.profiles[0].revision);
  await l.control('failTransaction');assert.equal((await call(l,peng,'PUT','/api/v2/profiles/peng',rollback)).status,503);assert.deepEqual(await get(l,peng),saved);
  assert.equal((await call(l,peng,'GET','/api/v1/operations/'+rollback.operationId)).status,404);
  const adminEdit=command(admin,{name:'示例成员甲',avatarAssetId:a.assetId},saved.profiles[0].revision);assert.equal((await call(l,admin,'PUT','/api/v2/profiles/peng',adminEdit)).status,200);
  for(const [reader,image] of [[ping,a],[peng,b]]){const r=await l.raw('GET','/api/v1/media/'+image.assetId+'/original',undefined,reader);assert.equal(r.status,200);const bytes=Buffer.from(await r.arrayBuffer());assert.equal(bytes.length,image.bytes);assert.equal(crypto.createHash('sha256').update(bytes).digest('hex'),image.sha256)}
  assert.deepEqual((await call(l,peng,'GET','/api/v2/entries')).data,beforeEntries);
  const home=await call(l,ping,'GET','/api/v2/home');assert.equal(home.status,200);assert.equal(home.data.storyCount,beforeEntries.entries.length);assert.equal(home.data.couple.profiles[0].name,'示例成员甲');assert.ok(Number.isSafeInteger(home.data.couple.daysTogether));
  evidence('couple-http',{permissions:true,originalOperationReplayed:true,casConflict:true,transactionRolledBack:true,unrelatedEntriesUnchanged:true,avatars:[a,b],homeMode:home.data.mode,storyCount:home.data.storyCount});
 }finally{await l.stop()}
});
