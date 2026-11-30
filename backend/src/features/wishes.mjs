import {fail} from '../auth/authorize.mjs';
import {recordBusinessEvent} from '../admin/audit.mjs';
import {requestHash} from '../commands/canonical.mjs';
import {businessDate} from './couple-contract.mjs';
import {readEntries} from '../entries/queries.mjs';
import {parseWishCommand,mergeWish,validateWish} from './wishes-contract.mjs';
const project=(db,r)=>{const w=JSON.parse(r.payload_json);return {...w,revision:r.revision,deletedAt:r.deleted_at,entryAvailable:typeof w.entry==='string'&&readEntries(db).some(e=>e.id===w.entry),entrySummary:(()=>{const e=typeof w.entry==='string'?readEntries(db).find(e=>e.id===w.entry):null;return e?{id:e.id,date:e.date,text:e.text}:null})(),display:{phase:validateWish(w)?'valid':'invalid',label:validateWish(w)?'':'资料需核对'}}};
export function readWishes(db,now=Date.now()){return {today:businessDate(now),wishes:db.prepare('SELECT * FROM wishes WHERE deleted_at IS NULL ORDER BY json_extract(payload_json,\'$.legacyOrder\'),id').all().map(r=>project(db,r))}}
export function readWish(db,id){const r=db.prepare('SELECT * FROM wishes WHERE id=?').get(id);if(!r)fail(404,'NOT_FOUND');return project(db,r)}
// Diary reading is shared for authenticated roles in the existing service. Reuse exactly those active rows.
export function readWishEntries(db,ctx){if(!['peng','ping','admin'].includes(ctx.role))fail(403,'FORBIDDEN');return {entries:readEntries(db).map(e=>({id:e.id,date:e.date,text:e.text,revision:db.prepare("SELECT revision FROM entity_versions WHERE entity_type='entry' AND entity_id=?").get(e.id).revision}))}}
export function executeWishCommand(db,ctx,input,method,id,now,abort=()=>false){return db.transaction(()=>{
 const envelope=parseWishCommand(method,id,input),path='/api/v2/wishes/'+id;
 if(!['peng','ping','admin'].includes(ctx.role))fail(403,'FORBIDDEN');if(envelope.deviceId!==ctx.deviceId)fail(403,'DEVICE_MISMATCH');if(envelope.datasetEpoch!==ctx.datasetEpoch)fail(409,'DATASET_CHANGED');
 const key=[ctx.role,ctx.deviceId,ctx.datasetEpoch,envelope.operationId],digest=requestHash(method,path,input),prior=db.prepare('SELECT * FROM operation_receipts WHERE role=? AND device_id=? AND dataset_epoch=? AND operation_id=?').get(...key);
 if(prior){if(prior.request_hash!==digest)fail(409,'IDEMPOTENCY_MISMATCH');return {status:prior.status_code,result:JSON.parse(prior.result_json),replayed:true}}
 const before=db.prepare('SELECT * FROM wishes WHERE id=?').get(id);if((before?.revision??null)!==envelope.expectedRevision)fail(409,'REVISION_CONFLICT');if(before?.deleted_at!==undefined&&before.deleted_at!==null)fail(409,'WISH_DELETED');if(method==='DELETE'&&!before)fail(404,'NOT_FOUND');
 const revision=(before?.revision??0)+1;
 if(method==='DELETE'){
  db.prepare('UPDATE wishes SET revision=?,deleted_at=?,updated_at=? WHERE id=?').run(revision,now,now,id);
  recordBusinessEvent(db,ctx,{eventType:'wish_deleted',targetType:'wish',targetId:id,owner:JSON.parse(before.payload_json).addedBy??null,
   operationId:envelope.operationId,before:{revision:before.revision},after:{revision,state:'deleted'}},now);
 }
 else{if(envelope.payload.entryId!==null&&!readEntries(db).some(e=>e.id===envelope.payload.entryId))fail(409,'ENTRY_UNAVAILABLE');const order=db.prepare('SELECT COALESCE(MAX(json_extract(payload_json,\'$.legacyOrder\')),-1)+1 n FROM wishes').get().n,value=mergeWish(before?JSON.parse(before.payload_json):null,envelope.payload,ctx,now,order);db.prepare('INSERT INTO wishes VALUES (?,?,?,NULL,?) ON CONFLICT(id) DO UPDATE SET payload_json=excluded.payload_json,revision=excluded.revision,updated_at=excluded.updated_at').run(id,JSON.stringify(value),revision,now)}
 if(abort())fail(503,'TRANSACTION_ABORTED');const result={kind:'wish',id,revision};db.prepare('INSERT INTO change_log(entity_type,entity_id,revision,operation_id,event_type,at) VALUES (?,?,?,?,?,?)').run('wish',id,revision,envelope.operationId,method,now);
 db.prepare('INSERT INTO operation_receipts VALUES (?,?,?,?,?,?,?,?,?,?,?)').run(...key,digest,200,JSON.stringify(result),'wish',id,revision,now);return {status:200,result,replayed:false};
 }).immediate()}
