import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {DatabaseSync} from 'node:sqlite';
import test from 'node:test';
import {executeAlbumCommentCommand,readAlbumComments} from '../src/features/album-comments.mjs';
import {adminConsoleDDL} from '../src/db/migrations/019-admin-console.mjs';
import {albumCommentsDDL} from '../src/db/migrations/017-album-comments.mjs';
import {migrateAlbumCommentDeletions} from '../src/db/migrations/020-album-comment-deletions.mjs';
import {adminRequestMeta, readAdminDeletions, readAdminEvents, recordAdminEvent, serveAdminDeletionDetails} from '../src/admin/audit.mjs';
import {validateSchema} from '../src/protocol/contracts.mjs';

const now = Date.parse('2026-11-11T02:00:00Z');
const publication = {schemaVersion:20,datasetEpoch:'synthetic-epoch'};

function database(t) {
  const db = new DatabaseSync(':memory:');
  t.after(() => db.close());
  db.exec(readFileSync(new URL('../src/db/schema.sql', import.meta.url), 'utf8') + albumCommentsDDL + adminConsoleDDL);
  db.transaction = run => ({immediate(){
    db.exec('BEGIN IMMEDIATE');
    try{const result=run();db.exec('COMMIT');return result;}
    catch(error){db.exec('ROLLBACK');throw error;}
  }});
  return db;
}

test('admin audit derives its request ID, ignores forwarded IP and filters a bounded page', t => {
  const db = database(t);
  const meta = adminRequestMeta({headers:{'x-request-id':'fake','x-forwarded-for':'203.0.113.88',
    'user-agent':'test\n' + 'x'.repeat(400)},socket:{remoteAddress:'127.0.0.1'}});
  assert.notEqual(meta.requestId,'fake');
  assert.equal(meta.sourceIp,null);
  assert.ok(meta.userAgent.length <= 256);
  assert.ok(!meta.userAgent.includes('\n'));
  recordAdminEvent(db,publication,meta,{eventType:'device_bound',actor:'admin',owner:'peng',deviceId:'device-a',
    installationId:'install-a',result:'success',after:{state:'bound',password:'forbidden',token:'forbidden'}},now);
  recordAdminEvent(db,publication,meta,{eventType:'app_login',actor:'ping',result:'failure',reasonCode:'INVALID_LOGIN'},now+1);
  const all = readAdminEvents(db,new URLSearchParams('limit=1'));
  assert.equal(all.hasMore,true);
  assert.equal(all.events[0].eventType,'app_login');
  const filtered = readAdminEvents(db,new URLSearchParams('role=peng&deviceId=device-a&result=success&from=2026-11-11'));
  assert.equal(filtered.hasMore,false);
  assert.equal(filtered.events[0].requestId,meta.requestId);
  assert.deepEqual(filtered.events[0].after,{state:'bound'});
  assert.equal(readAdminEvents(db,new URLSearchParams(),{installationId:'install-a'}).events.length,1);
  assert.throws(() => readAdminEvents(db,new URLSearchParams('limit=999')), {code:'INVALID_QUERY'});
});

test('photo comment audit retains the exact final revision once and protects it after parent deletion',t=>{
  const db=database(t);
  const upgraded={...publication,schemaVersion:21};
  db.prepare('INSERT INTO dataset_meta VALUES (?,?)').run('fixture',21);
  migrateAlbumCommentDeletions(db);
  const photoId='album-fixture',assetId='asset-fixture';
  db.prepare('INSERT INTO media_assets VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)')
    .run(assetId,'peng','originals/asset-fixture/synthetic',1,'hash','image/jpeg',1,1,'upload','hash',1,'verified',now);
  db.prepare('INSERT INTO album_photos VALUES (?,?,?,?,?,?,?)')
    .run(photoId,assetId,JSON.stringify({id:photoId,assetId,uploaderRole:'peng',caption:'合成照片说明'}),'{}',1,null,now);
  const ids=['11111111-1111-1111-1111-111111111111','22222222-2222-2222-2222-222222222222'];
  const body='已经编辑的合成照片留言\n'+ '保留的完整内容'.repeat(16);
  const ctx=role=>({role,deviceId:role+'-device',datasetEpoch:upgraded.datasetEpoch,
    adminAudit:{publication:upgraded,meta:{requestId:'request-'+role}}});
  const command=(role,method,id,expectedRevision,payload,stamp,abort)=>{
    const actor=ctx(role);
    const input={operationId:role+'-'+method,deviceId:actor.deviceId,datasetEpoch:actor.datasetEpoch,expectedRevision,payload};
    return executeAlbumCommentCommand(db,actor,input,method,photoId,id,stamp,abort);
  };
  const remove={confirm:'这个操作无法撤销。'};
  for(const [i,role] of ['peng','ping'].entries()){
    const id=ids[i];
    command(role,'POST',null,null,{commentId:id,content:'合成旧修订'},now+i);
    command(role,'PATCH',id,1,{content:body+i},now+2+i);
    assert.throws(()=>command(role,'DELETE',id,2,remove,now+10+i,()=>true),{code:'TRANSACTION_ABORTED'});
    assert.equal(readAlbumComments(db,ctx(role),photoId,id).content,body+i);
    assert.equal(readAdminDeletions(db,new URLSearchParams('type=album_comment')).events.length,i);
    assert.equal(command(role,'DELETE',id,2,remove,now+10+i).replayed,false);
    assert.equal(command(role,'DELETE',id,2,remove,now+11+i).replayed,true);
  }
  const {events}=readAdminDeletions(db,new URLSearchParams('type=album_comment'));
  assert.deepEqual(events.map(row=>row.targetId),[ids[1],ids[0]]);
  assert.equal(events[0].summary,[...body].slice(0,80).join(''));
  assert.equal(JSON.stringify(events).includes(body),false);
  assert.equal(readAlbumComments(db,ctx('peng'),photoId).comments.length,0);
  assert.equal(readAlbumComments(db,ctx('ping'),photoId,ids[0]).content,null);
  assert.equal(readAdminEvents(db,new URLSearchParams()).events.some(e=>JSON.stringify(e).includes(body)),false);

  const admin={role:'admin',adminId:'admin'};
  const read=(event,actor=admin)=>{
    let response;
    const url=new URL('/api/admin/v1/deletions/photo-comments/'+encodeURIComponent(event.eventId),'https://synthetic.test');
    const context={db,publication:upgraded,meta:{requestId:'audit-detail'},url,req:{method:'GET'},res:{},
      send(_res,status,data){response={status,data};},now:()=>now+100};
    assert.equal(serveAdminDeletionDetails(context,actor),true);
    return response;
  };
  db.prepare('UPDATE album_photos SET deleted_at=? WHERE id=?').run(now+20,photoId);
  assert.throws(()=>read(events[0],ctx('ping')),{code:'FORBIDDEN'});
  const detail=read(events[0]).data;
  const contract=JSON.parse(readFileSync(new URL('../../protocol/contracts/admin/deletion-audit.schema.json',import.meta.url)));
  assert.equal(validateSchema(contract.$defs.photoCommentDetail,detail,contract),true);
  assert.equal(detail.snapshot.content,body+1);
  assert.equal(detail.snapshot.revision,2);
  assert.equal(detail.snapshot.createdAt,new Date(now+1).toISOString());
  assert.equal(detail.parentPhoto.id,photoId);
  assert.equal(detail.parentPhoto.previewUrl,null);
  assert.equal(detail.event.owner,'ping');
  assert.equal(detail.event.actor,'ping');
  assert.equal(detail.event.operationId,'ping-DELETE');
  assert.equal(detail.event.serverTimestamp,new Date(now+11).toISOString());
  assert.equal(readAdminEvents(db,new URLSearchParams('eventType=history.photo_comment_deletion')).events.length,1);

  const legacy='33333333-3333-3333-3333-333333333333';
  db.prepare('INSERT INTO album_comments VALUES (?,?,?,?,?,?,?,?)').run(legacy,photoId,'peng',null,0,0,2,0);
  const marker=readAdminDeletions(db,new URLSearchParams('type=album_comment')).events.find(e=>e.targetId===legacy);
  assert.equal(marker.serverTimestamp,null);
  const old=read(marker).data;
  assert.equal(validateSchema(contract.$defs.photoCommentDetail,old,contract),true);
  assert.equal(old.snapshot,null);
  assert.equal(old.event.actor,null);
  assert.equal(old.originalCreatedAt,null);
  assert.equal(db.prepare('SELECT count(*) AS total FROM read_receipts').get().total,0);
});

test('deletion pagination remains ordered through three pages when a later event arrives',t=>{
  const db=database(t);
  const meta={requestId:'synthetic-request'};
  function record(id,stamp,revision){
    recordAdminEvent(db,publication,meta,{eventType:'album_comment_deleted',actor:'peng',owner:'peng',result:'success',
      targetType:'album_comment',targetId:id,after:{revision,state:'deleted'}},stamp);
  }
  for(const [i,stamp] of [now,now+10,now+10,now+2,0,now-1].entries())record('comment-'+i,stamp,i+2);
  let cursor=null;
  const order=[];
  for(let index=0;index<3;index++){
    const page=readAdminDeletions(db,new URLSearchParams({limit:'2',...(cursor?{cursor}:{})}));
    order.push(...page.events.map(event=>event.targetId));
    if(index===0)record('newer-insert',now+20,10);
    cursor=page.nextCursor;
  }
  assert.deepEqual(order,['comment-2','comment-1','comment-3','comment-0','comment-5','comment-4']);
  assert.equal(cursor,null);
});

test('deletion audit merges truthful legacy markers without attributing purge to the soft-delete actor',t => {
  const db = database(t);
  db.prepare("INSERT INTO entity_versions VALUES ('couple-lab','entry_purge','purged',3,?)").run(now+100);
  db.prepare("INSERT INTO tombstones VALUES ('couple-lab','entry_purge','purged','ping',2,?,'ping',NULL)").run(now);
  db.prepare("INSERT INTO change_log(entity_type,entity_id,revision,operation_id,event_type,at) VALUES ('entry','purged',2,'delete-old','DELETE',?)").run(now);
  db.prepare("INSERT INTO operation_receipts VALUES ('ping','device-ping','synthetic-epoch','delete-old','hash',200,'{}','entry','purged',2,?)").run(now);
  db.prepare("INSERT INTO operation_receipts VALUES ('admin','device-admin','synthetic-epoch','delete-old','hash',200,'{}','entry','different-entry',2,?)").run(now);
  db.prepare("INSERT INTO tombstones VALUES ('couple-lab','entry','restored','peng',2,?,'peng',3)").run(now);
  db.prepare("INSERT INTO tombstones VALUES ('couple-lab','entry','new','peng',2,?,'peng',NULL)").run(now);
  const meta = {requestId:'synthetic-request',sourceIp:null,userAgent:null};
  recordAdminEvent(db,publication,meta,{eventType:'entry_deleted',actor:'peng',owner:'peng',targetType:'entry',
    targetId:'new',result:'success',operationId:'delete-new',after:{revision:2,state:'deleted'}},now);
  const {events,historyGap} = readAdminDeletions(db,new URLSearchParams());
  assert.ok(historyGap);
  assert.equal(events.filter(event => event.targetId==='new').length,1);
  const purge = events.find(event => event.targetId==='purged'&&event.state==='purged');
  assert.equal(purge.actor,null);
  assert.equal(purge.owner,'ping');
  assert.equal(purge.serverTimestamp,new Date(now+100).toISOString());
  assert.equal(purge.recoverable,false);
  const prior = events.find(event => event.targetId==='purged'&&event.eventType==='entry_deleted');
  assert.equal(prior.operationId,'delete-old');
  assert.equal(prior.deviceId,'device-ping');
  const restored = events.find(event => event.targetId==='restored');
  assert.equal(restored.state,'restored');
  assert.equal(restored.restoredAt,null);
  assert.equal(restored.restoredBy,null);
});
