import {publicationMode} from '../config/runtime.mjs';
import fs from 'node:fs';import crypto from 'node:crypto';import {fail,authorize,idValid,requireBoundMember} from '../auth/authorize.mjs';import {ensureDir,fileIdentity,syncDir,publishImmutable} from './publish.mjs';import {generateVariants} from './variants.mjs';
const LIMIT=16777216;
const STICKER_LIMIT=12582912;
export function createMediaService(db,pub,fault,base='/runtime'){
 const root=base+'/'+pub.mediaRelativePath;ensureDir(root);ensureDir(root+'/staging');const active=new Set();
 const stamp=(ctx,input)=>{if(input?.deviceId!==ctx.deviceId)fail(403,'DEVICE_MISMATCH');if(input?.datasetEpoch!==pub.datasetEpoch)fail(409,'DATASET_CHANGED')};
 const memberSticker=i=>i.origin_kind==='sticker-upload'&&i.owner_role!=='admin';
 function uploadOwner(ctx,i){
  authorize(ctx,i.owner_role);
  if(i.device_id!==ctx.deviceId)fail(403,'DEVICE_MISMATCH');
  if(i.dataset_epoch!==pub.datasetEpoch)fail(409,'DATASET_CHANGED');
  if(memberSticker(i))requireBoundMember(db,ctx);
 }
 function intent(ctx,id){
  const i=db.prepare('SELECT u.*,a.origin_kind FROM upload_intents u JOIN media_assets a ON a.asset_id=u.asset_id WHERE u.upload_id=?').get(id);
  if(!i)fail(404,'NOT_FOUND');
  uploadOwner(ctx,i);
  return i;
 }
 function recheckUpload(recheck,i){const ctx=recheck();if(memberSticker(i))uploadOwner(ctx,i)}
 return {root,
 begin(ctx,input,now,purpose='diary'){if(purpose==='sticker'&&ctx.role!=='admin')fail(403,'FORBIDDEN');stamp(ctx,input);const member=purpose==='member-sticker',sticker=member||purpose==='sticker',origin=sticker?'sticker-upload':'synthetic-upload';if(!input||Object.keys(input).some(k=>!['deviceId','datasetEpoch','assetId','sha256','bytes','mime'].includes(k))||!idValid(input.assetId)||typeof input.sha256!=='string'||! /^[a-f0-9]{64}$/.test(input.sha256)||!Number.isSafeInteger(input.bytes)||input.bytes<1||!(sticker?['image/png','image/jpeg','image/webp']:['image/png','image/jpeg']).includes(input.mime))fail(400,'INVALID_UPLOAD');if(input.bytes>(sticker?STICKER_LIMIT:LIMIT))fail(413,'ORIGINAL_TOO_LARGE');
  return db.transaction(()=>{
   if(member)requireBoundMember(db,ctx);
   const old=db.prepare('SELECT * FROM media_assets WHERE asset_id=?').get(input.assetId);
   if(old){
    const i=db.prepare('SELECT * FROM upload_intents WHERE asset_id=?').get(input.assetId);
    authorize(ctx,member&&i?i.owner_role:old.owner_role);
    if((sticker?old.origin_kind!=='sticker-upload':old.origin_kind==='sticker-upload')||old.sha256!==input.sha256||old.bytes!==input.bytes||old.mime!==input.mime)fail(409,'ASSET_ID_CONFLICT');
    if(!i){if(old.state==='verified')fail(409,'ASSET_ALREADY_VERIFIED');fail(503,'UPLOAD_STATE_INTEGRITY_FAILURE')}
    if(i.device_id!==ctx.deviceId)fail(403,'DEVICE_MISMATCH');
    if(member&&i.dataset_epoch!==pub.datasetEpoch)fail(409,'DATASET_CHANGED');
    return {uploadId:i.upload_id,assetId:input.assetId,state:old.state};
   }
   const uploadId=crypto.randomUUID(),relative='originals/'+input.assetId+'/'+input.sha256;
   // Sticker originals belong to the shared library. The intent records the actual uploader.
   db.prepare('INSERT INTO media_assets VALUES (?,?,?,?,?,?,NULL,NULL,?,?,0,?,?)').run(input.assetId,sticker?'admin':ctx.role,relative,input.bytes,input.sha256,input.mime,origin,input.sha256,'uploading',now);
   db.prepare('INSERT INTO upload_intents VALUES (?,?,?,?,?,?,?,?,?,?)').run(uploadId,input.assetId,ctx.role,ctx.deviceId,pub.datasetEpoch,input.sha256,input.bytes,'staging/'+uploadId+'.part','uploading',now+60000);return {uploadId,assetId:input.assetId,state:'uploading'};
  }).immediate();
 },
 async receive(ctx,id,readable,recheck,identity={deviceId:readable.headers['x-m1-device-id'],datasetEpoch:readable.headers['x-m1-dataset-epoch']}){
  stamp(ctx,identity);const i=intent(ctx,id),limit=i.origin_kind==='sticker-upload'?STICKER_LIMIT:LIMIT;if(active.has(id))fail(409,'UPLOAD_BUSY');active.add(id);let fd;
  try{
   if(Number(readable.headers['content-length'])>limit){readable.resume();fail(413,'ORIGINAL_TOO_LARGE')}
   const reusable=['received','published','verified'].includes(i.state);const file=root+'/'+i.temp_path;
   if(!reusable){if(fs.existsSync(file)){fs.renameSync(file,file+'.interrupted-'+crypto.randomUUID());syncDir(root+'/staging')};db.prepare("UPDATE upload_intents SET state='receiving' WHERE upload_id=?").run(id);fd=fs.openSync(file,'wx',publicationMode()!=='legacy'?0o640:0o600)}
   let count=0;const digest=crypto.createHash('sha256');
   for await(const chunk of readable.iterator({destroyOnReturn:false})){count+=chunk.length;if(count>limit)fail(413,'ORIGINAL_TOO_LARGE');digest.update(chunk);if(fd!==undefined){let written=0;while(written<chunk.length)written+=fs.writeSync(fd,chunk,written,chunk.length-written)}}
   if(count!==i.expected_bytes||digest.digest('hex')!==i.expected_sha256)fail(422,'CONTENT_IDENTITY_MISMATCH');recheckUpload(recheck,i);
   if(fd!==undefined){fs.fsyncSync(fd);fs.closeSync(fd);fd=undefined;syncDir(root+'/staging');await fault('media.temp-synced');recheckUpload(recheck,i);db.prepare("UPDATE upload_intents SET state='received' WHERE upload_id=?").run(id)}
   return {uploadId:id,state:reusable?i.state:'received'};
  }catch(e){if(fd!==undefined)fs.closeSync(fd);readable.resume();if(!['published','verified'].includes(i.state))db.prepare("UPDATE upload_intents SET state='failed' WHERE upload_id=?").run(id);throw e}finally{active.delete(id)}
 },
 async complete(ctx,id,input,recheck){stamp(ctx,input);const i=intent(ctx,id);if(active.has(id))fail(409,'UPLOAD_BUSY');active.add(id);
  try{const a=db.prepare('SELECT * FROM media_assets WHERE asset_id=?').get(i.asset_id);const verifyStored=()=>{const actual=fileIdentity(root+'/'+a.relative_key);if(actual.bytes!==a.bytes||actual.sha256!==a.sha256)fail(503,'ORIGINAL_INTEGRITY_FAILURE')};if(a.state==='verified'){verifyStored();return {assetId:a.asset_id,state:'verified'}}
   if(!['received','published'].includes(i.state))fail(409,'UPLOAD_NOT_RECEIVED');const temp=root+'/'+i.temp_path,original=root+'/'+a.relative_key;
   if(!fs.existsSync(original)){const f=fileIdentity(temp);if(f.bytes!==i.expected_bytes||f.sha256!==i.expected_sha256)fail(422,'CONTENT_IDENTITY_MISMATCH');publishImmutable(temp,original,f)}
   await fault('media.published');recheckUpload(recheck,i);verifyStored();const info=generateVariants(root,a);recheckUpload(recheck,i);verifyStored();
   db.transaction(()=>{db.prepare("UPDATE media_assets SET state='verified',width=?,height=?,source_verified=1 WHERE asset_id=?").run(info.width,info.height,a.asset_id);for(const v of info.variants)db.prepare('INSERT OR REPLACE INTO media_variants VALUES (?,?,?,?,?,?,?,?,?)').run(a.asset_id,v.variant,a.origin_kind==='sticker-upload'?'sticker-Pillow-13.0.0':'Pillow-13.0.0',v.relative_key,v.bytes,v.sha256,v.width,v.height,'ready');db.prepare("UPDATE upload_intents SET state='verified' WHERE upload_id=?").run(id)}).immediate();
   await fault('media.db-committed');return {assetId:a.asset_id,state:'verified'};
  }finally{active.delete(id)}
 }
 };
}
