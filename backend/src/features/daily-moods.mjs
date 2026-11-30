import {recordBusinessEvent} from '../admin/audit.mjs';
import {fail} from '../auth/authorize.mjs';import {requestHash} from '../commands/canonical.mjs';import {businessDate,realDate} from './couple-contract.mjs';
import {dailyMoodOptions,parseDailyMoodCommand,dailyMoodTarget,mergeDailyMood} from './daily-moods-contract.mjs';
const actor=ctx=>{if(!ctx||!['peng','ping','admin'].includes(ctx.role))fail(403,'FORBIDDEN')};
function project(row,ctx,today){const n=JSON.parse(row.payload_json);return {...n,revision:row.revision,deletedAt:row.deleted_at,canEdit:row.deleted_at===null&&n.date<=today&&(ctx.role==='admin'||ctx.role===n.role&&n.date===today),canDelete:row.deleted_at===null&&ctx.role==='admin'}}
export function readDailyMoods(db,ctx,now=Date.now(),date=null,history=false){
 actor(ctx);const today=businessDate(now);date=date??today;if(!realDate(date))fail(400,'INVALID_DATE');if(history&&ctx.role!=='admin')fail(403,'FORBIDDEN');const selected=db.prepare('SELECT * FROM daily_moods WHERE date=? ORDER BY role').all(date),rows=history?db.prepare('SELECT * FROM daily_moods WHERE deleted_at IS NULL ORDER BY date DESC,role').all():selected.filter(r=>r.deleted_at===null);
 return {date,today,dailyMoods:rows.map(r=>project(r,ctx,today)),slots:['peng','ping'].map(role=>{const r=selected.find(r=>r.role===role);return {role,date,id:r?.id??null,revision:r?.revision??null,deletedAt:r?.deleted_at??null}}),options:dailyMoodOptions};
}
export function executeDailyMoodCommand(db,ctx,input,method,now,abort=()=>false){return db.transaction(()=>{
 const e=parseDailyMoodCommand(method,input);actor(ctx);if(e.deviceId!==ctx.deviceId)fail(403,'DEVICE_MISMATCH');if(e.datasetEpoch!==ctx.datasetEpoch)fail(409,'DATASET_CHANGED');const key=[ctx.role,ctx.deviceId,ctx.datasetEpoch,e.operationId],digest=requestHash(method,'/api/v2/daily-moods',input),prior=db.prepare('SELECT * FROM operation_receipts WHERE role=? AND device_id=? AND dataset_epoch=? AND operation_id=?').get(...key);
 if(prior){if(prior.request_hash!==digest)fail(409,'IDEMPOTENCY_MISMATCH');return {status:prior.status_code,result:JSON.parse(prior.result_json),replayed:true}}
 const role=dailyMoodTarget(method,e.payload,ctx,now),date=e.payload.date,before=db.prepare('SELECT * FROM daily_moods WHERE role=? AND date=?').get(role,date);if((before?.revision??null)!==e.expectedRevision)fail(409,'REVISION_CONFLICT');if(before?.deleted_at!=null&&(method==='DELETE'||ctx.role!=='admin'))fail(409,'DAILY_MOOD_DELETED');
 const revision=(before?.revision??0)+1;let id=before?.id;if(method==='DELETE'){
  if(!before)fail(404,'NOT_FOUND');
  db.prepare('UPDATE daily_moods SET revision=?,deleted_at=?,updated_at=? WHERE id=?').run(revision,now,now,id);
  recordBusinessEvent(db,ctx,{eventType:'daily_mood_deleted',targetType:'daily_mood',targetId:id,owner:before.role,
   operationId:e.operationId,before:{revision:before.revision},after:{revision,state:'deleted'}},now);
 }else{const n=mergeDailyMood(before?JSON.parse(before.payload_json):null,e.payload,role,now);id=n.id;db.prepare('INSERT INTO daily_moods VALUES (?,?,?,?,?,NULL,?) ON CONFLICT(role,date) DO UPDATE SET payload_json=excluded.payload_json,revision=excluded.revision,deleted_at=NULL,updated_at=excluded.updated_at').run(id,role,date,JSON.stringify(n),revision,now)}
 if(abort())fail(503,'TRANSACTION_ABORTED');const result={kind:'daily_mood',id,revision};db.prepare('INSERT INTO change_log(entity_type,entity_id,revision,operation_id,event_type,at) VALUES (?,?,?,?,?,?)').run('daily_mood',id,revision,e.operationId,method,now);db.prepare('INSERT INTO operation_receipts VALUES (?,?,?,?,?,?,?,?,?,?,?)').run(...key,digest,200,JSON.stringify(result),'daily_mood',id,revision,now);return {status:200,result,replayed:false};
 }).immediate()}
