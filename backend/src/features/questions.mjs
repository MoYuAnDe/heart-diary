import {questionActivity,activityNotifications} from './notifications-events.mjs';
import {recordBusinessEvent} from '../admin/audit.mjs';
import {analyzeQuestionImport} from './question-import.mjs';
import crypto from 'node:crypto';import {fail} from '../auth/authorize.mjs';import {requestHash} from '../commands/canonical.mjs';import {businessDate,realDate} from './couple-contract.mjs';import {parseQuestionCommand,answerIndex,projectDay,historyPage,questionAppearances,selectQuestion,editCatalog,editCatalogById,webQuestionCatalogPath} from './questions-contract.mjs';
const admin=ctx=>{if(ctx.role!=='admin')fail(403,'FORBIDDEN')};
const catalogRows = db => db.prepare('SELECT * FROM couple_questions ORDER BY sort_order,id').all();
const allocationHistory = db => db.prepare('SELECT question_id, date, question_snapshot, source FROM daily_question_assignments').all();
const currentCycle = db => db.prepare('SELECT MAX(id) id FROM question_cycles').get().id;

export function readQuestionCatalog(db,ctx) {
 admin(ctx);
 const rows = catalogRows(db), appearances = questionAppearances(rows, allocationHistory(db));
 return {
  revision: db.prepare('SELECT revision FROM question_catalog_meta').get().revision,
  questions: rows.map(q => ({id:q.id,text:q.text,enabled:!!q.enabled,sortOrder:q.sort_order,
   createdAt:q.created_at,updatedAt:q.updated_at,appearance:appearances.get(q.id)})),
  enabledTexts: rows.filter(q => q.enabled).map(q => q.text),
  cycleId: currentCycle(db),
  availableNewCount: new Set(rows.filter(q => q.enabled && appearances.get(q.id).status === 'unseen')
   .map(q => q.text.trim())).size,
 };
}

export function previewQuestionImport(db,ctx,rows,threshold) {
 admin(ctx);
 const revision=db.prepare('SELECT revision FROM question_catalog_meta').get().revision;
 return {revision,raw:rows,...analyzeQuestionImport(rows,catalogRows(db),allocationHistory(db),threshold)};
}
const assignmentOn=(db,date)=>db.prepare('SELECT * FROM daily_question_assignments WHERE date=?').get(date);
// Call only inside an immediate transaction. Recheck under the write lock before selecting.
function ensureAssignment(db,date,stamp){
 const existing=assignmentOn(db,date);if(existing)return existing;
 const question=selectQuestion(catalogRows(db),allocationHistory(db));
 if(!question)return null;
 return db.prepare('INSERT INTO daily_question_assignments VALUES (?,?,?,?,?,?,?,?,?) RETURNING *').get('day:'+date,date,question.id,currentCycle(db),question.text,'daily',stamp,'{}',1);
}
function readQuestionsBase(db,ctx,now,params=new URLSearchParams(),surface='day'){
 const today=businessDate(now);if(surface==='catalog'){if([...params].length)fail(400,'INVALID_QUERY');return readQuestionCatalog(db,ctx)}
 const allowed=surface==='today'?[]:surface==='admin'?['date']:['date','view','cursor'];if([...params.keys()].some(k=>!allowed.includes(k)||params.getAll(k).length!==1)||params.has('date')&&(params.has('view')||params.has('cursor'))||params.has('cursor')&&!params.has('view'))fail(400,'INVALID_QUERY');
 if(surface==='admin')admin(ctx);else answerIndex({},ctx);const date=params.get('date')??today;if(!realDate(date))fail(400,'INVALID_DATE');if(date>today)fail(400,'FUTURE_DATE');
 if(params.has('view')){const view=params.get('view'),cursor=params.get('cursor');if(!['all','incomplete'].includes(view)||cursor!==null&&(!realDate(cursor)||cursor>today))fail(400,'INVALID_QUERY');return historyPage(db.prepare('SELECT * FROM daily_question_assignments').all(),db.prepare('SELECT * FROM question_answers').all(),ctx,today,view,cursor)}
 let row=assignmentOn(db,date);
 // Allocate on the first member visit for today only; history and admin inspection never create rows.
 if(!row&&date===today&&surface!=='admin')row=db.transaction(()=>ensureAssignment(db,date,new Date(now).toISOString())).immediate();
 if(!row)return date===today&&surface!=='admin'?{today,day:null,availability:'exhausted'}:{today,day:null};
 const answers=db.prepare('SELECT * FROM question_answers WHERE assignment_id=?').all(row.id);
 if(surface==='today')return {today,day:{id:row.id,date:row.date,question:row.question_snapshot,answered:[0,1].map(i=>answers.some(a=>a.answer_index===i&&!!a.text?.trim()))}};
 return {today,day:projectDay(row,answers,ctx,surface==='admin')};
}
export function executeQuestionCommand(db,ctx,input,method,path,now,abort=()=>false){return db.transaction(()=>{
 const e=parseQuestionCommand(method,path,input);if(!['peng','ping','admin'].includes(ctx.role))fail(403,'FORBIDDEN');if(e.deviceId!==ctx.deviceId)fail(403,'DEVICE_MISMATCH');if(e.datasetEpoch!==ctx.datasetEpoch)fail(409,'DATASET_CHANGED');const key=[ctx.role,ctx.deviceId,ctx.datasetEpoch,e.operationId],digest=requestHash(method,path,input),prior=db.prepare('SELECT * FROM operation_receipts WHERE role=? AND device_id=? AND dataset_epoch=? AND operation_id=?').get(...key);if(prior){if(prior.request_hash!==digest)fail(409,'IDEMPOTENCY_MISMATCH');return {status:prior.status_code,result:JSON.parse(prior.result_json),replayed:true}}
 const p=e.payload,today=businessDate(now),stamp=new Date(now).toISOString();let result;
 if(path==='/api/v2/questions/assignments'){
 answerIndex({},ctx);if(p.date!==today)fail(400,p.date>today?'FUTURE_DATE':'DAY_CHANGED');const day=ensureAssignment(db,p.date,stamp);
 if(!day)fail(409,'QUESTION_POOL_EXHAUSTED');
 result={kind:'question_assignment',id:day.id,revision:1};
 }else if(path==='/api/v2/question-catalog'||path===webQuestionCatalogPath){
  admin(ctx);
  const before = db.prepare('SELECT revision FROM question_catalog_meta').get().revision;
  if (e.expectedRevision !== before) fail(409, 'REVISION_CONFLICT');
  const previous = catalogRows(db);
  const history = allocationHistory(db);
  let rows, summary={};
  if(p.action==='import'&&path===webQuestionCatalogPath){
   const {items}=analyzeQuestionImport(p.rows,previous,history,p.threshold);
   const confirmed=new Set(p.confirmedRows);
   if(items.some(item=>confirmed.has(item.row)&&item.status!=='similar'))fail(409,'QUESTION_IMPORT_CHANGED');
   const selected=items.filter(item=>item.status==='ready'||item.status==='similar'&&confirmed.has(item.row));
   if(!selected.length)fail(400,'QUESTION_IMPORT_EMPTY');
   const last=previous.reduce((max,item)=>Math.max(max,item.sort_order),-1);
   rows=selected.map((item,index)=>({id:crypto.randomUUID(),text:item.text,enabled:Number(item.enabled),
    sort_order:last+index+1,created_at:stamp,updated_at:stamp,metadata_json:'{}'}));
   summary={imported:rows.length,skipped:items.length-rows.length};
  }else rows=path===webQuestionCatalogPath?editCatalogById(previous,p,now,history):editCatalog(previous,p,now,history);
  const save = db.prepare(`INSERT INTO couple_questions VALUES (?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE
    SET text=excluded.text,enabled=excluded.enabled,sort_order=excluded.sort_order,updated_at=excluded.updated_at`);
  for (const q of rows) save.run(q.id, q.text, q.enabled, q.sort_order, q.created_at, q.updated_at, q.metadata_json);
  db.prepare('UPDATE question_catalog_meta SET revision=revision+1').run();
  result = {kind:'question_catalog',id:'catalog',revision:before+1,...summary};
 }else{
 const isAdmin=path==='/api/v2/admin/question-answers';if(isAdmin)admin(ctx);else if(method==='DELETE')fail(403,'FORBIDDEN');if(p.date>today)fail(400,'FUTURE_DATE');const day=db.prepare('SELECT * FROM daily_question_assignments WHERE id=? AND date=?').get(p.assignmentId,p.date);if(!day)fail(404,'ASSIGNMENT_NOT_FOUND');
 if(method==='DELETE'){
  if(e.expectedRevision!==day.answers_revision)fail(409,'REVISION_CONFLICT');
  db.prepare("UPDATE question_answers SET text='',revision=revision+1,updated_at=? WHERE assignment_id=?").run(stamp,day.id);
  db.prepare('UPDATE daily_question_assignments SET answers_revision=answers_revision+1 WHERE id=?').run(day.id);
  result={kind:'question_answers',id:day.id,revision:day.answers_revision+1};
  recordBusinessEvent(db,ctx,{eventType:'question_answers_deleted',targetType:'question',targetId:day.id,owner:null,
   operationId:e.operationId,before:{revision:day.answers_revision},after:{revision:result.revision,state:'deleted'}},now);
 }
 else{const index=answerIndex(p,ctx,isAdmin),before=db.prepare('SELECT * FROM question_answers WHERE assignment_id=? AND answer_index=?').get(day.id,index);if((before?.revision??null)!==e.expectedRevision)fail(409,'REVISION_CONFLICT');const id=before?.id??crypto.randomUUID(),revision=(before?.revision??0)+1;db.prepare('INSERT INTO question_answers VALUES (?,?,?,?,?,?,?,?) ON CONFLICT(assignment_id,answer_index) DO UPDATE SET text=excluded.text,revision=excluded.revision,updated_at=excluded.updated_at').run(id,day.id,index,p.text,revision,before?.created_at??stamp,stamp,before?.metadata_json??'{}');db.prepare('UPDATE daily_question_assignments SET answers_revision=answers_revision+1 WHERE id=?').run(day.id);if(!isAdmin&&p.text&&!before?.text){const partner=db.prepare('SELECT text FROM question_answers WHERE assignment_id=? AND answer_index=?').get(day.id,1-index);questionActivity(db,ctx.role,p.date,!!partner?.text,now)}result={kind:'question_answer',id,revision}}
 }
 if(abort())fail(503,'TRANSACTION_ABORTED');db.prepare('INSERT INTO change_log(entity_type,entity_id,revision,operation_id,event_type,at) VALUES (?,?,?,?,?,?)').run(result.kind,result.id,result.revision,e.operationId,method,now);db.prepare('INSERT INTO operation_receipts VALUES (?,?,?,?,?,?,?,?,?,?,?)').run(...key,digest,200,JSON.stringify(result),result.kind,result.id,result.revision,now);return {status:200,result,replayed:false};
 }).immediate()}

export function readQuestions(db,ctx,now,params=new URLSearchParams(),surface='day'){const result=readQuestionsBase(db,ctx,now,params,surface);const add=d=>({...d,activityNotifications:activityNotifications(db,ctx,'question',d.date)});if(result.day)result.day=add(result.day);if(result.items)result.items=result.items.map(add);return result}
