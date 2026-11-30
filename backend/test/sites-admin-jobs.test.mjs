import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {tmpdir} from 'node:os';
import {randomUUID} from 'node:crypto';
import {Readable} from 'node:stream';
import {spawnSync} from 'node:child_process';
import test from 'node:test';
import {openDatabase} from '../src/db/worker.mjs';
import {seedCredentials} from '../src/auth/sessions.mjs';
import {createBackupJobs,instanceId} from '../src/admin/backup-jobs.mjs';
import {commitSitesMerge,planSitesMerge,sitesSource} from '../src/import/sites-merge.mjs';

const password='synthetic-admin-password';
const source=text=>({diary:{payload:{entries:[{id:'fixture-entry',author:0,authorRole:'peng',date:'2026-11-19',text}]}}});
function fixture(t,{afterCut}={}) {
  const base=fs.mkdtempSync(path.join(tmpdir(),'hd-sites-admin-'));
  const publication={schemaVersion:24,dataRootId:'fixture',publicationId:'fixture-publication',datasetEpoch:'fixture-epoch',
    authGeneration:'fixture-auth',dbRelativePath:'roots/fixture/db/main.sqlite',mediaRelativePath:'roots/fixture/media'};
  const db=openDatabase(publication,base);
  seedCredentials(db,{admin:password,peng:'synthetic-peng-password',ping:'synthetic-ping-password'});
  const key=path.join(base,'identity');
  const generated=spawnSync('age-keygen',['-o',key],{encoding:'utf8'});
  assert.equal(generated.status,0,generated.stderr);
  const recipient=generated.stderr.trim().split(' ').at(-1);
  const options={base,publication,recipient,identityPath:key,withCut:async fn=>{
    const result=await fn();afterCut?.(db);return result;
  }};
  let serve=createBackupJobs(options);
  t.after(()=>{db.close();fs.rmSync(base,{recursive:true,force:true});});
  const admin={adminId:'admin',sessionId:'fixture-session'};
  async function request(method,route,body,{beforeBody}={}) {
    const bytes=Buffer.isBuffer(body)?body:body===undefined?Buffer.alloc(0):Buffer.from(JSON.stringify(body));
    const req=Readable.from(bytes.length?[bytes]:[]);
    Object.assign(req,{method,headers:{'content-length':String(bytes.length)}});
    const response={};
    const context={req,res:{},url:new URL('/api/admin/v1/backup-jobs'+route,'https://admin.test'),db,
      json:async()=>{await beforeBody?.();return body;},now:()=>1795050000000,meta:{requestId:randomUUID()},reauthorize:()=>admin,
      send:(_res,status,result)=>Object.assign(response,{status,body:result})};
    assert.equal(await serve(context,admin),true);
    return response;
  }
  async function wait(id,states) {
    for(let i=0;i<1000;i++){
      const job=(await request('GET','/'+id)).body;
      if(states.includes(job.state))return job;
      await new Promise(resolve=>setTimeout(resolve,20));
    }
    assert.fail('backup job did not finish');
  }
  async function upload(data) {
    const id=(await request('POST','',{kind:'sites',password,requestId:randomUUID()})).body.id;
    const input=path.join(base,'input-'+id);fs.mkdirSync(input);
    fs.writeFileSync(path.join(input,'data.json'),JSON.stringify(data));
    const python=`import sys,json,hashlib,zipfile,pathlib
p=pathlib.Path(sys.argv[1]);b=(p/'data.json').read_bytes();h=hashlib.sha256(b).hexdigest()
part=dict(index=0,name='heart-diary-data.zip',files=[],bytes=0)
m=dict(format='heart-diary-backup',formatVersion=1,schemaVersion=14,backupId='synthetic',complete=True,databaseSnapshotAt='2026-11-19T02:11:12.064Z',timezone='Asia/Shanghai',dataSha256=h,totalBytes=0,counts=dict(entries=len(json.loads(b)['diary']['payload']['entries'])),files=[],parts=[part])
(p/'manifest.json').write_text(json.dumps(m))
with zipfile.ZipFile(p/part['name'],'w') as z:
 z.writestr('volume.json',json.dumps(dict(format=m['format'],formatVersion=1,backupId='synthetic',index=0,name=part['name'])))
 z.writestr('checksums.json',json.dumps({'data.json':dict(size=len(b),sha256=h)}));z.writestr('data.json',b)
`;
    const made=spawnSync('python3',['-c',python,input],{encoding:'utf8'});assert.equal(made.status,0,made.stderr);
    for(const name of ['manifest.json','heart-diary-data.zip'])assert.equal((await request('PUT','/'+id+'/sites-file?name='+name,fs.readFileSync(path.join(input,name)))).status,200);
    return id;
  }
  function applyInput(job,extra={}){
    return {password,confirm:true,target:instanceId(publication),fingerprint:job.review.inventory.fingerprint,
      stateHash:job.review.stateHash,conflictPolicy:job.review.conflictPolicy,acknowledgeWarnings:true,...extra};
  }
  function seed(){const plan=planSitesMerge(db,{source:sitesSource,data:source('previous'),files:[]});
    commitSitesMerge(db,plan,[],{source:sitesSource,jobId:'previous',fingerprint:'a'.repeat(64),at:1795040000000});}
  return {base,db,request,wait,upload,applyInput,seed,restart:()=>{serve=createBackupJobs(options);}};
}

test('admin review binds policy and executes replacement-only jobs with protection and safe recovery',async t=>{
  const f=fixture(t);f.seed();const id=await f.upload(source('new backup'));
  await assert.rejects(f.request('POST','/'+id+'/sites-preview',{conflictPolicy:'unknown'}),/SITES_POLICY_INVALID/);
  const uploaded=(await f.request('GET','/'+id)).body;
  assert.equal(uploaded.state,'awaiting-upload');assert.equal(uploaded.phase,'received');
  assert.deepEqual(uploaded.uploadFiles.map(({name,bytes})=>[name,bytes]),['manifest.json','heart-diary-data.zip'].map(name=>
    [name,fs.statSync(path.join(f.base,'input-'+id,name)).size]));
  const started=await f.request('POST','/'+id+'/sites-preview',{conflictPolicy:'prefer-backup'});
  assert.equal(started.body.phase,'unpacking');
  const review=await f.wait(id,['sites-review','awaiting-upload']);
  assert.equal(review.phase,'review');
  assert.equal(review.code,null);assert.equal(review.review.conflictPolicy,'prefer-backup');
  assert.equal(review.review.preview.snapshotAt,'2026-11-19T02:11:12.064Z');
  assert.equal(review.review.preview.counts.add,0);assert.equal(review.review.preview.counts.replace,1);
  await assert.rejects(f.request('POST','/'+id+'/sites-apply',f.applyInput(review,{conflictPolicy:'preserve'})),/SITES_POLICY_CHANGED/);
  await assert.rejects(f.request('POST','/'+id+'/sites-apply',f.applyInput(review,{password:'wrong'})),/CURRENT_PASSWORD_INVALID/);
  const apply=await f.request('POST','/'+id+'/sites-apply',f.applyInput(review));
  assert.equal(apply.status,202);assert.equal(apply.body.phase,'protecting');
  const done=await f.wait(id,['sites-complete','sites-review','awaiting-upload']);
  assert.equal(done.state,'sites-complete',done.code);assert.equal(done.result.replaced,1);
  assert.equal(JSON.parse(f.db.prepare('SELECT payload FROM diary').get().payload).entries[0].text,'new backup');
  assert.equal((await f.request('GET','/'+done.protectionId)).body.state,'complete');
  assert.equal(done.phase,'import-complete');
  assert.equal((await f.request('POST','/'+id+'/sites-apply',f.applyInput(review))).status,200);
  assert.equal(Object.hasOwn(done.result,'audit'),false);
  const persisted=JSON.parse(f.db.prepare('SELECT result_json FROM sites_import_runs WHERE id=?').get(id).result_json);
  assert.ok(persisted.audit.length>0);
  const file=path.join(f.base,'backup-jobs',id,'job.json'),job=JSON.parse(fs.readFileSync(file));
  job.state='sites-importing';delete job.result;fs.writeFileSync(file,JSON.stringify(job));f.restart();
  const recovered=(await f.request('GET','/'+id)).body;
  assert.equal(recovered.state,'sites-complete');assert.equal(Object.hasOwn(recovered.result,'audit'),false);
  const listed=(await f.request('GET','')).body.jobs.find(job=>job.id===id);
  assert.equal(Object.hasOwn(listed.result,'audit'),false);
});

test('source author conflicts block the entire job before protection or content writes',async t=>{
  const f=fixture(t);f.seed();const input=source('wrong owner');input.diary.payload.entries[0].author=1;input.diary.payload.entries[0].authorRole='ping';
  const id=await f.upload(input);await f.request('POST','/'+id+'/sites-preview',{conflictPolicy:'prefer-backup'});
  const review=await f.wait(id,['sites-review','awaiting-upload']);
  assert.equal(review.review.preview.blocked,true);
  await assert.rejects(f.request('POST','/'+id+'/sites-apply',f.applyInput(review)),/SITES_REVIEW_BLOCKED/);
  assert.equal((await f.request('GET','')).body.jobs.length,1);
  assert.equal(JSON.parse(f.db.prepare('SELECT payload FROM diary').get().payload).entries[0].text,'previous');
});

test('a stale review retains its completed protection backup even when apply is refused',async t=>{
  const f=fixture(t,{afterCut:db=>db.prepare("INSERT INTO profiles VALUES ('peng','changed while backing up',NULL,1,0)").run()});
  f.seed();const id=await f.upload(source('new backup'));await f.request('POST','/'+id+'/sites-preview',{conflictPolicy:'prefer-backup'});
  const review=await f.wait(id,['sites-review','awaiting-upload']);
  await f.request('POST','/'+id+'/sites-apply',f.applyInput(review));
  const stopped=await f.wait(id,['sites-complete','sites-review','awaiting-upload']);
  assert.equal(stopped.code,'BACKUP_TARGET_CHANGED');assert.ok(stopped.protectionId);
  assert.equal(stopped.phase,'import-failed');
  assert.equal((await f.request('GET','/'+stopped.protectionId)).body.state,'complete');
  assert.equal(JSON.parse(f.db.prepare('SELECT payload FROM diary').get().payload).entries[0].text,'previous');
  assert.equal(f.db.prepare('SELECT count(*) n FROM sites_import_runs').get().n,1);
});

test('historical missing-entry warnings require acknowledgement before applying',async t=>{
  const f=fixture(t),data=source('current source');
  data.notifications=[{id:'orphan-notice',eventKey:'orphan-event',recipientRole:'ping',actorRole:'peng',type:'entry_created',
    entityType:'entry',entityId:'deleted-source-entry',createdAt:'2026-11-18T02:00:00Z',metadata:{}}];
  const id=await f.upload(data);await f.request('POST','/'+id+'/sites-preview',{conflictPolicy:'prefer-backup'});
  const review=await f.wait(id,['sites-review','awaiting-upload']);
  assert.equal(review.review.preview.warnings.length,1);assert.equal(review.review.preview.blocked,false);
  await assert.rejects(f.request('POST','/'+id+'/sites-apply',f.applyInput(review,{acknowledgeWarnings:false})),/SITES_WARNINGS_UNCONFIRMED/);
  assert.equal(f.db.prepare('SELECT count(*) n FROM entity_versions').get().n,0);
});

test('a duplicate confirmation delayed while reading the request body cannot start another import',async t=>{
  const f=fixture(t),id=await f.upload(source('new record'));
  await f.request('POST','/'+id+'/sites-preview',{conflictPolicy:'prefer-backup'});
  const review=await f.wait(id,['sites-review']);
  const input=f.applyInput(review),route='/'+id+'/sites-apply';
  let release;
  const held=new Promise(resolve=>{release=resolve;});
  const duplicate=f.request('POST',route,input,{beforeBody:()=>held});
  try{
    assert.equal((await f.request('POST',route,input)).status,202);
    assert.equal((await f.wait(id,['sites-complete','sites-review'])).state,'sites-complete');
  }finally{release();}
  const replay=await duplicate;
  assert.equal(replay.status,200);assert.equal(replay.body.state,'sites-complete');
  assert.equal((await f.request('GET','')).body.jobs.filter(job=>job.kind==='backup').length,1);
  assert.equal(f.db.prepare('SELECT count(*) n FROM sites_import_runs').get().n,1);
});

test('a native upload interrupted by server restart can resume the same task',async t=>{
  const f=fixture(t);
  const {id}=(await f.request('POST','',{kind:'restore',password,requestId:randomUUID()})).body;
  const folder=path.join(f.base,'backup-jobs',id),file=path.join(folder,'job.json');
  const interrupted=JSON.parse(fs.readFileSync(file,'utf8'));
  fs.writeFileSync(file,JSON.stringify({...interrupted,state:'uploading',phase:'receiving'}));
  fs.writeFileSync(path.join(folder,'upload.part'),'only part of the archive');
  f.restart();
  const resumed=(await f.request('GET','/'+id)).body;
  assert.equal(resumed.state,'awaiting-upload');
  assert.equal(resumed.phase,'upload-failed');
  assert.equal(fs.existsSync(path.join(folder,'upload.part')),false);
});

test('an encrypted project restore exposes the accepted file and final rehearsal without applying',async t=>{
  const f=fixture(t);
  const backup=(await f.request('POST','',{kind:'backup',password,requestId:randomUUID()})).body;
  const completed=await f.wait(backup.id,['complete','failed']);
  assert.equal(completed.state,'complete',completed.code);
  const archive=fs.readFileSync(path.join(f.base,'backup-jobs',backup.id,'archive.age'));
  const begin=(await f.request('POST','',{kind:'restore',password,requestId:randomUUID()})).body;
  assert.equal(begin.state,'awaiting-upload');
  const name='合成 备份.zip.age';
  const accepted=await f.request('PUT','/'+begin.id+'/upload?name='+encodeURIComponent(name),archive);
  assert.equal(accepted.status,202);assert.equal(accepted.body.phase,'received');
  assert.deepEqual(accepted.body.uploadFiles,[{name,bytes:archive.length}]);
  const done=await f.wait(begin.id,['review','failed']);
  assert.equal(done.state,'review',done.code);assert.equal(done.phase,'review');
  assert.equal(done.overview.fingerprint,completed.archive.sha256);
  assert.equal(done.impact.deviceRePair,true);
  assert.deepEqual((await f.request('GET','')).body.jobs.find(job=>job.id===begin.id).uploadFiles,accepted.body.uploadFiles);
  const legacy=(await f.request('POST','',{kind:'restore',password,requestId:randomUUID()})).body;
  assert.equal((await f.request('PUT','/'+legacy.id+'/upload',archive)).status,202);
  assert.equal((await f.wait(legacy.id,['review','failed'])).state,'review');
});
