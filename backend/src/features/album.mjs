import crypto from 'node:crypto';
import {fail} from '../auth/authorize.mjs';
import {recordBusinessEvent} from '../admin/audit.mjs';
import {requestHash} from '../commands/canonical.mjs';
import {albumDateValid,albumIdValid,parseAlbumCommand} from './album-contract.mjs';
const allowed=ctx=>{if(!['peng','ping','admin'].includes(ctx?.role))fail(403,'FORBIDDEN')};
const editable=(ctx,p)=>ctx.role==='admin'||ctx.role===p.uploaderRole;
export function projectAlbumPhoto(row,ctx){const p=JSON.parse(row.payload_json);return {...Object.fromEntries(['id','assetId','uploaderRole','photoDate','datePrecision','caption','sortOrder','originalFilename','originalTakenAt','createdAt','updatedAt','hasOriginal'].map(k=>[k,p[k]])),revision:row.revision,canEdit:editable(ctx,p)}}
export function readAlbumPhoto(db,ctx,id){allowed(ctx);const row=db.prepare('SELECT * FROM album_photos WHERE id=? AND deleted_at IS NULL').get(id);if(!row)fail(404,'NOT_FOUND');return projectAlbumPhoto(row,ctx)}
export function albumCaptionCommentId(photoId,sourceRevision=0){
 const hash=crypto.createHash('sha256').update(`album-caption:${photoId}:${sourceRevision}`).digest('hex');
 return `${hash.slice(0,8)}-${hash.slice(8,12)}-5${hash.slice(13,16)}-a${hash.slice(17,20)}-${hash.slice(20,32)}`;
}
export function writeAlbumPhotoRevision(db,row,value,actor,operationId,now,deletedAt=null){
 const revision=row.revision+1;
 db.prepare('INSERT INTO album_photo_history VALUES (?,?,?,?,?,?,?,?)')
  .run(crypto.randomUUID(),row.id,row.revision,revision,actor,operationId,now,row.payload_json);
 db.prepare('UPDATE album_photos SET payload_json=?,revision=?,deleted_at=?,updated_at=? WHERE id=?')
  .run(JSON.stringify(value),revision,deletedAt,now,row.id);
 db.prepare("UPDATE media_links SET revision=?,deleted_at=? WHERE owner_type='album-photo' AND owner_id=? AND deleted_at IS NULL")
  .run(revision,deletedAt,row.id);
 return revision;
}
function query(params){
 if([...params.keys()].some(k=>!['year','month','date','cursor'].includes(k)||params.getAll(k).length!==1))fail(400,'INVALID_QUERY');
 const filters=['year','month','date'].filter(k=>params.has(k));if(filters.length>1)fail(400,'INVALID_QUERY');
 const kind=filters[0],value=kind?params.get(kind):null,precision={year:'year',month:'month',date:'day'}[kind];if(kind&&!albumDateValid(value,precision))fail(400,'INVALID_QUERY');
 const tag=kind?kind+'='+value:'',where=['deleted_at IS NULL'],args=[];
 if(kind){where.push(kind==='date'?"json_extract(payload_json,'$.photoDate')=?":"(json_extract(payload_json,'$.photoDate')=? OR json_extract(payload_json,'$.photoDate') LIKE ?)");args.push(value);if(kind!=='date')args.push(value+'-%')}
 if(params.has('cursor')){const raw=params.get('cursor');try{if(!raw||raw.length>1600||!/^[A-Za-z0-9_-]+$/.test(raw)||Buffer.from(raw,'base64url').toString('base64url')!==raw)throw Error();const c=JSON.parse(Buffer.from(raw,'base64url').toString('utf8'));if(!Array.isArray(c)||c.length!==3||c[0]!==1||c[1]!==tag||!Array.isArray(c[2])||c[2].length!==4)throw Error();const [date,order,time,id]=c[2];if(!(date===''||['year','month','day'].some(p=>albumDateValid(date,p)))||!Number.isSafeInteger(order)||!(time===''||typeof time==='string'&&Number.isFinite(Date.parse(time)))||!albumIdValid(id))throw Error();where.push("(COALESCE(json_extract(payload_json,'$.photoDate'),''),json_extract(payload_json,'$.sortOrder'),COALESCE(json_extract(payload_json,'$.createdAt'),''),id)<(?,?,?,?)");args.push(...c[2])}catch{fail(400,'INVALID_CURSOR')}}
 return {where:where.join(' AND '),args,tag};
}
export function readAlbum(db,ctx,params=new URLSearchParams()){
 allowed(ctx);const q=query(params),rows=db.prepare("SELECT * FROM album_photos WHERE "+q.where+" ORDER BY COALESCE(json_extract(payload_json,'$.photoDate'),'') DESC,json_extract(payload_json,'$.sortOrder') DESC,COALESCE(json_extract(payload_json,'$.createdAt'),'') DESC,id DESC LIMIT 37").all(...q.args),photos=rows.slice(0,36).map(r=>projectAlbumPhoto(r,ctx)),last=photos.at(-1),dayCounts={};
 if(photos.length&&db.prepare('SELECT schema_version FROM dataset_meta').get()?.schema_version>=18){
  const targets=rows.slice(0,36).map(row=>{
   const photo=JSON.parse(row.payload_json);
   const virtualCaption=photo.caption?.trim()&&!photo.captionCommentId
    ?albumCaptionCommentId(row.id,photo.captionSourceRevision??0):null;
   return [row.id,virtualCaption];
  });
  const presence=new Map(db.prepare(`
   SELECT target.key AS photo_id,
     EXISTS (SELECT 1 FROM album_comments c WHERE c.photo_id=target.key AND c.deleted_at IS NULL)
     OR (target.value IS NOT NULL AND NOT EXISTS (
      SELECT 1 FROM album_comments c WHERE c.photo_id=target.key AND c.id=target.value
     )) AS present
   FROM json_each(?) target
  `).all(JSON.stringify(Object.fromEntries(targets))).map(row=>[row.photo_id,Boolean(row.present)]));
  for(const photo of photos)photo.hasComments=presence.get(photo.id)===true;
 }
 for(const p of photos)if(p.datePrecision==='day'&&!Object.hasOwn(dayCounts,p.photoDate))dayCounts[p.photoDate]=db.prepare("SELECT count(*) n FROM album_photos WHERE deleted_at IS NULL AND json_extract(payload_json,'$.photoDate')=? AND json_extract(payload_json,'$.datePrecision')='day'").get(p.photoDate).n;
 return {photos,nextCursor:rows.length>36&&last?Buffer.from(JSON.stringify([1,q.tag,[last.photoDate??'',last.sortOrder,last.createdAt??'',last.id]])).toString('base64url'):null,dayCounts};
}
export function executeAlbumCommand(db,ctx,input,method,id,now,abort=()=>false){return db.transaction(()=>{
 const e=parseAlbumCommand(method,id,input);allowed(ctx);if(e.deviceId!==ctx.deviceId)fail(403,'DEVICE_MISMATCH');if(e.datasetEpoch!==ctx.datasetEpoch)fail(409,'DATASET_CHANGED');
 const before=db.prepare('SELECT * FROM album_photos WHERE id=?').get(id),old=before?JSON.parse(before.payload_json):null;
 // Authorization is evaluated even for retries. Tombstones retain attribution.
 if(old&&!editable(ctx,old))fail(403,'FORBIDDEN');
 const key=[ctx.role,ctx.deviceId,ctx.datasetEpoch,e.operationId],digest=requestHash(method,'/api/v2/album/'+encodeURIComponent(id),input),prior=db.prepare('SELECT * FROM operation_receipts WHERE role=? AND device_id=? AND dataset_epoch=? AND operation_id=?').get(...key);
 if(prior){if(prior.request_hash!==digest)fail(409,'IDEMPOTENCY_MISMATCH');return {status:prior.status_code,result:JSON.parse(prior.result_json),replayed:true}}
 if(before?.deleted_at!==null&&before)fail(409,'ALBUM_DELETED');
 if(method!=='PUT'&&!before)fail(404,'NOT_FOUND');if((before?.revision??null)!==e.expectedRevision)fail(409,'REVISION_CONFLICT');if(method==='PUT'&&before)fail(409,'ALBUM_EXISTS');if(method==='PUT'&&e.expectedRevision!==null)fail(409,'REVISION_CONFLICT');
 const p=e.payload,revision=(before?.revision??0)+1,stamp=new Date(now).toISOString();
 if(method==='PUT'){
  const a=db.prepare("SELECT * FROM media_assets WHERE asset_id=? AND state='verified' AND source_verified=1 AND source_sha256=sha256").get(p.assetId);if(!a)fail(409,'MEDIA_NOT_VERIFIED');
  // Reusing a verified original already visible through another business link is allowed.
  const visible=db.prepare('SELECT 1 FROM media_links WHERE asset_id=? AND deleted_at IS NULL').get(p.assetId);if(ctx.role!=='admin'&&a.owner_role!==ctx.role&&!visible)fail(403,'FORBIDDEN');
  const legacy=db.prepare("SELECT payload_json FROM album_photos WHERE asset_id=? AND json_extract(payload_json,'$.mediaProvenance.kind')='legacy-mapping'").all(p.assetId).map(r=>JSON.parse(r.payload_json));
  // Deleted records keep their source proof: changing album identity must not
  // turn an imported display derivative into a claimed camera original.
  if(a.origin_kind==='legacy-album-display'||legacy.some(p=>!p.hasOriginal)&&!legacy.some(p=>p.hasOriginal))fail(409,'ORIGINAL_REQUIRED');
  const value={id,assetId:p.assetId,uploaderRole:ctx.role,photoDate:p.photoDate,datePrecision:p.datePrecision,caption:p.caption,captionAuthorRole:ctx.role,sortOrder:0,originalFilename:p.originalFilename,originalTakenAt:p.originalTakenAt??null,createdAt:stamp,updatedAt:stamp,hasOriginal:true,mediaProvenance:{kind:'upload',assetId:p.assetId,hasOriginal:true}};
  db.prepare('INSERT INTO album_photos VALUES (?,?,?,?,?,?,?)').run(id,p.assetId,JSON.stringify(value),'{}',revision,null,now);
  db.prepare('INSERT INTO media_links VALUES (?,?,?,?,?,?,?,NULL)').run(crypto.randomUUID(),'couple-lab','album-photo',id,p.assetId,0,revision);
 }else{
  const value=method==='DELETE'?{...old,updatedAt:stamp}:{...old,photoDate:p.photoDate,datePrecision:p.datePrecision,caption:p.caption,updatedAt:stamp};
  if(method==='PATCH'&&p.caption!==old.caption){
   value.captionAuthorRole=ctx.role;
   if(old.captionCommentId){value.captionSourceRevision=revision;delete value.captionCommentId;}
  }
  writeAlbumPhotoRevision(db,before,value,ctx.role,e.operationId,now,method==='DELETE'?now:null);
 }
 if(method==='DELETE')recordBusinessEvent(db,ctx,{eventType:'album_deleted',owner:old.uploaderRole,targetType:'album_photo',targetId:id,
  operationId:e.operationId,before:{revision:before.revision},after:{revision,state:'deleted'}},now);
 if(abort())fail(503,'TRANSACTION_ABORTED');const result={kind:'album-photo',id,revision};db.prepare('INSERT INTO change_log(entity_type,entity_id,revision,operation_id,event_type,at) VALUES (?,?,?,?,?,?)').run('album-photo',id,revision,e.operationId,method,now);db.prepare('INSERT INTO operation_receipts VALUES (?,?,?,?,?,?,?,?,?,?,?)').run(...key,digest,200,JSON.stringify(result),'album-photo',id,revision,now);return {status:200,result,replayed:false};
 }).immediate()}
