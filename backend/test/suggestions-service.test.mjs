import test from 'node:test';import assert from 'node:assert/strict';import fs from 'node:fs';import {DatabaseSync} from 'node:sqlite';
import {executeSuggestionCommand,readSuggestion,readSuggestions} from '../src/features/suggestions.mjs';import {readNotifications,notificationTarget,readReceipts} from '../src/features/notifications.mjs';import {createActivity} from '../src/features/notifications-events.mjs';
function db(){const n=new DatabaseSync(':memory:'),d={prepare:s=>n.prepare(s),exec:s=>n.exec(s),transaction:f=>{const run=()=>{n.exec('BEGIN');try{const r=f();n.exec('COMMIT');return r}catch(e){n.exec('ROLLBACK');throw e}};run.immediate=run;return run}};d.exec(fs.readFileSync(new URL('../src/db/schema.sql',import.meta.url),'utf8'));return d}
const p={role:'peng',deviceId:'d',datasetEpoch:'epoch'},q={...p,role:'ping'},a={...p,role:'admin'},id='suggestion:peng:12345678-1234-4234-8234-123456789012';let seq=0;const e=(payload,expectedRevision=null)=>({operationId:'op'+ ++seq,deviceId:'d',datasetEpoch:'epoch',expectedRevision,payload:{suggestionId:id,...payload}}),create=()=>e({title:' title ',description:''});

test('processing permission applies before looking up a suggestion; Peng can set every supported state',()=>{
 const d=db();
 for(const fields of [{status:'doing'},{processingNote:'review'}]){
  assert.throws(()=>executeSuggestionCommand(d,q,e(fields,1),'PATCH',id,100),{status:403,code:'FORBIDDEN'});
 }
 executeSuggestionCommand(d,p,create(),'PUT',id,100);
 for(const [index,status] of ['backlog','doing','done','wont_do','idea'].entries()){
  executeSuggestionCommand(d,p,e({status,processingNote:status},index+1),'PATCH',id,200+index);
  const visible=readSuggestion(d,q,id);
  assert.equal(visible.status,status);
  assert.equal(visible.processingNote,status);
  assert.equal(visible.canChangeStatus,false);
 }
 assert.equal(readSuggestion(d,a,id).canChangeStatus,true);
});
test('shared reads, couple create partner event, existing author and admin powers; atomic notification no read receipts',()=>{const d=db(),c=create(),run=(ctx,x,m='PATCH',now=100,abort)=>executeSuggestionCommand(d,ctx,x,m,id,now,abort);assert.throws(()=>run(a,c,'PUT'),{code:'FORBIDDEN'});assert.throws(()=>run(q,c,'PUT'),{code:'FORBIDDEN'});run(p,c,'PUT');for(const ctx of [p,q,a])assert.equal(readSuggestions(d,ctx).suggestions[0].title,'title');assert.equal(readSuggestion(d,q,id).canEditDescription,false);const n=readNotifications(d,q).notifications[0];assert.equal(n.type,'suggestion_created');assert.equal(n.preview,'title');assert.deepEqual(notificationTarget(d,q,n.id),{kind:'suggestion',suggestionId:id});assert.deepEqual(readSuggestion(d,q,id).activityNotifications,[{id:n.id,revision:1}]);assert.throws(()=>run(q,e({description:'bad'},1)),{code:'FORBIDDEN'});assert.throws(()=>run(q,e({status:'done'},1)),{code:'FORBIDDEN'});run(p,e({description:'  \n'},1));assert.equal(readSuggestion(d,a,id).description,'  \n');assert.throws(()=>run(a,e({status:'done'},2),'PATCH',200,()=>true),{code:'TRANSACTION_ABORTED'});assert.equal(readSuggestion(d,a,id).status,'idea');assert.equal(readNotifications(d,p).unreadCount,0);run(a,e({status:'done'},2),'PATCH',300);assert.equal(readNotifications(d,p).notifications[0].actorRole,'admin');assert.equal(readReceipts(d,a).readReceipts.length,0);createActivity(d,'admin','suggestion_created','suggestion',id,500);assert.equal(d.prepare('SELECT count(*) n FROM notifications').get().n,2);});

test('Ping proposes; only Peng or admin can process; legacy PATCH and frozen receipts keep processing note',()=>{
 const d=db(),pingId='suggestion:ping:12345678-1234-4234-8234-123456789012';
 const cmd=(payload,revision)=>e({...payload,suggestionId:pingId},revision);
 const run=(ctx,x,method='PATCH',now=100,abort)=>executeSuggestionCommand(d,ctx,x,method,pingId,now,abort);
 const created=cmd({title:'一起试试',description:'原想法'},null);
 assert.throws(()=>run(p,created,'PUT'),{code:'FORBIDDEN'});
 run(q,created,'PUT');
 const get=ctx=>readSuggestion(d,ctx,pingId);
 assert.deepEqual([get(q).canEditDescription,get(q).canChangeStatus,get(p).canEditDescription,get(p).canChangeStatus],[true,false,false,true]);
 assert.equal(get(q).processingNote,'');
 assert.throws(()=>run(q,cmd({description:'也不应被部分保存',status:'doing'},1)),{code:'FORBIDDEN'});
 assert.throws(()=>run(q,cmd({processingNote:'自己处理'},1)),{code:'FORBIDDEN'});
 assert.throws(()=>run(p,cmd({description:'越权修改',status:'doing'},1)),{code:'FORBIDDEN'});
 assert.equal(get(q).revision,1);
 const process=cmd({status:'doing',processingNote:'  先试一天\n'},1);
 assert.throws(()=>run(p,process,'PATCH',200,()=>true),{code:'TRANSACTION_ABORTED'});
 assert.equal(get(q).status,'idea');
 assert.equal(get(q).processingNote,'');
 assert.equal(get(q).activityNotifications.length,0);
 const first=run(p,process,'PATCH',300);
 for(const ctx of [p,q,a]){
  assert.equal(get(ctx).status,'doing');
  assert.equal(get(ctx).processingNote,'  先试一天\n');
 }
 const notification=readNotifications(d,q).notifications[0];
 assert.equal(notification.actorRole,'peng');
 assert.equal(notification.metadata.status,'doing');
 run(q,cmd({description:'仍能编辑自己的想法'},2));
 run(a,cmd({status:'done'},3));
 assert.equal(get(q).processingNote,'  先试一天\n');
 assert.deepEqual(run(p,process),{...first,replayed:true});
 assert.throws(()=>run(p,{...process,payload:{...process.payload,processingNote:'不同正文'}}),{code:'IDEMPOTENCY_MISMATCH'});
 run(p,cmd({processingNote:''},4));
 assert.equal(get(q).status,'done');
 assert.equal(get(q).processingNote,'');
});
test('done clock semantics any transitions, same-state no event, frozen receipt before current CAS/permissions and identity fences',()=>{const d=db(),c=create(),run=(x,ctx=a,m='PATCH',now=100)=>executeSuggestionCommand(d,ctx,x,m,id,now);const first=run(c,p,'PUT');run(e({status:'done'},1),a,'PATCH',200);const done=readSuggestion(d,p,id).completedAt;run(e({status:'done'},2),a,'PATCH',300);assert.equal(readSuggestion(d,p,id).completedAt,done);assert.equal(d.prepare('SELECT count(*) n FROM notifications').get().n,2);run(e({description:''},3));assert.equal(readSuggestion(d,p,id).completedAt,done);run(e({status:'doing'},4));assert.equal(readSuggestion(d,p,id).completedAt,null);run(e({status:'done'},5),a,'PATCH',600);assert.equal(readSuggestion(d,p,id).completedAt,new Date(600).toISOString());assert.deepEqual(run(c,p,'PUT').result,first.result);d.prepare("UPDATE suggestions SET payload_json=json_set(payload_json,'$.authorRole','ping')").run();assert.deepEqual(run(c,p,'PUT').result,first.result);assert.throws(()=>run({...c,datasetEpoch:'changed'},p,'PUT'),{code:'DATASET_CHANGED'});assert.throws(()=>run({...c,deviceId:'changed'},p,'PUT'),{code:'DEVICE_MISMATCH'});assert.throws(()=>run({...c,payload:{...c.payload,title:'changed'}},p,'PUT'),{code:'IDEMPOTENCY_MISMATCH'});assert.throws(()=>readSuggestion(d,q,'absent'),{code:'NOT_FOUND'});d.prepare('DELETE FROM suggestions WHERE id=?').run(id);const n=readNotifications(d,q).notifications[0];assert.equal(n.preview,'');assert.deepEqual(notificationTarget(d,q,n.id),{kind:'missing'});});

test('same-createdAt new operations list latest insertion first using descending explicit order',()=>{const d=db(),second='suggestion:peng:22345678-1234-4234-8234-123456789012';executeSuggestionCommand(d,p,create(),'PUT',id,100);executeSuggestionCommand(d,p,{...create(),payload:{suggestionId:second,title:'second',description:''}},'PUT',second,100);assert.deepEqual(readSuggestions(d,q).suggestions.map(s=>s.id),[second,id]);});
