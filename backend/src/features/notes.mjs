import {createActivity,invalidateReceipt,activityNotifications} from './notifications-events.mjs';
import {recordBusinessEvent} from '../admin/audit.mjs';
import {fail} from '../auth/authorize.mjs';import {requestHash} from '../commands/canonical.mjs';import {businessDate,realDate} from './couple-contract.mjs';import {parseNoteCommand,mergeNote,validateNote,noteIdValid} from './notes-contract.mjs';
const role=ctx=>{if(!ctx||!['peng','ping','admin'].includes(ctx.role))fail(403,'FORBIDDEN')};
const editable=(n,ctx,today)=>ctx.role==='admin'||ctx.role===n.role&&n.date===today;
function project(r,ctx,now){const n=JSON.parse(r.payload_json),active=r.deleted_at===null;
 // Tombstones retain their exact payload in storage/backup. Shared reads expose
 // only structural identity, never imported extensions that may copy the body.
 if(!active)return {id:r.id,role:['peng','ping'].includes(n.role)?n.role:null,date:typeof n.date==='string'&&/^\d{4}-\d{2}-\d{2}$/.test(n.date)?n.date:'',content:null,stickerId:null,revision:r.revision,deletedAt:r.deleted_at,canEdit:false,canDelete:false,display:{phase:'deleted',label:'原内容已删除'}};
 return {...n,revision:r.revision,deletedAt:r.deleted_at,canEdit:active&&editable(n,ctx,businessDate(now)),canDelete:active&&ctx.role==='admin',display:{phase:validateNote(n)?'valid':'invalid',label:validateNote(n)?'':'资料需核对'}}}
const excerptSegments=new Intl.Segmenter('zh-CN',{granularity:'grapheme'});
function listProjection(row,ctx,now){const full=project(row,ctx,now),keys=['id','sequence','role','content','date','createdAt','updatedAt','legacy','stickerId','revision','deletedAt','canEdit','canDelete','display'],value=Object.fromEntries(keys.filter(k=>Object.hasOwn(full,k)).map(k=>[k,full[k]]));let end=0,count=0,truncated=false;if(typeof full.content==='string'){for(const part of excerptSegments.segment(full.content)){if(count++===120){truncated=true;break}end=part.index+part.segment.length}value.content=full.content.slice(0,end)}return {...value,contentTruncated:truncated}}
function cursorId(cursor){if(typeof cursor!=='string'||!/^[A-Za-z0-9_-]{1,640}$/.test(cursor))fail(400,'INVALID_CURSOR');const id=Buffer.from(cursor,'base64url').toString('utf8');if(!noteIdValid(id)||Buffer.from(id,'utf8').toString('base64url')!==cursor)fail(400,'INVALID_CURSOR');return id}
export function readNotes(db,ctx,now=Date.now(),cursor=null,date=null){
 role(ctx);if(date!==null&&!realDate(date))fail(400,'INVALID_DATE');
 const anchor=cursor===null?null:cursorId(cursor);if(anchor!==null&&!db.prepare("SELECT id FROM small_notes WHERE id=? AND (? IS NULL OR json_extract(payload_json,'$.date')=?)").get(anchor,date,date))fail(409,'CURSOR_NOT_FOUND');
 // Rank all rows, including tombstones: deleting the last item from a page must
 // leave its cursor usable, and insertion before that anchor must not repeat it.
 const rows=db.prepare("WITH ordered AS (SELECT *,ROW_NUMBER() OVER (ORDER BY json_extract(payload_json,'$.date') DESC,json_extract(payload_json,'$.createdAt') DESC,json_extract(payload_json,'$.sequence') DESC,id) AS page_position FROM small_notes WHERE (? IS NULL OR json_extract(payload_json,'$.date')=?)) SELECT * FROM ordered WHERE deleted_at IS NULL AND page_position>COALESCE((SELECT page_position FROM ordered WHERE id=?),0) ORDER BY page_position LIMIT 21").all(date,date,anchor),page=rows.slice(0,20);
 return {today:businessDate(now),...(date===null?{}:{date}),notes:page.map(r=>listProjection(r,ctx,now)),nextCursor:rows.length>20?Buffer.from(page.at(-1).id,'utf8').toString('base64url'):null};
}
export function readNote(db,ctx,id,now=Date.now()){role(ctx);const r=db.prepare('SELECT * FROM small_notes WHERE id=?').get(id);if(!r)fail(404,'NOT_FOUND');return {...project(r,ctx,now),activityNotifications:activityNotifications(db,ctx,'small_note',id)}}
export function executeNoteCommand(db,ctx,input,method,id,now,abort=()=>false){return db.transaction(()=>{
 const e=parseNoteCommand(method,id,input);role(ctx);if(e.deviceId!==ctx.deviceId)fail(403,'DEVICE_MISMATCH');if(e.datasetEpoch!==ctx.datasetEpoch)fail(409,'DATASET_CHANGED');const key=[ctx.role,ctx.deviceId,ctx.datasetEpoch,e.operationId],digest=requestHash(method,'/api/v2/small-notes/'+encodeURIComponent(id),input),prior=db.prepare('SELECT * FROM operation_receipts WHERE role=? AND device_id=? AND dataset_epoch=? AND operation_id=?').get(...key);
 if(prior){if(prior.request_hash!==digest)fail(409,'IDEMPOTENCY_MISMATCH');return {status:prior.status_code,result:JSON.parse(prior.result_json),replayed:true}}
 const before=db.prepare('SELECT * FROM small_notes WHERE id=?').get(id),old=before?JSON.parse(before.payload_json):null,today=businessDate(now);if((before?.revision??null)!==e.expectedRevision)fail(409,'REVISION_CONFLICT');if(before&&before.deleted_at!==null)fail(409,'NOTE_DELETED');
 if(method==='DELETE'){if(ctx.role!=='admin')fail(403,'FORBIDDEN');if(!before)fail(404,'NOT_FOUND')}
 else if(!before){if(ctx.role==='admin')fail(403,'FORBIDDEN');if(!new RegExp('^note:'+ctx.role+':[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$','i').test(id))fail(400,'INVALID_NOTE_ID');if(e.payload.businessDate!==today)fail(409,'DAY_CHANGED')}
 else{if(!editable(old,ctx,today))fail(403,'FORBIDDEN');if(e.payload.businessDate!==old.date)fail(409,'DAY_CHANGED')}
 const revision=(before?.revision??0)+1;if(method==='DELETE')db.prepare('UPDATE small_notes SET revision=?,deleted_at=?,updated_at=? WHERE id=?').run(revision,now,now,id);else{const sticker=e.payload.stickerId;if(sticker!==null){const s=db.prepare('SELECT * FROM stickers WHERE id=?').get(sticker);if(!s||s.state!=='ready'||s.enabled!==1&&sticker!==old?.stickerId)fail(409,'STICKER_UNAVAILABLE')}const sequence=db.prepare("SELECT COALESCE(MAX(json_extract(payload_json,'$.sequence')),0)+1 n FROM small_notes").get().n,value=mergeNote(old,e.payload,ctx,now,sequence);db.prepare('INSERT INTO small_notes VALUES (?,?,?,NULL,?) ON CONFLICT(id) DO UPDATE SET payload_json=excluded.payload_json,revision=excluded.revision,updated_at=excluded.updated_at').run(id,JSON.stringify(value),revision,now)}
 if(!before)createActivity(db,ctx.role,'small_note_created','small_note',id,now,{metadata:JSON.stringify({date:e.payload.businessDate})});
 if(method==='DELETE'){
  invalidateReceipt(db,'small_note',id);
  recordBusinessEvent(db,ctx,{eventType:'small_note_deleted',targetType:'small_note',targetId:id,owner:old.role??null,
   operationId:e.operationId,before:{revision:before.revision},after:{revision,state:'deleted'}},now);
 }
 if(abort())fail(503,'TRANSACTION_ABORTED');const result={kind:'small_note',id,revision};db.prepare('INSERT INTO change_log(entity_type,entity_id,revision,operation_id,event_type,at) VALUES (?,?,?,?,?,?)').run('small_note',id,revision,e.operationId,method,now);db.prepare('INSERT INTO operation_receipts VALUES (?,?,?,?,?,?,?,?,?,?,?)').run(...key,digest,200,JSON.stringify(result),'small_note',id,revision,now);return {status:200,result,replayed:false};
 }).immediate()}
