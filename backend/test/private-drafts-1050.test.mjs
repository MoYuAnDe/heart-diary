import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import Database from '../../tools/runtime/database.mjs';
import {openDatabase} from '../src/db/worker.mjs';
import {closure} from '../src/backup/closure.mjs';
import {checkSchema,digests,hash} from '../src/backup/policy.mjs';
import {copyBusinessDatabase} from '../src/backup/snapshot.mjs';
import {moduleDeclaration} from '../src/backup/modules.mjs';
import {identity,verifyBundle} from '../src/backup/verify.mjs';
import {
  putPrivateDraft,readPrivateDrafts,readPrivateDraftHistory,
  putPrivateDraftFile,readPrivateDraftFile,
} from '../src/features/private-drafts.mjs';
import {submitPrivateDraft,verifyPrivateDraftCompletion} from '../src/features/private-draft-submission.mjs';
import {executeCommand} from '../src/commands/execute.mjs';

const now=1_800_000_000_000;
const a={role:'peng',deviceId:'device-a',datasetEpoch:'epoch'};
const b={role:'peng',deviceId:'device-b',datasetEpoch:'epoch'};
const c={role:'ping',deviceId:'device-c',datasetEpoch:'epoch'};
const admin={role:'admin',deviceId:'admin-device',datasetEpoch:'epoch'};
const publication={dataRootId:'draft-test',dbRelativePath:'db/main.sqlite',schemaVersion:18};
function setup(t){
  const base=fs.mkdtempSync(path.join(os.tmpdir(),'private-drafts-1050-'));
  t.after(()=>fs.rmSync(base,{recursive:true,force:true}));
  let db=openDatabase(publication,base);
  assert.equal(checkSchema(db),18);
  db.close();
  db=openDatabase({...publication,schemaVersion:19},base);
  t.after(()=>{if(db.open)db.close()});
  return {db,base};
}
const revision=(mutationId,editedAt=now,parentMutationId=null,overrides={})=>({
  mutationId,parentMutationId,editedAt,targetId:null,state:'active',content:{text:mutationId},attachments:[],...overrides,
});
const error=(call,code)=>assert.throws(call,{code});
const put=(db,ctx,id,body)=>putPrivateDraft(db,ctx,'diary',id,body,now,
  (key,mutation)=>verifyPrivateDraftCompletion(db,ctx,key,mutation)).current;
const list=(db,ctx,after=0)=>readPrivateDrafts(db,ctx,after,now);

test('stable owner, same-day distinct identities, idempotency, and private attachments survive a backup copy',t=>{
  const {db,base}=setup(t),bytes=Buffer.from('synthetic image bytes'),sha=hash(bytes);
  error(()=>put(db,a,'one',revision('a',now,null,{attachments:[sha]})),'DRAFT_ATTACHMENT_MISSING');
  assert.deepEqual(putPrivateDraftFile(db,a,sha,bytes),{sha256:sha,bytes:bytes.length});
  assert.deepEqual(putPrivateDraftFile(db,b,sha,bytes),{sha256:sha,bytes:bytes.length});
  assert.deepEqual(readPrivateDraftFile(db,b,sha),bytes);
  error(()=>readPrivateDraftFile(db,c,sha),'NOT_FOUND');
  error(()=>readPrivateDraftFile(db,admin,sha),'FORBIDDEN');
  const one=revision('a',now,null,{content:{date:'2026-11-10'},attachments:[sha]});
  assert.equal(put(db,a,'one',one).sourceId,a.deviceId);
  assert.equal(put(db,b,'one',one).sourceId,a.deviceId);
  error(()=>put(db,b,'one',{...one,content:{date:'2026-11-09'}}),'IDEMPOTENCY_MISMATCH');
  error(()=>put(db,c,'one',revision('foreign-write')),'NOT_FOUND');
  error(()=>list(db,admin),'FORBIDDEN');
  error(()=>readPrivateDraftHistory(db,c,'diary','one',0,now),'NOT_FOUND');
  assert.deepEqual(list(db,c).rows,[]);
  put(db,a,'two',revision('b',now,null,{content:{date:'2026-11-10'}}));
  put(db,b,'one',revision('newer',now+1,'a'));
  assert.equal(readPrivateDraftHistory(db,a,'diary','one',0,now).rows.length,2);
  assert.deepEqual(list(db,b).rows.map(r=>r.draftId).sort(),['one','two']);
  assert.equal(db.prepare('SELECT count(*) n FROM entity_versions').get().n,0);
  const bundle=path.join(base,'bundle'),file=path.join(bundle,'business.sqlite'),summary=digests(db),closureData=closure(db);
  fs.mkdirSync(bundle);
  copyBusinessDatabase(db,file,19,summary,closureData);
  fs.writeFileSync(path.join(bundle,'manifest.json'),JSON.stringify({
    ...moduleDeclaration(19),protocolVersion:1,status:'complete',backupId:'draft-backup',
    source:{rootId:publication.dataRootId,schemaVersion:19,cutSeq:0},
    database:{relativePath:'business.sqlite',...identity(file)},media:[],businessDigests:summary,
    excluded:closureData.excluded,rebuildVariants:[],
  }));
  assert.equal(verifyBundle(bundle,{requireComplete:false}).ok,true);
  const restored=new Database(file);
  t.after(()=>restored.close());
  assert.deepEqual(digests(restored),summary);
  assert.equal(checkSchema(restored),19);
  assert.equal(list(restored,b).rows.find(row=>row.draftId==='one').mutationId,'newer');
  assert.deepEqual(readPrivateDraftHistory(restored,b,'diary','one',0,now).rows[0].attachments,[sha]);
  assert.deepEqual(readPrivateDraftFile(restored,b,sha),bytes);
  restored.prepare('UPDATE private_draft_files SET content=?').run(Buffer.from('x'.repeat(bytes.length)));
  assert.throws(()=>closure(restored),/BUSINESS_RELATION_FAILURE/);
});

test('calibrated concurrency, ancestry, future clocks and pages converge without losing snapshots',t=>{
  const {db}=setup(t);
  assert.equal(put(db,b,'fork',revision('newer',now-2,'base')).mutationId,'newer');
  assert.equal(put(db,a,'fork',revision('late-old',now-7)).mutationId,'newer');
  assert.equal(put(db,a,'fork',revision('base',now-1)).mutationId,'newer');
  const first=list(db,b).cursor;
  assert.equal(put(db,b,'fork',revision('bad-clock',now+86400000)).mutationId,'newer');
  assert.equal(list(db,b,first).rows.length,0);
  assert.equal(put(db,b,'fork',revision('child',null,'newer')).mutationId,'child');
  const x=revision('tie-a',now-100),y=revision('tie-b',now-100);
  put(db,b,'tie-1',y);assert.equal(put(db,a,'tie-1',x).mutationId,'tie-b');
  put(db,a,'tie-2',x);assert.equal(put(db,b,'tie-2',y).mutationId,'tie-b');
  put(db,b,'only-child',revision('untrusted-child',null,'missing'));
  assert.equal(put(db,a,'only-child',revision('missing',now)).mutationId,'untrusted-child');
  for(let i=0;i<73;i++)put(db,a,'page-'+i,revision('seq-'+i,now));
  let cursor=0,rows=[];
  while(true){
    const page=list(db,b,cursor);
    assert.ok(page.rows.every(r=>r.seq>cursor));
    rows.push(...page.rows);cursor=page.cursor;
    if(!page.more)break;
  }
  assert.equal(new Set(rows.map(r=>r.draftId)).size,77);
  assert.equal(readPrivateDraftHistory(db,b,'diary','fork',0,now).rows.length,5);
});

function entry(ctx,operationId,id){
  return {apiVersion:2,operationId,deviceId:ctx.deviceId,datasetEpoch:ctx.datasetEpoch,expectedRevision:null,
    payload:{entryId:id,date:'2026-11-10',time:null,text:'synthetic',why:'',mood:null,moodOptionId:null,
      stickerId:null,favorite:false,memorial:false,photos:[],expectedOrderRevision:0}};
}
test('shared save, matching completion and cross-device replay commit atomically',t=>{
  const {db}=setup(t),id='formal-entry',route='/api/v2/entries/'+id,scope='diary';
  put(db,a,id,revision('sent',now-5,null,{targetId:id}));
  put(db,a,id,revision('next',now-4,'sent',{targetId:id}));
  const send=(ctx,op,abort=false)=>submitPrivateDraft(db,ctx,scope,id,'sent','PUT',route,entry(ctx,op,id),now,
    input=>executeCommand(db,ctx,input,'PUT',route,now,()=>abort));
  error(()=>send(a,'first',true),'TRANSACTION_ABORTED');
  assert.equal(db.prepare('SELECT count(*) n FROM operation_receipts').get().n,0);
  assert.equal(readPrivateDraftHistory(db,a,scope,id,0,now).rows.length,2);
  assert.equal(send(a,'first').replayed,false);
  assert.equal(send(b,'second').replayed,true);
  assert.equal(db.prepare('SELECT count(*) n FROM entity_versions').get().n,1);
  assert.equal(db.prepare('SELECT count(*) n FROM operation_receipts').get().n,2);
  assert.equal(list(db,b).rows[0].mutationId,'next');
  error(()=>submitPrivateDraft(db,b,scope,id,'next','PUT',route,entry(b,'other',id),now,()=>assert.fail()),'DRAFT_ALREADY_SUBMITTED');
  error(()=>put(db,a,id,revision('fake-done',now,'next',{targetId:id,state:'complete',content:null,operationId:'fake'})),'DRAFT_RECEIPT_REQUIRED');
  const done='legacy-submission',legacyRoute='/api/v2/entries/'+done;
  executeCommand(db,a,entry(a,'legacy',done),'PUT',legacyRoute,now,()=>false);
  assert.equal(put(db,a,done,revision('legacy-done',now,'unseen',{targetId:done,state:'complete',content:null,operationId:'legacy'})).state,'complete');
  assert.equal(put(db,b,done,revision('unseen',now-3,null,{targetId:done})).state,'complete');
  assert.equal(put(db,b,done,revision('old-other',now-10,null,{targetId:done})).state,'complete');
  assert.equal(put(db,b,done,revision('later',null,'unseen',{targetId:done})).mutationId,'later');
  const deleted='deleted-draft';
  put(db,a,deleted,revision('delete-base',now-10));
  assert.equal(put(db,a,deleted,revision('deleted-mark',now-5,'delete-base',{state:'deleted',content:null})).state,'deleted');
  assert.equal(put(db,b,deleted,revision('late-offline',now-2,'delete-base')).state,'deleted');
  assert.equal(put(db,b,deleted,revision('explicit-new',null,'deleted-mark')).mutationId,'explicit-new');
});
