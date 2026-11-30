import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {DatabaseSync} from 'node:sqlite';
import test from 'node:test';
import {albumCommentsDDL} from '../src/db/migrations/017-album-comments.mjs';
import {adminConsoleDDL} from '../src/db/migrations/019-admin-console.mjs';
import {validateSchema} from '../src/protocol/contracts.mjs';

const admin = {role:'admin',adminId:'admin',sessionId:'web-session',datasetEpoch:'epoch',authGeneration:'auth'};
const at = Date.parse('2026-11-10T10:00:00Z');
const sharedSchema = name => JSON.parse(fs.readFileSync(new URL(`../../protocol/contracts/admin/${name}.schema.json`,import.meta.url),'utf8'));
function assertContract(name,definition,value) {
  const schema=sharedSchema(name);
  assert.equal(validateSchema(schema.$defs[definition],value,schema),true,`${name}.${definition} accepts the handler response`);
}
const entry = (id,owner,text) => ({id,owner_role:owner,authorRole:owner,author:owner==='peng'?0:1,
  apiVersion:2,date:'2026-11-09',time:'09:00',text,why:'完整缘由',mood:'',moodOptionId:null,stickerId:null,
  favorite:false,memorial:false,photos:[],orderRevision:1,legacyMetadata:{token:'internal-data'}});

function fixture(t) {
  const db = new DatabaseSync(':memory:');
  t.after(() => db.close());
  db.transaction = fn => ({immediate() {
    if(db.isTransaction)return fn();
    db.exec('BEGIN IMMEDIATE');
    try {const result=fn();db.exec('COMMIT');return result;}
    catch(error){db.exec('ROLLBACK');throw error;}
  }});
  db.exec(fs.readFileSync(new URL('../src/db/schema.sql',import.meta.url),'utf8'));
  db.exec(albumCommentsDDL);
  db.exec(adminConsoleDDL);
  const first=entry('entry-a','peng','当前正文'),second=entry('entry-b','ping','成员二正文');
  db.prepare('INSERT INTO dataset_meta VALUES (?,?)').run('root',20);
  db.prepare('INSERT INTO diary VALUES (?,?,?)').run('couple-lab',JSON.stringify({entries:[first,second]}),2);
  db.prepare('INSERT INTO entity_versions VALUES (?,?,?,?,?),(?,?,?,?,?)').run('couple-lab','entry',first.id,2,at,'couple-lab','entry',second.id,1,at);
  db.exec("INSERT INTO entry_orders VALUES ('entry-a',1),('entry-b',1)");
  db.prepare('INSERT INTO entity_history VALUES (?,?,?,?,?,?,?,?,?,?)').run('version-a','couple-lab','entry',first.id,1,2,'ping','previous-op',at-1,
    JSON.stringify({entry:entry(first.id,'peng','早期完整正文'),links:[],deleted:false}));
  const now = {value:at};
  async function request(handler,url,{body,actor=admin,mediaRoot,headers={}}={}) {
    let response;
    const context={db,publication:{datasetEpoch:'epoch',authGeneration:'auth',schemaVersion:20},meta:{requestId:'request',sourceIp:null,userAgent:null},
      url:new URL(url,'https://example.test'),req:{method:body?'POST':'GET',headers},res:{writeHead(status,headers){response={status,headers};},end(bytes){response.body=bytes;}},
      mediaRoot,json:async()=>body,send(_res,status,data){response={status,data};},assertGate(){},reauthorize:()=>actor,now:()=>now.value};
    assert.equal(await handler(context,actor),true);
    return response;
  }
  return {db,now,request};
}

async function feature(name) {
  const module = await import(`../src/admin/${name}.mjs`).catch(error => {
    if(error.code!=='ERR_MODULE_NOT_FOUND'||!error.url?.endsWith(`/admin/${name}.mjs`))throw error;
    return null;
  });
  assert.ok(module,`Admin ${name} handler is available`);
  return module;
}

test('history filters owners and pages without exposing diary bodies in list rows',async t=>{
  const {serveAdminHistory}=await feature('history');
  const {request}=fixture(t);
  const first=await request(serveAdminHistory,'/api/admin/v1/history?type=entry&limit=1');
  assertContract('history','historyList',first.data);
  assert.equal(first.data.items.length,1);
  assert.equal(first.data.items[0].id,'entry-a');
  assert.equal(first.data.items[0].owner,'peng');
  assert.equal(JSON.stringify(first.data).includes('当前正文'),false);
  const second=await request(serveAdminHistory,`/api/admin/v1/history?type=entry&limit=1&cursor=${first.data.nextCursor}`);
  assert.equal(second.data.items[0].id,'entry-b');
  const ping=await request(serveAdminHistory,'/api/admin/v1/history?type=entry&role=ping&from=2026-11-09&to=2026-11-09');
  assert.deepEqual(ping.data.items.map(item=>item.id),['entry-b']);
  await assert.rejects(request(serveAdminHistory,'/api/admin/v1/history',{actor:{role:'peng'}}),{code:'FORBIDDEN'});
});

test('business-time pagination orders same-day records and leaves unknown dates last',async t=>{
  const {serveAdminHistory}=await feature('history');
  const {db,request}=fixture(t);
  const entries=[
    {...entry('unknown','ping','test'),date:'',time:null},
    {...entry('date-only','peng','test'),time:null},
    {...entry('z-morning','peng','test'),time:'07:30'},
    {...entry('a-evening','ping','test'),time:'18:55'},
    {...entry('b-evening','peng','test'),time:'18:55'},
    {...entry('older','peng','test'),date:'2026-10-01'},
  ];
  db.prepare("UPDATE diary SET payload=? WHERE id='couple-lab'").run(JSON.stringify({entries}));
  db.exec('DELETE FROM entity_versions');
  const insert=db.prepare("INSERT INTO entity_versions VALUES ('couple-lab','entry',?,?,?)");
  for(const item of entries)insert.run(item.id,item.id==='a-evening'?2:1,at);
  db.prepare('INSERT INTO suggestions VALUES (?,?,?,?,?)').run('suggestion',JSON.stringify({
    authorRole:'ping',title:'合成建议',createdAt:'2026-11-09T11:00:00.137+01:00',
  }),'{}',1,at);
  const ordered=[];
  let cursor=null;
  for(let index=0;index<4;index++){
    const params=new URLSearchParams({limit:'2',...(cursor?{cursor}:{})});
    const {data}=await request(serveAdminHistory,`/api/admin/v1/history?${params}`);
    assertContract('history','historyList',data);
    ordered.push(...data.items);
    if(index===0)await assert.rejects(request(serveAdminHistory,
      `/api/admin/v1/history?limit=2&role=ping&cursor=${data.nextCursor}`),{code:'INVALID_CURSOR'});
    cursor=data.nextCursor;
  }
  assert.equal(cursor,null);
  assert.deepEqual(ordered.map(item=>item.id),['a-evening','b-evening','suggestion','z-morning','date-only','older','unknown']);
  assert.equal(ordered[2].recordTime,'18:00:00.137');
  assert.equal(ordered.at(-1).recordDate,null);
  const filtered=await request(serveAdminHistory,'/api/admin/v1/history?role=ping&from=2026-11-09&to=2026-11-09');
  assert.deepEqual(filtered.data.items.map(item=>item.id),['a-evening','suggestion']);
});

test('saved versions page by change timestamp before revision and retain unknown change times last',async t=>{
  const {serveAdminHistory}=await feature('history');
  const {db,request}=fixture(t);
  db.exec('DELETE FROM entity_history');
  const insert=db.prepare('INSERT INTO entity_history VALUES (?,?,?,?,?,?,?,?,?,?)');
  for(const [index,stamp] of [at,at+3,0,at+3,at-1].entries()){
    insert.run('version-'+index,'couple-lab','entry','entry-a',index+1,index+2,'peng','operation-'+index,stamp,
      JSON.stringify({entry:entry('entry-a','peng','合成历史'),links:[],deleted:false}));
  }
  const ordered=[];
  let cursor=null;
  for(let index=0;index<3;index++){
    const params=new URLSearchParams({versionLimit:'2',...(cursor?{versionCursor:cursor}:{})});
    const {data}=await request(serveAdminHistory,`/api/admin/v1/history/entry/entry-a?${params}`);
    ordered.push(...data.versions);
    cursor=data.nextVersionCursor;
  }
  assert.equal(cursor,null);
  assert.deepEqual(ordered.map(item=>item.versionId),['version-3','version-1','version-0','version-4','version-2']);
  assert.equal(ordered.at(-1).changedAt,null);
});

test('history returns safe complete before-images and reports absent versions',async t=>{
  const {serveAdminHistory}=await feature('history');
  const {request}=fixture(t);
  const detail=await request(serveAdminHistory,'/api/admin/v1/history/entry/entry-a');
  assertContract('history','detail',detail.data);
  assert.equal(detail.data.current.content.text,'当前正文');
  assert.equal(detail.data.versions[0].revision,1);
  assert.equal(detail.data.versions[0].actor,'ping');
  assert.equal(JSON.stringify(detail.data).includes('internal-data'),false);
  const comparison=await request(serveAdminHistory,'/api/admin/v1/history/entry/entry-a/compare?from=version-a&to=current');
  assertContract('history','comparison',comparison.data);
  assert.deepEqual(comparison.data.differences.find(diff=>diff.field==='text'),{field:'text',before:'早期完整正文',after:'当前正文'});
  const unavailable=await request(serveAdminHistory,'/api/admin/v1/history/entry/entry-b');
  assert.equal(unavailable.data.historyMessage,'没有可用历史版本');
  await assert.rejects(request(serveAdminHistory,'/api/admin/v1/history/private_draft/draft-id'),{code:'NOT_FOUND'});
});

test('history lists saved records across business modules and returns full question answers',async t=>{
  const {serveAdminHistory}=await feature('history');
  const {db,request}=fixture(t);
  const date='2026-11-09',stamp=`${date}T03:00:00.000Z`;
  db.prepare('INSERT INTO entry_comments VALUES (?,?,?,?,?,?,?)').run('legacy:comment','entry-a',JSON.stringify({role:'peng',entryId:'entry-a',content:'留言正文',createdAt:stamp}),'{}',2,at,at);
  db.prepare('INSERT INTO entry_comment_history VALUES (?,?,?,?,?,?,?,?)').run('comment-version','legacy:comment',1,2,'admin','operation',at,JSON.stringify({role:'peng',entryId:'entry-a',content:'删除前的留言',createdAt:stamp}));
  db.prepare('INSERT INTO small_notes VALUES (?,?,?,?,?)').run('legacy-note:peng',JSON.stringify({role:'peng',date,content:'纸条正文'}),1,null,at);
  db.prepare('INSERT INTO daily_moods VALUES (?,?,?,?,?,?,?)').run('mood','ping',date,JSON.stringify({role:'ping',date,moodKey:'calm'}),1,null,at);
  db.prepare('INSERT INTO wishes VALUES (?,?,?,?,?)').run('wish',JSON.stringify({addedBy:'ping',text:'共同愿望'}),1,null,at);
  db.prepare('INSERT INTO suggestions VALUES (?,?,?,?,?)').run('suggestion',JSON.stringify({authorRole:'peng',title:'建议标题',description:'完整建议',createdAt:stamp}),'{}',1,at);
  db.prepare('INSERT INTO events VALUES (?,?,?,?,?)').run('event',JSON.stringify({title:'纪念日',date}),1,null,at);
  db.prepare('INSERT INTO couple_questions VALUES (?,?,?,?,?,?,?)').run('question','问题',1,1,stamp,stamp,'{}');
  db.prepare('INSERT INTO question_cycles VALUES (?,?,?)').run(1,stamp,'{}');
  db.prepare('INSERT INTO daily_question_assignments VALUES (?,?,?,?,?,?,?,?,?)').run('day:'+date,date,'question',1,'当天问题','daily',stamp,'{}',3);
  const answer=db.prepare('INSERT INTO question_answers VALUES (?,?,?,?,?,?,?,?)');
  answer.run('answer-peng','day:'+date,0,'成员一答案',1,stamp,stamp,'{}');
  answer.run('answer-ping','day:'+date,1,'成员二答案',1,stamp,stamp,'{}');
  db.prepare('INSERT INTO media_assets VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)').run('photo-asset','ping','internal-media-path',1,'hash','image/jpeg',1,1,'test','hash',1,'verified',at);
  db.prepare('INSERT INTO album_photos VALUES (?,?,?,?,?,?,?)').run('photo','photo-asset',JSON.stringify({assetId:'photo-asset',uploaderRole:'ping',caption:'照片说明',photoDate:date,originalFilename:'C:\\internal\\hidden\\photo.jpg'}),'{}',2,null,at);
  db.prepare('INSERT INTO album_photo_history VALUES (?,?,?,?,?,?,?,?)').run('photo-version','photo',1,2,'ping','operation',at,JSON.stringify({assetId:'photo-asset',uploaderRole:'ping',caption:'旧照片说明',photoDate:date}));
  db.prepare('INSERT INTO album_comments VALUES (?,?,?,?,?,?,?,?)').run('photo-comment','photo','peng','照片留言',at,at,1,null);
  db.prepare('INSERT INTO monthly_memories(id,month,cutoff_date,revision,status,summary,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?)').run('month','2026-11',date,1,'draft','月度正文',stamp,stamp);
  const response=await request(serveAdminHistory,'/api/admin/v1/history');
  assert.deepEqual(new Set(response.data.items.map(item=>item.type)),new Set(['entry','entry_comment','small_note','daily_mood','wish','suggestion','event','question','album_photo','album_comment','monthly_memory']));
  const question=await request(serveAdminHistory,`/api/admin/v1/history/question/day:${date}`);
  assert.deepEqual(question.data.current.content.answers.map(({role,text})=>({role,text})),[{role:'peng',text:'成员一答案'},{role:'ping',text:'成员二答案'}]);
  assert.equal(question.data.historyAvailable,false);
  const comment=await request(serveAdminHistory,'/api/admin/v1/history/entry_comment/legacy:comment/versions/comment-version');
  assert.equal(comment.data.version.content.content,'删除前的留言');
  const photo=await request(serveAdminHistory,'/api/admin/v1/history/album_photo/photo');
  assert.equal(photo.data.current.content.caption,'照片说明');
  assert.equal(photo.data.current.content.originalFilename,'photo.jpg');
  assert.equal(JSON.stringify(photo.data).includes('internal-media-path'),false);
});

test('protected media requires a record attachment association and returns no-store',async t=>{
  const {serveAdminHistory}=await feature('history');
  const {db,request}=fixture(t),mediaRoot=fs.mkdtempSync(path.join(os.tmpdir(),'admin-history-'));
  t.after(()=>fs.rmSync(mediaRoot,{recursive:true,force:true}));
  const bytes=Buffer.from('synthetic protected bytes'),sha=createHash('sha256').update(bytes).digest('hex');
  fs.writeFileSync(path.join(mediaRoot,'media-file'),bytes);
  db.prepare('INSERT INTO media_assets VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)').run('asset','peng','media-file',bytes.length,sha,'image/jpeg',1,1,'test',sha,1,'verified',at);
  db.prepare('INSERT INTO media_links VALUES (?,?,?,?,?,?,?,NULL)').run('link','couple-lab','entry','entry-a','asset',0,2);
  const response=await request(serveAdminHistory,'/api/admin/v1/history/entry/entry-a/media/asset/original',{mediaRoot});
  assert.deepEqual(response.body,bytes);
  assert.equal(response.headers['cache-control'],'no-store');
  await assert.rejects(request(serveAdminHistory,'/api/admin/v1/history/entry/entry-b/media/asset/original',{mediaRoot}),{code:'NOT_FOUND'});
});

test('restore binds a preview to its session and records one new diary revision',async t=>{
  const {serveAdminRestore}=await feature('restore');
  const {db,request}=fixture(t);
  const preview=await request(serveAdminRestore,'/api/admin/v1/restores/preview',{body:{entryId:'entry-a',mode:'version',versionId:'version-a'}});
  assertContract('restore','preview',preview.data);
  assert.equal(preview.data.before.content.text,'当前正文');
  assert.equal(preview.data.after.content.text,'早期完整正文');
  const {operationId,proof}=preview.data,body={operationId,proof,confirm:true,reason:'恢复原文'};
  await assert.rejects(request(serveAdminRestore,'/api/admin/v1/restores/commit',{body:{...body,confirm:false}}),{code:'INVALID_RESTORE'});
  await assert.rejects(request(serveAdminRestore,'/api/admin/v1/restores/commit',{body,actor:{...admin,sessionId:'another-session'}}),{code:'RESTORE_PREVIEW_INVALID'});
  const commit=await request(serveAdminRestore,'/api/admin/v1/restores/commit',{body});
  assertContract('restore','commit',commit.data);
  assert.deepEqual(commit.data,{entryId:'entry-a',owner:'peng',revision:3,restoredFrom:'version-a',replayed:false});
  const replay=await request(serveAdminRestore,'/api/admin/v1/restores/commit',{body});
  assert.equal(replay.data.replayed,true);
  assert.equal(db.prepare('SELECT count(*) AS n FROM entity_history').get().n,2);
  const audit=db.prepare("SELECT * FROM admin_audit_events WHERE event_type='admin_entry_restored' AND result='success'").get();
  assert.equal(audit.actor,'admin');
  assert.equal(audit.owner,'peng');
  assert.equal(audit.reason,'恢复原文');
  assert.equal(JSON.stringify(audit).includes('早期完整正文'),false);
});

test('restore rejects stale previews and rolls back business changes when success audit fails',async t=>{
  const {serveAdminRestore}=await feature('restore');
  const {db,request}=fixture(t);
  const preview=()=>request(serveAdminRestore,'/api/admin/v1/restores/preview',{body:{entryId:'entry-a',mode:'version',versionId:'version-a'}});
  const commit=({data:{proof,operationId}})=>request(serveAdminRestore,'/api/admin/v1/restores/commit',{body:{proof,operationId,confirm:true,reason:'合成数据回归'}});
  const stale=await preview();
  db.exec("UPDATE entity_versions SET revision=3 WHERE entity_id='entry-a'");
  await assert.rejects(commit(stale),{code:'REVISION_CONFLICT'});
  const current=await preview();
  db.exec(`CREATE TRIGGER stop_restore_audit BEFORE INSERT ON admin_audit_events WHEN NEW.event_type='admin_entry_restored' AND NEW.result='success' BEGIN SELECT RAISE(ABORT,'simulated audit failure'); END;`);
  const before=db.prepare("SELECT payload,version FROM diary WHERE id='couple-lab'").get();
  await assert.rejects(commit(current));
  assert.deepEqual(db.prepare("SELECT payload,version FROM diary WHERE id='couple-lab'").get(),before);
  assert.equal(db.prepare('SELECT count(*) AS n FROM admin_restore_receipts').get().n,0);
  assert.equal(db.prepare("SELECT count(*) AS n FROM admin_audit_events WHERE event_type='restore.commit' AND result='failure'").get().n,2);
});

test('trash preview expires and restoration preserves the original owner and tombstone',async t=>{
  const {serveAdminRestore}=await feature('restore');
  const {serveAdminHistory}=await feature('history');
  const {executeCommand}=await import('../src/commands/execute.mjs');
  const {db,request,now}=fixture(t);
  const device={role:'ping',deviceId:'phone',datasetEpoch:'epoch'};
  executeCommand(db,device,{operationId:'delete-entry-b',deviceId:'phone',datasetEpoch:'epoch',expectedRevision:1,payload:{entryId:'entry-b'}},'DELETE','/api/v1/entries/entry-b',at,()=>false);
  const detail=await request(serveAdminHistory,'/api/admin/v1/history/entry/entry-b');
  assert.equal(detail.data.record.state,'deleted');
  assert.equal(detail.data.current,null);
  assert.deepEqual(detail.data.restoreModes,['trash']);
  const preview=()=>request(serveAdminRestore,'/api/admin/v1/restores/preview',{body:{entryId:'entry-b',mode:'trash'}});
  const commit=({data:{proof,operationId}})=>request(serveAdminRestore,'/api/admin/v1/restores/commit',{body:{proof,operationId,confirm:true,reason:'恢复回收站日记'}});
  const stale=await preview();
  assert.equal(stale.data.before.deleted,true);
  assert.equal(stale.data.after.content.text,'成员二正文');
  now.value=stale.data.expiresAt;
  await assert.rejects(commit(stale),{code:'RESTORE_PREVIEW_EXPIRED'});
  const result=await commit(await preview());
  assert.equal(result.data.owner,'ping');
  assert.equal(result.data.revision,3);
  assert.equal(db.prepare("SELECT restored_revision FROM tombstones WHERE entity_id='entry-b'").get().restored_revision,3);
  const restored=await request(serveAdminHistory,'/api/admin/v1/history/entry/entry-b');
  assert.equal(restored.data.record.state,'active');
  assert.equal(restored.data.current.content.text,'成员二正文');
});

test('legacy history remains readable when restoring it would downgrade an active v2 entry',async t=>{
  const {serveAdminHistory}=await feature('history');
  const {serveAdminRestore}=await feature('restore');
  const {db,request}=fixture(t);
  db.prepare("UPDATE entity_history SET snapshot_json=? WHERE history_id='version-a'").run(JSON.stringify({entry:{id:'entry-a',owner_role:'peng',date:'2026-11-09',text:'旧格式正文'},links:[],deleted:false}));
  const detail=await request(serveAdminHistory,'/api/admin/v1/history/entry/entry-a');
  assert.equal(detail.data.versions[0].restorable,false);
  assert.equal(detail.data.versions[0].restoreBlockedReason,'HISTORY_FORMAT_CONFLICT');
  assert.deepEqual(detail.data.restoreModes,[]);
  const saved=await request(serveAdminHistory,'/api/admin/v1/history/entry/entry-a/versions/version-a');
  assert.equal(saved.data.version.content.text,'旧格式正文');
  assert.equal(saved.data.version.restoreBlockedReason,'HISTORY_FORMAT_CONFLICT');
  await assert.rejects(request(serveAdminRestore,'/api/admin/v1/restores/preview',{body:{entryId:'entry-a',mode:'version',versionId:'version-a'}}),{code:'HISTORY_FORMAT_CONFLICT'});
});
