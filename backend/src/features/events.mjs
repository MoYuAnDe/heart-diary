import {fail} from '../auth/authorize.mjs';
import {recordBusinessEvent} from '../admin/audit.mjs';
import {requestHash} from '../commands/canonical.mjs';
import {businessDate} from './couple-contract.mjs';
import {parseEventCommand,mergeEvent,projectEvent,sortEvents} from './events-contract.mjs';
export const eventFromRow=r=>({...JSON.parse(r.payload_json),revision:r.revision,deletedAt:r.deleted_at});
export function readEvents(db,now=Date.now()){const today=businessDate(now);return{today,events:sortEvents(db.prepare('SELECT * FROM events WHERE deleted_at IS NULL').all().map(r=>projectEvent(eventFromRow(r),today)))}}
export function readEvent(db,id,now=Date.now()){const r=db.prepare('SELECT * FROM events WHERE id=?').get(id);if(!r)fail(404,'NOT_FOUND');return projectEvent(eventFromRow(r),businessDate(now))}
export function executeEventCommand(db,ctx,input,method,id,now,abort=()=>false){return db.transaction(()=>{
 const envelope=parseEventCommand(method,id,input),path='/api/v2/events/'+id;
 if(!['peng','ping','admin'].includes(ctx.role))fail(403,'FORBIDDEN');if(envelope.deviceId!==ctx.deviceId)fail(403,'DEVICE_MISMATCH');if(envelope.datasetEpoch!==ctx.datasetEpoch)fail(409,'DATASET_CHANGED');
 const key=[ctx.role,ctx.deviceId,ctx.datasetEpoch,envelope.operationId],digest=requestHash(method,path,input),prior=db.prepare('SELECT * FROM operation_receipts WHERE role=? AND device_id=? AND dataset_epoch=? AND operation_id=?').get(...key);
 if(prior){if(prior.request_hash!==digest)fail(409,'IDEMPOTENCY_MISMATCH');return{status:prior.status_code,result:JSON.parse(prior.result_json),replayed:true}}
 const before=db.prepare('SELECT * FROM events WHERE id=?').get(id);if((before?.revision??null)!==envelope.expectedRevision)fail(409,'REVISION_CONFLICT');if(before?.deleted_at!==undefined&&before.deleted_at!==null)fail(409,'EVENT_DELETED');if(method==='DELETE'&&!before)fail(404,'NOT_FOUND');
 const revision=(before?.revision??0)+1;
 if(method==='DELETE'){
  db.prepare('UPDATE events SET revision=?,deleted_at=?,updated_at=? WHERE id=?').run(revision,now,now,id);
  recordBusinessEvent(db,ctx,{eventType:'event_deleted',targetType:'event',targetId:id,owner:null,
   operationId:envelope.operationId,before:{revision:before.revision},after:{revision,state:'deleted'}},now);
 }
 else{const old=before?JSON.parse(before.payload_json):{legacyOrder:db.prepare('SELECT COALESCE(MAX(json_extract(payload_json,\'$.legacyOrder\')),-1)+1 n FROM events').get().n},value=mergeEvent(old,envelope.payload);db.prepare('INSERT INTO events VALUES (?,?,?,NULL,?) ON CONFLICT(id) DO UPDATE SET payload_json=excluded.payload_json,revision=excluded.revision,updated_at=excluded.updated_at').run(id,JSON.stringify(value),revision,now)}
 if(abort())fail(503,'TRANSACTION_ABORTED');const result={kind:'event',id,revision};db.prepare('INSERT INTO change_log(entity_type,entity_id,revision,operation_id,event_type,at) VALUES (?,?,?,?,?,?)').run('event',id,revision,envelope.operationId,method,now);
 db.prepare('INSERT INTO operation_receipts VALUES (?,?,?,?,?,?,?,?,?,?,?)').run(...key,digest,200,JSON.stringify(result),'event',id,revision,now);return{status:200,result,replayed:false};
 }).immediate()}
