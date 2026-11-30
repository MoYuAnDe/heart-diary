import assert from 'node:assert/strict';
import test from 'node:test';
import {DatabaseSync} from 'node:sqlite';
import {profilesDDL} from '../src/db/migrations/003-couple-profiles.mjs';
import {eventsDDL} from '../src/db/migrations/004-events.mjs';
import {wishesDDL} from '../src/db/migrations/005-wishes.mjs';
import {notesDDL} from '../src/db/migrations/006-small-notes.mjs';
import {dailyMoodsDDL} from '../src/db/migrations/007-daily-moods.mjs';
import {questionsDDL} from '../src/db/migrations/008-questions.mjs';
import {notificationsDDL} from '../src/db/migrations/010-notifications.mjs';
import {suggestionsDDL} from '../src/db/migrations/011-suggestions.mjs';
import {albumDDL} from '../src/db/migrations/012-album.mjs';
import {sitesImportDDL} from '../src/db/migrations/024-sites-import.mjs';
const business=await import('../src/import/sites-business.mjs').catch(e=>{if(e.code==='ERR_MODULE_NOT_FOUND')return null;throw e});
const source='sites-heart-diary-legacy', timestamp='2025-04-09T10:00:00Z';
function database(t){const db=new DatabaseSync(':memory:');t.after(()=>db.close());db.exec(`CREATE TABLE media_assets(asset_id TEXT PRIMARY KEY,owner_role TEXT,state TEXT,source_verified INTEGER,source_sha256 TEXT,sha256 TEXT);CREATE TABLE media_links(link_id TEXT PRIMARY KEY,couple_id TEXT,owner_type TEXT,owner_id TEXT,asset_id TEXT,sort_order INTEGER,revision INTEGER,deleted_at INTEGER);CREATE TABLE notifications(id TEXT PRIMARY KEY,event_key TEXT UNIQUE,recipient_role TEXT,actor_role TEXT,type TEXT,entity_type TEXT,entity_id TEXT,parent_entity_id TEXT,preview TEXT,created_at INTEGER,read_at INTEGER,metadata TEXT,revision INTEGER,group_started_at INTEGER);CREATE TABLE protected_identity(id TEXT PRIMARY KEY,secret TEXT);INSERT INTO protected_identity VALUES ('fixture','keep');CREATE TABLE private_drafts(id TEXT PRIMARY KEY,payload TEXT);INSERT INTO private_drafts VALUES ('draft','keep');`);for(const sql of [profilesDDL,eventsDDL,wishesDDL,notesDDL,dailyMoodsDDL,questionsDDL,notificationsDDL,suggestionsDDL,albumDDL,sitesImportDDL])db.exec(sql);return db;}
function plan(db,data,extra={}){assert.ok(business,'Sites business importer must be implemented');return business.planSitesBusiness(db,{source,data,files:[],entryTargets:new Map(),commentTargets:new Map(),addMedia:(key,thumb,role)=>'asset-'+role,resolveMaterial:(kind,id)=>id?kind+'-'+id:null,...extra})}
function commit(db,p){db.exec('BEGIN');try{const result=business.commitSitesBusiness(db,p,{source,jobId:'job',at:100});db.exec('COMMIT');return result}catch(e){db.exec('ROLLBACK');throw e}}
const note=(content='source')=>({id:'n1',sequence:1,role:'peng',content,date:'2025-04-09',createdAt:null,updatedAt:null,legacy:true,stickerId:null});
test('imports actual profile avatar objects and preserves private identity and drafts',t=>{const db=database(t);for(const role of ['peng','ping'])db.prepare('INSERT INTO media_assets VALUES (?,?,?,1,?,?)').run('asset-'+role,role,'verified','a','a');const p=plan(db,{diary:{payload:{profiles:[{name:'P',avatar:{fileKey:'avatar-p',backupPath:'files/avatar-p'}},{name:'Q',avatar:null}],start:'2025-04-01'}}});assert.equal(p.counts.add,3);assert.deepEqual(p.assetIds,['asset-peng']);const result=commit(db,p);assert.equal(db.prepare("SELECT avatar_asset_id FROM profiles WHERE role='peng'").get().avatar_asset_id,'asset-peng');assert.equal(db.prepare("SELECT owner_id FROM media_links WHERE owner_type='profile'").get().owner_id,'profile:peng');assert.equal(result.changes.length,3);assert.equal(result.changes[0].source.avatar.backupPath,'files/avatar-p');assert.equal(db.prepare('SELECT secret FROM protected_identity').get().secret,'keep');assert.equal(db.prepare('SELECT payload FROM private_drafts').get().payload,'keep');assert.equal(plan(db,{diary:{payload:{profiles:[{name:'P',avatar:{fileKey:'avatar-p',backupPath:'files/avatar-p'}},{name:'Q',avatar:null}],start:'2025-04-01'}}}).counts.skip,3)});
test('mapped conflicts are previewed and backup preference increases revision without duplicating rows',t=>{const db=database(t), data={diary:{payload:{}},smallNotes:[note()]};commit(db,plan(db,data));const row=db.prepare('SELECT * FROM small_notes').get();db.prepare('UPDATE small_notes SET payload_json=?,revision=7').run(JSON.stringify({...JSON.parse(row.payload_json),content:'device'}));const changed={diary:{payload:{}},smallNotes:[note('latest')]};assert.equal(plan(db,changed).counts.conflict,1);const p=plan(db,changed,{conflictPolicy:'prefer-backup'});assert.equal(p.counts.replace,1);commit(db,p);assert.equal(db.prepare('SELECT revision FROM small_notes').get().revision,8);assert.equal(JSON.parse(db.prepare('SELECT payload_json FROM small_notes').get().payload_json).content,'latest');assert.equal(plan(db,changed).counts.skip,1);assert.equal(db.prepare('SELECT count(*) n FROM small_notes').get().n,1)});
test('unproven source-id collisions stay conflicts even when backup wins',t=>{const db=database(t);db.prepare('INSERT INTO small_notes VALUES (?,?,1,NULL,0)').run('n1',JSON.stringify(note('device')));const p=plan(db,{diary:{payload:{}},smallNotes:[note()]},{conflictPolicy:'prefer-backup'});assert.equal(p.counts.conflict,1);assert.equal(p.operations.length,0)});
test('question snapshots and both answers survive remapping; batch leases are historical only',t=>{const db=database(t), data={diary:{payload:{answers:{'2025-04-09':{0:'A',1:'B',question:'Historical?'}}}},coupleQuestions:[{id:'q1',text:'Current?',enabled:true,sortOrder:0}],questionCycles:[{id:1,startedAt:null}],dailyQuestionAssignments:[{id:'d1',date:'2025-04-09',questionId:'q1',cycleId:1,questionSnapshot:'Historical?',source:'scheduled'}],questionBatches:[{id:'b1',executionId:'lease',leaseUntil:123,resultJson:'{}'}]};const p=plan(db,data);assert.equal(p.counts.unsupported,0);commit(db,p);assert.equal(db.prepare('SELECT question_snapshot FROM daily_question_assignments').get().question_snapshot,'Historical?');assert.deepEqual(db.prepare('SELECT text FROM question_answers ORDER BY answer_index').all().map(r=>r.text),['A','B']);const batch=JSON.parse(db.prepare('SELECT payload_json FROM question_batches').get().payload_json);assert.equal(batch.historyOnly,true);assert.equal(batch.executionId,undefined);assert.equal(batch.legacyMetadata.executionId,'lease');assert.equal(plan(db,data).counts.add,0)});
test('notification and receipt references are remapped without issuing new events or changing read state',t=>{const db=database(t),data={diary:{payload:{notifications:[{id:'old-mirror'}],seen:{}}},smallNotes:[note()],readReceipts:[{id:'r1',contentType:'small_note',contentId:'n1',readerRole:'ping',readAt:timestamp}],notifications:[{id:'notify1',eventKey:'source-key',recipientRole:'ping',actorRole:'peng',type:'small_note_created',entityType:'small_note',entityId:'n1',preview:'test',createdAt:timestamp,readAt:timestamp,metadata:{}}]};const p=plan(db,data);assert.equal(p.counts.unsupported,0);commit(db,p);const target=db.prepare('SELECT id FROM small_notes').get().id;assert.equal(db.prepare('SELECT entity_id FROM notifications').get().entity_id,target);assert.equal(db.prepare('SELECT content_id FROM read_receipts').get().content_id,target);assert.equal(db.prepare('SELECT read_at FROM notifications').get().read_at,Date.parse(timestamp));assert.equal(db.prepare('SELECT count(*) n FROM notifications').get().n,1);assert.equal(plan(db,data).counts.add,0)});
test('business state includes payload mutations and monthly sources are archived explicitly',t=>{const db=database(t),p=plan(db,{diary:{payload:{}},smallNotes:[note()],monthlyMemories:[{id:'m1'}]});assert.equal(p.archived.monthlyMemories,1);assert.ok(p.handledKeys.includes('monthlyMemories'));commit(db,p);const before=JSON.stringify(business.sitesBusinessState(db));db.prepare("UPDATE small_notes SET payload_json=json_set(payload_json,'$.content','changed')").run();assert.notEqual(JSON.stringify(business.sitesBusinessState(db)),before)});
const album=(caption='original')=>({id:'a1',uploaderRole:'peng',photoDate:'2025-04-09',fileKey:'photo-1',caption,sortOrder:0,createdAt:timestamp,updatedAt:timestamp,state:'ready'});
test('album backup updates append history and keep exactly one media link',t=>{const db=database(t);db.prepare('INSERT INTO media_assets VALUES (?,?,?,1,?,?)').run('asset-peng','peng','verified','a','a');const data={diary:{payload:{}},albumPhotos:[album()]};commit(db,plan(db,data));const changed={diary:{payload:{}},albumPhotos:[album('new caption')]};const p=plan(db,changed,{conflictPolicy:'prefer-backup'});assert.equal(p.counts.replace,1);commit(db,p);assert.equal(db.prepare('SELECT revision FROM album_photos').get().revision,2);assert.equal(db.prepare('SELECT count(*) n FROM album_photo_history').get().n,1);assert.equal(db.prepare('SELECT count(*) n FROM media_links').get().n,1);assert.equal(db.prepare('SELECT revision FROM media_links').get().revision,2);assert.equal(JSON.parse(db.prepare('SELECT snapshot_json FROM album_photo_history').get().snapshot_json).caption,'original');assert.equal(plan(db,changed).counts.skip,1)});
test('album immutable media, order and provenance changes remain explicit conflicts',t=>{const db=database(t);db.prepare('INSERT INTO media_assets VALUES (?,?,?,1,?,?)').run('asset-peng','peng','verified','a','a');commit(db,plan(db,{diary:{payload:{}},albumPhotos:[album()]}));for(const changed of [{sortOrder:2},{originalFilename:'new.jpg'},{createdAt:'2025-04-10T10:00:00Z'},{fileKey:'different-media'}]){const p=plan(db,{diary:{payload:{}},albumPhotos:[{...album(),...changed}]},{conflictPolicy:'prefer-backup'});assert.equal(p.counts.conflict,1);assert.equal(p.operations.length,0)}});
test('historical entry-created notifications retain missing targets with an explicit warning only when absent from source',t=>{const db=database(t),n={id:'orphan-notice',eventKey:'orphan-event',recipientRole:'ping',actorRole:'peng',type:'entry_created',entityType:'entry',entityId:'deleted-source-entry',createdAt:timestamp,metadata:{}};const data={diary:{payload:{entries:[]}},notifications:[n]},p=plan(db,data);assert.equal(p.counts.add,1);assert.equal(p.warnings.length,1);commit(db,p);assert.equal(JSON.parse(db.prepare('SELECT metadata FROM notifications').get().metadata).historicalMissingEntity,true);const blocked=plan(db,{...data,diary:{payload:{entries:[{id:'deleted-source-entry'}]}}});assert.equal(blocked.counts.unsupported,1)});
test('current schema database passes closure after album import and backup caption replacement',async t=>{const {default:fs}=await import('node:fs'),{tmpdir}=await import('node:os'),{join}=await import('node:path'),{openDatabase}=await import('../src/db/worker.mjs'),{closure}=await import('../src/backup/closure.mjs');const dir=fs.mkdtempSync(join(tmpdir(),'sites-business-closure-')),db=openDatabase({schemaVersion:24,dataRootId:'business-fixture',dbRelativePath:'db.sqlite'},dir);t.after(()=>{db.close();fs.rmSync(dir,{recursive:true,force:true})});db.prepare("INSERT INTO media_assets VALUES (?,?,?,?,?,?,?,?,?,?,1,'verified',0)").run('asset-peng','peng','originals/fixture',1,'a'.repeat(64),'image/jpeg',1,1,'legacy-sites','a'.repeat(64));commit(db,plan(db,{diary:{payload:{}},albumPhotos:[album()]}));assert.equal(closure(db).assets.length,1);commit(db,plan(db,{diary:{payload:{}},albumPhotos:[album('latest caption')]},{conflictPolicy:'prefer-backup'}));assert.equal(closure(db).assets.length,1);assert.equal(db.prepare('SELECT count(*) n FROM album_photo_history').get().n,1);const changed=plan(db,{diary:{payload:{}},albumPhotos:[{...album(),sortOrder:4}]},{conflictPolicy:'prefer-backup'});assert.equal(changed.counts.conflict,1);assert.equal(closure(db).assets.length,1)});
test('catalog source IDs can coexist with seeded targets through their source namespace',t=>{const db=database(t);db.prepare('INSERT INTO couple_questions VALUES (?,?,1,0,NULL,NULL,?)').run('q1','Existing?',JSON.stringify({text:'Existing?'}));const data={diary:{payload:{answers:{'2025-04-09':{0:'A',1:'B',question:'Imported?'}}}},coupleQuestions:[{id:'q1',text:'Imported?',enabled:true,sortOrder:0}],questionCycles:[{id:1}],dailyQuestionAssignments:[{id:'d1',date:'2025-04-09',questionId:'q1',cycleId:1,questionSnapshot:'Imported?',source:'scheduled'}]};const p=plan(db,data);assert.equal(p.counts.conflict,0);assert.equal(p.counts.unsupported,0);commit(db,p);assert.equal(db.prepare('SELECT text FROM couple_questions WHERE id=?').get('q1').text,'Existing?');assert.equal(db.prepare('SELECT count(*) n FROM couple_questions').get().n,2);assert.equal(db.prepare('SELECT count(*) n FROM question_answers').get().n,2)});
test('backup preference adopts a provably untouched built-in question seed without duplicate questions',async t=>{const {defaultQuestions}=await import('../src/features/questions-contract.mjs'),db=database(t),id='legacy-bank:0';db.prepare('INSERT INTO couple_questions VALUES (?,?,1,0,NULL,NULL,?)').run(id,defaultQuestions[0],JSON.stringify({text:defaultQuestions[0]}));const data={diary:{payload:{}},coupleQuestions:[{id,text:'Source updated question?',enabled:true,sortOrder:0}],questionCycles:[{id:1}],dailyQuestionAssignments:[]};const p=plan(db,data,{conflictPolicy:'prefer-backup'});assert.equal(p.items.find(i=>i.kind==='question-catalog').action,'replace');commit(db,p);assert.equal(db.prepare('SELECT count(*) n FROM couple_questions').get().n,1);assert.equal(db.prepare('SELECT text FROM couple_questions WHERE id=?').get(id).text,'Source updated question?');assert.equal(plan(db,data,{conflictPolicy:'prefer-backup'}).counts.replace,0)});
test('manually edited built-in questions are not adopted or overwritten',async t=>{const {defaultQuestions}=await import('../src/features/questions-contract.mjs'),db=database(t),id='legacy-bank:0';db.prepare('INSERT INTO couple_questions VALUES (?,?,1,0,NULL,NULL,?)').run(id,'Local edited question?',JSON.stringify({text:defaultQuestions[0]}));const data={diary:{payload:{}},coupleQuestions:[{id,text:defaultQuestions[0],enabled:true,sortOrder:0}],questionCycles:[{id:1}],dailyQuestionAssignments:[]};const p=plan(db,data,{conflictPolicy:'prefer-backup'});assert.equal(p.items.find(i=>i.kind==='question-catalog').action,'add');commit(db,p);assert.equal(db.prepare('SELECT count(*) n FROM couple_questions').get().n,2);assert.equal(db.prepare('SELECT text FROM couple_questions WHERE id=?').get(id).text,'Local edited question?')});
test('a namespaced catalog collision without default-seed proof is never overwritten',async t=>{const {provenanceHash}=await import('../src/import/provenance.mjs'),db=database(t),target='sites-'+provenanceHash([source,'question-catalog','q1']).slice(0,48);db.prepare('INSERT INTO couple_questions VALUES (?,?,1,0,NULL,NULL,?)').run(target,'Local?',JSON.stringify({text:'Local?'}));const p=plan(db,{diary:{payload:{}},coupleQuestions:[{id:'q1',text:'Source?',enabled:true,sortOrder:0}],questionCycles:[{id:1}],dailyQuestionAssignments:[]},{conflictPolicy:'prefer-backup'});assert.equal(p.items.find(i=>i.kind==='question-catalog').action,'conflict');assert.equal(db.prepare('SELECT text FROM couple_questions').get().text,'Local?')});

test('backup priority never reassigns an existing source note to the other author',t=>{
 const db=database(t),data={diary:{payload:{}},smallNotes:[note()]};commit(db,plan(db,data));
 const changed={...data,smallNotes:[{...note(),role:'ping'}]},p=plan(db,changed,{conflictPolicy:'prefer-backup'});
 assert.equal(p.counts.conflict,1);assert.equal(p.operations.length,0);
 assert.equal(p.items[0].reason,'SOURCE_IDENTITY_CHANGED');
 assert.equal(JSON.parse(db.prepare('SELECT payload_json FROM small_notes').get().payload_json).role,'peng');
});

test('backup priority restores a proven source soft deletion with a new revision',t=>{
 const db=database(t),data={diary:{payload:{}},smallNotes:[note()]};commit(db,plan(db,data));
 db.prepare('UPDATE small_notes SET deleted_at=99,revision=2').run();
 const p=plan(db,data,{conflictPolicy:'prefer-backup'});assert.equal(p.counts.replace,1);assert.equal(p.counts.tombstone,0);
 commit(db,p);const row=db.prepare('SELECT * FROM small_notes').get();assert.equal(row.deleted_at,null);assert.equal(row.revision,3);
 assert.equal(plan(db,data,{conflictPolicy:'prefer-backup'}).counts.skip,1);
});

test('duplicate source natural keys are rejected during preview before any SQL write',t=>{
 const db=database(t),mood={id:'m1',role:'peng',date:'2025-04-09',moodKey:'happy',emoji:'😊',createdAt:timestamp,updatedAt:timestamp};
 const p=plan(db,{diary:{payload:{}},dailyMoods:[mood,{...mood,id:'m2'}]},{conflictPolicy:'prefer-backup'});
 assert.equal(p.counts.unsupported,1);assert.ok(p.items.some(i=>i.reason==='SITES_DUPLICATE_NATURAL_KEY'));
 assert.equal(db.prepare('SELECT count(*) n FROM daily_moods').get().n,0);
});

test('an existing question assignment cannot silently attach old answers to a new question',t=>{
 const db=database(t),data={diary:{payload:{answers:{'2025-04-09':{0:'A',1:'B',question:'Original?'}}}},coupleQuestions:[{id:'q1',text:'Original?',enabled:true,sortOrder:0}],questionCycles:[{id:1}],dailyQuestionAssignments:[{id:'d1',date:'2025-04-09',questionId:'q1',cycleId:1,questionSnapshot:'Original?',source:'scheduled'}]};
 commit(db,plan(db,data));
 const changed={...data,diary:{payload:{answers:{'2025-04-09':{0:'C',question:'Different?'}}}},dailyQuestionAssignments:[{...data.dailyQuestionAssignments[0],questionSnapshot:'Different?'}]};
 const p=plan(db,changed,{conflictPolicy:'prefer-backup'});
 assert.equal(p.items.find(i=>i.kind==='question-assignment').action,'conflict');
 assert.equal(db.prepare('SELECT question_snapshot FROM daily_question_assignments').get().question_snapshot,'Original?');
});


test('an empty source assignment preserves an already-answered target question',t=>{
 const db=database(t),original={
  diary:{payload:{}},
  coupleQuestions:[{id:'q1',text:'Target question?',enabled:true,sortOrder:0}],
  questionCycles:[{id:1,startedAt:null}],
  dailyQuestionAssignments:[{id:'d1',date:'2025-04-09',questionId:'q1',cycleId:1,questionSnapshot:'Target question?',source:'daily'}],
  questionAnswers:[{id:'a1',assignmentId:'d1',index:0,text:'Existing answer'}]
 };
 commit(db,plan(db,original));
 const originalTarget=db.prepare('SELECT question_id,question_snapshot FROM daily_question_assignments WHERE date=?').get('2025-04-09');
 const changed={
  diary:{payload:{}},
  coupleQuestions:[
   {id:'q1',text:'Target question?',enabled:true,sortOrder:0},
   {id:'q2',text:'Backup question?',enabled:true,sortOrder:1}
  ],
  questionCycles:[{id:1,startedAt:null}],
  dailyQuestionAssignments:[{...original.dailyQuestionAssignments[0],questionId:'q2',questionSnapshot:'Backup question?'}],
  questionAnswers:[]
 };
 const p=plan(db,changed,{conflictPolicy:'prefer-backup'});
 const item=p.items.find(i=>i.kind==='question-assignment');
 assert.equal(item.action,'skip');
 assert.equal(item.reason,'TARGET_ANSWERED_ASSIGNMENT_PRESERVED');
 assert.equal(p.counts.conflict,0);
 assert.ok(p.warnings.some(w=>w.code==='SITES_QUESTION_ASSIGNMENT_TARGET_PRESERVED'));
 commit(db,p);
 const target=db.prepare('SELECT question_id,question_snapshot FROM daily_question_assignments WHERE date=?').get('2025-04-09');
 assert.equal(target.question_id,originalTarget.question_id);
 assert.equal(db.prepare('SELECT text FROM couple_questions WHERE id=?').get(target.question_id).text,'Target question?');
 assert.equal(target.question_snapshot,'Target question?');
 assert.deepEqual(db.prepare('SELECT text FROM question_answers ORDER BY answer_index').all().map(r=>r.text),['Existing answer']);
});

test('duplicate read receipts keep the later target timestamp and only advance for a newer source receipt',t=>{
 const db=database(t),base={
  diary:{payload:{}},
  smallNotes:[note()],
  readReceipts:[{id:'r1',contentType:'small_note',contentId:'n1',readerRole:'ping',readAt:Date.parse('2025-04-09T11:00:00Z')}]
 };
 commit(db,plan(db,base,{conflictPolicy:'prefer-backup'}));
 const targetId=db.prepare('SELECT id FROM read_receipts').get().id;
 const later=Date.parse('2025-04-09T12:00:00Z');
 db.prepare('UPDATE read_receipts SET read_at=? WHERE id=?').run(later,targetId);

 const older={...base,readReceipts:[{...base.readReceipts[0],id:'r2',readAt:Date.parse('2025-04-09T10:00:00Z')}]};
 const p=plan(db,older,{conflictPolicy:'prefer-backup'});
 const olderItem=p.items.find(i=>i.kind==='read-receipt');
 assert.equal(olderItem.action,'skip');
 assert.equal(olderItem.reason,'TARGET_READ_RECEIPT_AT_LEAST_AS_NEW');
 assert.equal(p.counts.conflict,0);
 commit(db,p);
 assert.equal(db.prepare('SELECT read_at FROM read_receipts').get().read_at,later);
 assert.equal(db.prepare('SELECT count(*) n FROM read_receipts').get().n,1);

 const newer={...base,readReceipts:[{...base.readReceipts[0],id:'r3',readAt:Date.parse('2025-04-09T13:00:00Z')}]};
 const p2=plan(db,newer,{conflictPolicy:'prefer-backup'});
 assert.equal(p2.items.find(i=>i.kind==='read-receipt').action,'replace');
 commit(db,p2);
 assert.equal(db.prepare('SELECT read_at FROM read_receipts').get().read_at,Date.parse('2025-04-09T13:00:00Z'));
 assert.equal(db.prepare('SELECT count(*) n FROM read_receipts').get().n,1);
 assert.equal(db.prepare("SELECT count(*) n FROM sites_import_map WHERE kind='read-receipt'").get().n,1);
 const replay=plan(db,newer,{conflictPolicy:'prefer-backup'});
 assert.equal(replay.items.find(i=>i.kind==='read-receipt').action,'skip');
 assert.equal(replay.counts.conflict,0);
});


test('a natural-key receipt cannot reuse a target row owned by a different import source',t=>{
 const db=database(t),base={
  diary:{payload:{}},
  smallNotes:[note()],
  readReceipts:[{id:'r1',contentType:'small_note',contentId:'n1',readerRole:'ping',readAt:Date.parse('2025-04-09T11:00:00Z')}]
 };
 commit(db,plan(db,base,{conflictPolicy:'prefer-backup'}));
 const targetId=db.prepare('SELECT id FROM read_receipts').get().id;
 // The schema permits exactly one owner per (kind,target_id). Replace the
 // original mapping with a foreign owner to construct a valid protected target.
 db.prepare("DELETE FROM sites_import_map WHERE source=? AND kind='read-receipt'").run(source);
 db.prepare('INSERT INTO sites_import_map(source,kind,source_id,target_id,source_sha256,target_revision) VALUES (?,?,?,?,?,?)')
  .run('another-source','read-receipt','other-r',targetId,'other-digest',1);
 const changed={...base,readReceipts:[{...base.readReceipts[0],id:'r2',readAt:Date.parse('2025-04-09T12:00:00Z')}]};
 const p=plan(db,changed,{conflictPolicy:'prefer-backup'});
 const item=p.items.find(i=>i.kind==='read-receipt');
 assert.equal(item.action,'conflict');
 assert.equal(item.reason,'TARGET_HAS_OTHER_SOURCE');
});
