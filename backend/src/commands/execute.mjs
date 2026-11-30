import {createActivity,retireEntryActivity} from '../features/notifications-events.mjs';
import {unlinkWishes} from '../wishes/entry-links.mjs';
import crypto from 'node:crypto';import {fail,authorize} from '../auth/authorize.mjs';import {validateContract,validateSchema} from '../protocol/contracts.mjs';import {ownerFor,purgeMarker,assertNotPurged} from '../entries/queries.mjs';import {saveEntry} from '../entries/service.mjs';import {requestHash} from './canonical.mjs';
import {restoreEntry} from '../entries/restore.mjs';
import {purgeEntry} from '../trash/service.mjs';
import {parseEntryV2} from '../entries/contract.mjs';import {saveEntryV2} from '../entries/v2.mjs';
import {parseFavoriteCommand,authorizeFavorite,saveFavorite} from '../entries/favorite.mjs';
import {recordBusinessEvent} from '../admin/audit.mjs';
const delSchema={type:'object',additionalProperties:false,required:['operationId','deviceId','datasetEpoch','expectedRevision','payload'],properties:{operationId:{type:'string',pattern:'^[A-Za-z0-9_-]{1,80}$'},deviceId:{type:'string',pattern:'^[A-Za-z0-9_-]{1,80}$'},datasetEpoch:{type:'string',pattern:'^[A-Za-z0-9_-]{1,80}$'},expectedRevision:{type:'integer',minimum:1},payload:{type:'object',additionalProperties:false,required:['entryId'],properties:{entryId:{type:'string',pattern:'^[A-Za-z0-9_-]{1,80}$'}}}}};
const restoreSchema=structuredClone(delSchema);restoreSchema.properties.payload.properties.historyId={type:'string',pattern:'^[A-Za-z0-9_-]{1,80}$'};
const purgeSchema=structuredClone(delSchema);purgeSchema.properties.payload.required.push('confirm');purgeSchema.properties.payload.properties.confirm={const:'这个操作无法撤销。'};
export function executeCommand(db,ctx,envelope,method,path,now,failTransaction,mediaRoot){return db.transaction(()=>{
 if(envelope?.deviceId!==ctx.deviceId)fail(403,'DEVICE_MISMATCH');if(envelope?.datasetEpoch!==ctx.datasetEpoch)fail(409,'DATASET_CHANGED');
 const purge=method==='POST'&&/^\/api\/v1\/entries\/[A-Za-z0-9_-]{1,80}\/purge$/.test(path),favorite=method==='PATCH'&&/^\/api\/v2\/entries\/[A-Za-z0-9_-]{1,80}\/favorite$/.test(path),v2=method==='PUT'&&path.startsWith('/api/v2/');
 if(favorite)parseFavoriteCommand(envelope);
 if(v2)parseEntryV2(envelope);
 if(!(favorite|| (method==='DELETE'?validateSchema(delSchema,envelope):method==='POST'?validateSchema(purge?purgeSchema:restoreSchema,envelope):v2||validateContract('api',envelope)))||path!=='/api/v'+(v2||favorite?'2':'1')+'/entries/'+envelope.payload.entryId+(favorite?'/favorite':purge?'/purge':method==='POST'?'/restore':''))fail(400,'INVALID_COMMAND');
 const id=envelope.payload.entryId,owner=ownerFor(db,id);if(favorite){if(!owner)fail(404,'NOT_FOUND');authorizeFavorite(ctx,owner)}else if(owner)authorize(ctx,owner);
 if(!purge)assertNotPurged(db,id);
 const digest=requestHash(method,path,envelope);const key=[ctx.role,ctx.deviceId,ctx.datasetEpoch,envelope.operationId];const prior=db.prepare('SELECT * FROM operation_receipts WHERE role=? AND device_id=? AND dataset_epoch=? AND operation_id=?').get(...key);
 if(prior){if(prior.request_hash!==digest)fail(409,'IDEMPOTENCY_MISMATCH');return {status:prior.status_code,result:JSON.parse(prior.result_json),replayed:true}}
 // Previously committed receipts stay replayable; a new move always requires the stored owner.
 if(method==='DELETE'&&owner!==ctx.role){if(!owner)fail(404,'NOT_FOUND');fail(403,'FORBIDDEN')}
 const schema=db.prepare('SELECT schema_version FROM dataset_meta').get().schema_version;
 if((v2||favorite)&&schema<2)fail(426,'SCHEMA_UPGRADE_REQUIRED');if(method==='PUT'&&!v2&&schema>=2)fail(426,'CLIENT_UPGRADE_REQUIRED');
 const alreadyPurged=purge&&!!purgeMarker(db,id);
 const result=purge?purgeEntry(db,ctx,envelope,now):favorite?saveFavorite(db,ctx,envelope,now):method==='POST'?restoreEntry(db,ctx,envelope,now,mediaRoot):v2?saveEntryV2(db,ctx,envelope,now):saveEntry(db,ctx,envelope,method,now);if(method==='DELETE'&&schema>=6)unlinkWishes(db,id,envelope.operationId,now);if(failTransaction())fail(503,'TRANSACTION_ABORTED');
 if(method==='DELETE'||method==='POST'&&!purge)recordBusinessEvent(db,ctx,{eventType:method==='DELETE'?'entry_deleted':'entry_restored',
  owner,targetType:'entry',targetId:id,versionId:result.restoredFrom,operationId:envelope.operationId,
  before:{revision:envelope.expectedRevision},after:{revision:result.revision,state:method==='DELETE'?'deleted':'active',restoredFrom:result.restoredFrom}},now);
 if(!purge){if(schema>=11){if(method==='DELETE')retireEntryActivity(db,id,now);else if(method==='PUT'&&envelope.expectedRevision===null)createActivity(db,ctx.role,'entry_created','entry',id,now,{metadata:JSON.stringify({date:envelope.payload.date})})}else db.prepare('INSERT INTO notifications VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)').run(crypto.randomUUID(),JSON.stringify(key),ctx.role==='peng'?'ping':'peng',ctx.role,method==='DELETE'?'entry.deleted':'entry.saved','entry',id,null,null,now,null,'{}',result.revision,null)}
 if(!alreadyPurged)db.prepare('INSERT INTO change_log(entity_type,entity_id,revision,operation_id,event_type,at) VALUES (?,?,?,?,?,?)').run('entry',id,result.revision,envelope.operationId,purge?'PURGE':method,now);
 db.prepare('INSERT INTO operation_receipts VALUES (?,?,?,?,?,?,?,?,?,?,?)').run(...key,digest,200,JSON.stringify(result),'entry',id,result.revision,now);return {status:200,result,replayed:false};
 }).immediate()}
