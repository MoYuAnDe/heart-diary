import {randomUUID} from 'node:crypto';
import {fail} from '../auth/authorize.mjs';
import {recordBusinessEvent} from '../admin/audit.mjs';
import {requestHash} from '../commands/canonical.mjs';
import {albumCaptionCommentId,readAlbumPhoto,writeAlbumPhotoRevision} from './album.mjs';
import {albumCommentRole,parseAlbumCommentCommand,validAlbumCommentRow} from './album-comments-contract.mjs';

function visiblePhoto(db,ctx,photoId){
 if(!albumCommentRole(ctx?.role))fail(403,'FORBIDDEN');
 // Reuse the existing photo access boundary, including absence/deletion.
 return readAlbumPhoto(db,ctx,photoId);
}
const iso=ms=>new Date(ms).toISOString();
function project(row,ctx){
 const own=row.deleted_at===null&&row.author_role===ctx.role;
 return {id:row.id,photoId:row.photo_id,role:row.author_role,content:row.content,
  createdAt:iso(row.created_at),updatedAt:iso(row.updated_at),revision:row.revision,
  deletedAt:row.deleted_at===null?null:iso(row.deleted_at),canEdit:own,canDelete:own};
}
function captionRow(db,photo){
 const record=JSON.parse(db.prepare('SELECT payload_json FROM album_photos WHERE id=?').get(photo.id).payload_json);
 const match=record.captionCommentId;
 if(!match&&!photo.caption?.trim())return null;
 const id=albumCaptionCommentId(photo.id,record.captionSourceRevision??0);
 const linked=db.prepare('SELECT * FROM album_comments WHERE photo_id=? AND id=?').get(photo.id,match??id);
 if(linked||match)return linked??null;
 // Only current writes or an untouched native upload establish the caption author.
 const untouchedUpload=record.mediaProvenance?.kind==='upload'&&photo.revision===1;
 const author=record.captionAuthorRole??(untouchedUpload?photo.uploaderRole:null);
 const role=albumCommentRole(author)?author:null;
 const attributed=role&&db.prepare(`SELECT * FROM album_comments WHERE photo_id=? AND author_role=?
  AND content=? AND deleted_at IS NULL ORDER BY created_at,id LIMIT 1`).get(photo.id,role,photo.caption.trim());
 if(attributed)return attributed;
 const created=untouchedUpload?Date.parse(photo.createdAt):NaN;
 return {id,photo_id:photo.id,author_role:role,content:photo.caption,created_at:Number.isFinite(created)?created:null,
  updated_at:Number.isFinite(created)?created:null,revision:photo.revision,deleted_at:null,virtual:true};
}
function captionEditable(row){
 return validAlbumCommentRow({...row,content:row.content.trim(),created_at:Math.max(0,row.created_at??0),updated_at:Math.max(0,row.updated_at??0)});
}
function projectCaption(row,ctx){
 if(!row.virtual)return project(row,ctx);
 const own=row.author_role===ctx.role&&captionEditable(row);
 return {id:row.id,photoId:row.photo_id,role:row.author_role,content:row.content,
  createdAt:row.created_at===null?null:iso(row.created_at),updatedAt:row.updated_at===null?null:iso(row.updated_at),
  revision:row.revision,deletedAt:null,canEdit:own,canDelete:own};
}
export function readAlbumComments(db,ctx,photoId,id=null){
 const photo=visiblePhoto(db,ctx,photoId),caption=captionRow(db,photo);
 if(id!==null){
  if(caption?.id===id)return projectCaption(caption,ctx);
  const row=db.prepare('SELECT * FROM album_comments WHERE photo_id=? AND id=?').get(photoId,id);
  if(!row)fail(404,'NOT_FOUND');
  return project(row,ctx);
 }
 const comments=db.prepare('SELECT * FROM album_comments WHERE photo_id=? AND deleted_at IS NULL ORDER BY created_at,id')
  .all(photoId).map(row=>project(row,ctx));
 // Older clients still read the photo's caption and the original comments array.
 return {photoId,comments,captionComment:caption?.deleted_at===null?projectCaption(caption,ctx):null};
}

export function executeAlbumCommentCommand(db,ctx,input,method,photoId,id,now,abort=()=>false){
 return db.transaction(()=>{
  const photo=visiblePhoto(db,ctx,photoId);
  const e=parseAlbumCommentCommand(method,photoId,id,input);
  if(e.deviceId!==ctx.deviceId)fail(403,'DEVICE_MISMATCH');
  if(e.datasetEpoch!==ctx.datasetEpoch)fail(409,'DATASET_CHANGED');
  const create=method==='POST',commentId=create?e.payload.commentId:id;
  const path='/api/v2/album/'+encodeURIComponent(photoId)+'/comments'+(create?'':'/'+commentId);
  const caption=captionRow(db,photo);
  const before=db.prepare('SELECT * FROM album_comments WHERE id=?').get(commentId)??(caption?.id===commentId?caption:undefined);
  if(before&&before.photo_id!==photoId)fail(404,'NOT_FOUND');
  if(before&&(before.author_role!==ctx.role||before.virtual&&!captionEditable(before)))fail(403,'FORBIDDEN');
  const key=[ctx.role,ctx.deviceId,ctx.datasetEpoch,e.operationId],digest=requestHash(method,path,input);
  const prior=db.prepare('SELECT * FROM operation_receipts WHERE role=? AND device_id=? AND dataset_epoch=? AND operation_id=?').get(...key);
  if(prior){
   if(prior.request_hash!==digest)fail(409,'IDEMPOTENCY_MISMATCH');
   return {status:prior.status_code,result:JSON.parse(prior.result_json),replayed:true};
  }
  if(!create&&!before)fail(404,'NOT_FOUND');
  if(before&&before.deleted_at!==null)fail(409,'COMMENT_DELETED');
  if(create&&before)fail(409,'COMMENT_EXISTS');
  if((before?.revision??null)!==e.expectedRevision)fail(409,'REVISION_CONFLICT');
  const revision=(before?.revision??0)+1,stamp=Math.max(now,before?.updated_at??0);
  if(!create&&caption?.id===commentId){
   if(before.virtual){
    const originalStamp=Math.max(0,before.created_at??stamp);
    db.prepare('INSERT INTO album_comments VALUES (?,?,?,?,?,?,?,NULL)')
     .run(commentId,photoId,before.author_role,before.content.trim(),originalStamp,originalStamp,before.revision);
   }
   const row=db.prepare('SELECT * FROM album_photos WHERE id=?').get(photoId);
   const at=Math.max(stamp,row.updated_at);
   const value={...JSON.parse(row.payload_json),captionCommentId:commentId,captionAuthorRole:ctx.role,
    caption:method==='DELETE'?'':e.payload.content,updatedAt:iso(at)};
   const photoRevision=writeAlbumPhotoRevision(db,row,value,ctx.role,e.operationId,at);
   db.prepare('INSERT INTO change_log(entity_type,entity_id,revision,operation_id,event_type,at) VALUES (?,?,?,?,?,?)')
    .run('album-photo',photoId,photoRevision,e.operationId,'PATCH',at);
  }
  let historyId=null;
  if(create)db.prepare('INSERT INTO album_comments(id,photo_id,author_role,content,created_at,updated_at,revision,deleted_at) VALUES (?,?,?,?,?,?,?,NULL)')
   .run(commentId,photoId,ctx.role,e.payload.content,stamp,stamp,revision);
  else if(method==='DELETE'){
   if(db.prepare('SELECT schema_version FROM dataset_meta').get()?.schema_version>=21){
    historyId=randomUUID();
    db.prepare(`INSERT INTO album_comment_delete_history
      (history_id,comment_id,from_revision,content,updated_at,deleted_at,operation_id) VALUES (?,?,?,?,?,?,?)`)
      .run(historyId,commentId,before.revision,before.virtual?before.content.trim():before.content,Math.max(0,before.updated_at??0),stamp,e.operationId);
   }
   db.prepare('UPDATE album_comments SET content=NULL,updated_at=?,revision=?,deleted_at=? WHERE id=?')
    .run(stamp,revision,stamp,commentId);
  }
  else db.prepare('UPDATE album_comments SET content=?,updated_at=?,revision=? WHERE id=?')
   .run(e.payload.content,stamp,revision,commentId);
  if(abort())fail(503,'TRANSACTION_ABORTED');
  if(method==='DELETE')recordBusinessEvent(db,ctx,{eventType:'album_comment_deleted',owner:before.author_role,
   targetType:'album_comment',targetId:commentId,versionId:historyId,operationId:e.operationId,
   before:{revision:before.revision},after:{revision,state:'deleted'}},stamp);
  const result={kind:'album_comment',id:commentId,photoId,revision};
  db.prepare('INSERT INTO change_log(entity_type,entity_id,revision,operation_id,event_type,at) VALUES (?,?,?,?,?,?)')
   .run(result.kind,commentId,revision,e.operationId,method,stamp);
  db.prepare('INSERT INTO operation_receipts VALUES (?,?,?,?,?,?,?,?,?,?,?)')
   .run(...key,digest,200,JSON.stringify(result),result.kind,commentId,revision,stamp);
  return {status:200,result,replayed:false};
 }).immediate();
}
