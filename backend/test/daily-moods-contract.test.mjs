import test from 'node:test';import assert from 'node:assert/strict';
import {dailyMoodOptions,parseDailyMoodCommand,dailyMoodTarget,mergeDailyMood,validDailyMoodRow} from '../src/features/daily-moods-contract.mjs';
import {convertDailyMoods} from '../src/db/migrations/007-daily-moods.mjs';
import {executeDailyMoodCommand} from '../src/features/daily-moods.mjs';
import {requestHash} from '../src/commands/canonical.mjs';
import {backupModule,moduleDeclaration,verifyModuleBundle} from '../src/backup/modules.mjs';
const now=Date.parse('2026-10-27T16:30:00Z'),payload={date:'2026-10-28',moodKey:'sweet'},env=p=>({operationId:'op',deviceId:'dev',datasetEpoch:'epoch',expectedRevision:null,payload:p});
const rejects=(fn,code)=>assert.throws(fn,e=>e.code===code);
test('exact V57 fifteen keys emoji and labels, independent of diary mood catalog',()=>{
 assert.deepEqual(dailyMoodOptions.map(o=>[o.moodKey,o.emoji,o.label]),[['sweet','🥰','甜甜的'],['happy','😊','开心'],['calm','😌','安心'],['okay','🙂','还不错'],['ordinary','😐','平平淡淡'],['tired','🥱','有点累'],['low','😔','低落'],['hurt','🥺','委屈'],['restless','😤','烦躁'],['angry','😡','生气'],['unwell','🤒','不舒服'],['missing','🥹','想你'],['nervous','😰','紧张'],['scared','😨','害怕'],['sleepy','😴','困']]);
});
test('strict five-field command envelope and valid real dates and choice',()=>{
 assert.deepEqual(parseDailyMoodCommand('PUT',env(payload)),env(payload));
 for(const body of [{...env(payload),actor:'admin'},{...env(payload),expectedRevision:0},{...env(payload),expectedRevision:1.2},{...env(payload),deviceId:''}])rejects(()=>parseDailyMoodCommand('PUT',body),'INVALID_COMMAND');
 for(const p of [{...payload,date:'2026-02-29'},{...payload,date:''},{...payload,moodKey:'unknown'},{...payload,id:'client'},{...payload,emoji:'x'},{...payload,createdAt:'x'},{...payload,role:'admin'}])rejects(()=>parseDailyMoodCommand('PUT',env(p)),'INVALID_DAILY_MOOD');
 rejects(()=>parseDailyMoodCommand('DELETE',env({date:payload.date,role:'peng',confirm:'yes'})),'INVALID_DAILY_MOOD');
});
test('target uses actor, rejects any member role, admin requires role and allows past, future denied',()=>{
 for(const role of ['peng','ping']){assert.equal(dailyMoodTarget('PUT',payload,{role},now),role);for(const target of ['peng','ping'])rejects(()=>dailyMoodTarget('PUT',{...payload,role:target},{role},now),'FORBIDDEN');rejects(()=>dailyMoodTarget('PUT',{...payload,date:'2026-10-27'},{role},now),'DAY_CHANGED');rejects(()=>dailyMoodTarget('DELETE',{date:payload.date,role,confirm:'这个操作无法撤销。'},{role},now),'FORBIDDEN')}
 rejects(()=>dailyMoodTarget('PUT',payload,{role:'admin'},now),'INVALID_DAILY_MOOD');assert.equal(dailyMoodTarget('PUT',{...payload,date:'2020-01-01',role:'ping'},{role:'admin'},now),'ping');for(const role of ['peng','ping','admin'])rejects(()=>dailyMoodTarget('PUT',{...payload,date:'2026-10-29',...(role==='admin'?{role:'peng'}:{})},{role},now),'FUTURE_DATE');
});
test('original V57 admin deletion permits an existing future legacy date while future PUT stays denied',()=>{
 const p={date:'2099-01-01',role:'peng',confirm:'这个操作无法撤销。'};assert.equal(dailyMoodTarget('DELETE',p,{role:'admin'},now),'peng');rejects(()=>dailyMoodTarget('PUT',{date:p.date,role:p.role,moodKey:'happy'},{role:'admin'},now),'FUTURE_DATE');
});
test('server identity timestamps emoji and immutable metadata survive update',()=>{
 const n=mergeDailyMood(null,payload,'peng',now);assert.ok(n.id);assert.equal(n.date,payload.date);assert.equal(n.emoji,'🥰');assert.equal(n.createdAt,new Date(now).toISOString());
 const old={...n,future:{raw:[1]},legacyMetadata:{a:1},createdAt:'2000-01-01T00:00:00Z'},updated=mergeDailyMood(old,{...payload,moodKey:'calm'},'peng',now+10);for(const key of ['id','role','date','createdAt','future','legacyMetadata'])assert.deepEqual(updated[key],old[key]);assert.equal(updated.emoji,'😌');
});
test('explicit V57 conversion retains identity, exact timestamps and unknown fields, rejects duplicate role date or id atomically',()=>{
 const source={id:'v57-original',role:'ping',date:'2020-02-29',mood_key:'tired',emoji:'🥱',created_at:'2020-02-29T01:02:03+08:00',updated_at:'2020-03-01T02:00:00Z',future:{raw:1},legacyMetadata:{extra:'raw'},revision:3,deleted_at:123},rows=convertDailyMoods({originalV57:[source]});assert.equal(rows.length,1);assert.equal(rows[0].deleted_at,123);const n=JSON.parse(rows[0].payload_json);assert.equal(n.createdAt,source.created_at);assert.equal(n.updatedAt,source.updated_at);assert.deepEqual(n.future,source.future);assert.equal(n.legacyMetadata.extra,'raw');assert.equal(validDailyMoodRow(rows[0]),true);
 assert.deepEqual(convertDailyMoods({entries:[{mood:'happy'}],diary:{mood:'happy'}}),[]);
 for(const sources of [[source,source],[source,{...source,id:'other'}],[source,{...source,date:'2020-03-01'}],[{...source,mood_key:'bad'}],[{...source,date:'bad'}],[{...source,created_at:'bad'}]])assert.throws(()=>convertDailyMoods({originalV57:sources}));
 for(const row of [{...rows[0],role:'peng'},{...rows[0],date:'2020-02-30'},{...rows[0],payload_json:'{}'},{...rows[0],revision:0}])assert.equal(validDailyMoodRow(row),false);
});
test('committed receipt wins after midnight before target, CAS, tombstone or row lookup; changed request is rejected',()=>{
 const input=env(payload),result={kind:'daily_mood',id:'original',revision:1},prior={request_hash:requestHash('PUT','/api/v2/daily-moods',input),status_code:200,result_json:JSON.stringify(result)},db={transaction:fn=>({immediate:fn}),prepare:sql=>{assert.match(sql,/FROM operation_receipts/,'a replay must not inspect current business');return {get:()=>prior}}},ctx={role:'peng',deviceId:'dev',datasetEpoch:'epoch'};
 assert.deepEqual(executeDailyMoodCommand(db,ctx,input,'PUT',now+86400000),{status:200,result,replayed:true});rejects(()=>executeDailyMoodCommand(db,ctx,{...input,payload:{...payload,moodKey:'angry'}},'PUT',now+86400000),'IDEMPOTENCY_MISMATCH');
});
test('backup daily module closes over unique slots, rejects malformed rows and missing declarations, old schema7 declaration unchanged',()=>{
 const n=mergeDailyMood(null,payload,'peng',now),row={id:n.id,role:n.role,date:n.date,payload_json:JSON.stringify(n),revision:1,deleted_at:null,updated_at:now},module=backupModule('daily-moods',1);assert.equal(module.validate([row]),true);assert.equal(module.validate([row,{...row,id:'another'}]),false);assert.equal(module.validate([{...row,payload_json:'{}'}]),false);assert.equal(module.validate([{...row,revision:0}]),false);
 assert.equal(moduleDeclaration(7).includedModules.includes('daily-moods'),false);const manifest={...moduleDeclaration(8),source:{schemaVersion:8}};assert.equal(verifyModuleBundle(manifest),true);assert.throws(()=>verifyModuleBundle({...manifest,includedModules:manifest.includedModules.filter(n=>n!=='daily-moods')}));
});
