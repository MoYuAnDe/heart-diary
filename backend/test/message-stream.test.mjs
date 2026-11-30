import assert from 'node:assert/strict';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import {DatabaseSync} from 'node:sqlite';
import test from 'node:test';
import {authenticate} from '../src/auth/sessions.mjs';
import {hash} from '../src/auth/devices.mjs';
import {migrateMessageDelivery} from '../src/db/migrations/021-message-delivery.mjs';
import {executeCommentCommand} from '../src/features/comments.mjs';
import {messagePage, messageReadState, serveMessageStream} from '../src/features/message-stream.mjs';
import {executeNoteCommand} from '../src/features/notes.mjs';
import {executeNotificationCommand, notificationTarget} from '../src/features/notifications.mjs';

const schema=fs.readFileSync(new URL('../src/backup/schemas/m1.sql',import.meta.url),'utf8');
const example=JSON.parse(fs.readFileSync(new URL('../../protocol/fixtures/location-message/message-events.json',import.meta.url),'utf8'));
function add(db,id,{recipient='ping',actor='peng',type='small_note_created',read=null}={}){
 db.prepare('INSERT INTO notifications VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)')
  .run(id,'event-'+id,recipient,actor,type,'small_note','target-'+id,null,'synthetic private body',1,read,'{}',1,null);
}

test('notification delivery survives restart, indexes revision changes at the same timestamp, and preserves unread state',()=>{
 const dir=fs.mkdtempSync(path.join(os.tmpdir(),'message-stream-'));
 const file=path.join(dir,'messages.sqlite');
 let db=new DatabaseSync(file);
 try{
  db.exec(schema);
  add(db,'history');
  migrateMessageDelivery(db);
  const baseline=messagePage(db,'ping',null);
  assert.deepEqual(baseline.data,{});
  assert.equal(baseline.event,'cursor');
  add(db,'other-role',{recipient:'peng',actor:'ping'});
  add(db,'own',{actor:'ping'});
  add(db,'unknown',{type:'test_unknown'});
  add(db,'first',{type:'question_answered'});
  add(db,'already-read',{read:2});
  db.exec('BEGIN');
  add(db,'rolled-back');
  db.exec('ROLLBACK');
  const first=messagePage(db,'ping',baseline.id);
  assert.equal(first.event,'messages');
  assert.deepEqual(first.data,example.deliveries[0].data);
  assert.equal(messagePage(db,'ping',first.id),null);
  db.prepare("UPDATE notifications SET type='question_unlocked',revision=2 WHERE id='first'").run();
  db.close();
  db=new DatabaseSync(file);
  migrateMessageDelivery(db);
  const revision=messagePage(db,'ping',first.id);
  assert.deepEqual(revision.data,example.deliveries[1].data);
  assert.deepEqual({...db.prepare("SELECT created_at,read_at FROM notifications WHERE id='first'").get()},{created_at:1,read_at:null});
  db.prepare("UPDATE notifications SET read_at=5 WHERE id='first'").run();
  assert.equal(messagePage(db,'ping',revision.id),null);
  assert.equal(messagePage(db,'peng',revision.id).event,'cursor');
 }finally{db.close();fs.rmSync(dir,{recursive:true,force:true});}
});

test('batch pages advance across filtered entries and retrying the same cursor is deterministic',()=>{
 const db=new DatabaseSync(':memory:');
 try{
  db.exec(schema);
  migrateMessageDelivery(db);
  const baseline=messagePage(db,'ping',null);
  for(let n=0;n<60;n++)add(db,'incoming-'+n);
  db.prepare("UPDATE notifications SET read_at=3 WHERE id='incoming-1'").run();
  db.prepare("DELETE FROM notifications WHERE id='incoming-2'").run();
  const seen=[];
  let cursor=baseline.id,more=true,batches=0;
  while(more){
   const page=messagePage(db,'ping',cursor);
   assert.ok(page.data.items.length<58);
   assert.deepEqual(messagePage(db,'ping',cursor),page);
   assert.notEqual(page.id,cursor);
   seen.push(...page.data.items.map(it=>it.id));
   cursor=page.id;more=page.data.more;
   assert.ok(++batches<=4);
  }
  assert.deepEqual(seen,Array.from({length:60},(_,n)=>'incoming-'+n).filter(id=>!['incoming-1','incoming-2'].includes(id)));
  assert.equal(messagePage(db,'ping',cursor),null);
 }finally{db.close();}
});

test('business sends advance the message stream for each note and current comment revision',()=>{
 const sqlite=new DatabaseSync(':memory:');
 const db={
  prepare:sql=>sqlite.prepare(sql),
  exec:sql=>sqlite.exec(sql),
  transaction:fn=>({immediate(){
   sqlite.exec('BEGIN IMMEDIATE');
   try{const result=fn();sqlite.exec('COMMIT');return result;}
   catch(error){sqlite.exec('ROLLBACK');throw error;}
  }}),
 };
 try{
  db.exec(fs.readFileSync(new URL('../src/db/schema.sql',import.meta.url),'utf8'));
  db.prepare('INSERT INTO diary VALUES (?,?,0)').run('couple-lab','{"entries":[{"id":"synthetic-entry","owner_role":"peng"}]}');
  migrateMessageDelivery(db);
  const sender={role:'peng',deviceId:'synthetic-sender',datasetEpoch:'synthetic-epoch'};
  const receiver={...sender,role:'ping',deviceId:'synthetic-receiver'};
  const now=Date.parse('2026-01-01T04:00:00Z');
  const fixtureId=i=>'12345678-1234-4234-8234-'+String(i).padStart(12,'0');
  const envelope=(deviceId,operationId,payload)=>({deviceId,operationId,payload,datasetEpoch:sender.datasetEpoch,expectedRevision:null});
  const sendNote=i=>{
   const id='note:peng:'+fixtureId(i);
   return executeNoteCommand(db,sender,envelope(sender.deviceId,'note-'+i,{
    noteId:id,content:'same synthetic text',businessDate:'2026-01-01',stickerId:null,
   }),'PUT',id,now+i);
  };
  const sendComment=i=>executeCommentCommand(db,sender,envelope(sender.deviceId,'comment-'+i,{
   entryId:'synthetic-entry',commentId:fixtureId(i),content:'same synthetic text',stickerId:null,moodOptionId:null,
  }),'POST','synthetic-entry',now+i);
  const projectRef=db.prepare('SELECT id,revision FROM notifications WHERE recipient_role=? AND entity_id=?');
  const refFor=id=>({...projectRef.get(receiver.role,id)});
  let cursor=messagePage(db,receiver.role,null).id;
  const next=()=>{
   const page=messagePage(db,receiver.role,cursor);
   cursor=page.id;
   assert.equal(page.data.more,false);
   return page.data.items;
  };
  for(let i=1;i<=5;i++){
   const note=sendNote(i);
   assert.deepEqual(next(),[refFor(note.result.id)]);
  }
  assert.equal(sendNote(5).replayed,true);
  assert.equal(messagePage(db,receiver.role,cursor),null);
  const burst=Array.from({length:10},(_,i)=>refFor(sendNote(i+6).result.id));
  assert.deepEqual(next(),burst);
  assert.equal(db.prepare('SELECT count(*) n FROM small_notes').get().n,15);
  assert.deepEqual(notificationTarget(db,receiver,burst.at(-1).id),{kind:'small_note',noteId:'note:peng:'+fixtureId(15)});

  const group=refFor(sendComment(16).result.id);
  assert.deepEqual(next(),[{id:group.id,revision:1}]);
  sendComment(17);
  assert.deepEqual(next(),[{id:group.id,revision:2}]);
  sendComment(18);
  const interleaved=refFor(sendNote(19).result.id);
  sendComment(20);
  assert.deepEqual(next(),[interleaved,{id:group.id,revision:4}]);
  assert.deepEqual(notificationTarget(db,receiver,group.id),{kind:'entry',entryId:'synthetic-entry',commentId:fixtureId(20)});
  assert.equal(db.prepare('SELECT count(*) n FROM notifications WHERE read_at IS NOT NULL').get().n,0);
  assert.equal(db.prepare('SELECT count(*) n FROM read_receipts').get().n,0);
  executeNotificationCommand(db,receiver,envelope(receiver.deviceId,'read',{
   notifications:[{id:group.id,revision:4}],
  }),'/api/v2/notifications/read',now+21);
  assert.equal(messagePage(db,receiver.role,cursor),null);
  const directlyOpened=sendNote(22).result;
  const delivered=refFor(directlyOpened.id);
  const read=executeNotificationCommand(db,receiver,envelope(receiver.deviceId,'direct-visible-read',{
   items:[{contentType:'small_note',contentId:directlyOpened.id,contentRevision:directlyOpened.revision}],notifications:[],
  }),'/api/v2/read-receipts',now+23);
  assert.deepEqual(read.result.notificationReads.map(({id,revision})=>({id,revision})),[delivered]);
  const stillUnread=refFor(sendNote(24).result.id);
  assert.deepEqual(messageReadState(db,receiver,{refs:[delivered,stillUnread]}),{cleared:[delivered]});
  const unread=messageReadState(db,receiver,{refs:[]}).unread;
  assert.ok(unread.some(ref=>ref.id===stillUnread.id));
  assert.ok(unread.every(ref=>ref.id!==delivered.id));
  assert.throws(()=>messageReadState(db,{role:'admin'},{refs:[delivered]}),{code:'FORBIDDEN'});
 }finally{sqlite.close();}
});

test('SSE uses the authenticated role and terminates a revoked session before writing new events',async()=>{
 const db=new DatabaseSync(':memory:');
 db.exec(schema);
 db.exec('CREATE TABLE auth_device_activity(device_id TEXT PRIMARY KEY,last_active_at INTEGER)');
 db.exec("CREATE TABLE auth_installations(current_device_id TEXT, state TEXT); INSERT INTO auth_installations VALUES ('device','bound')");
 migrateMessageDelivery(db);
 const publication={datasetEpoch:'epoch',authGeneration:'auth',schemaVersion:22};
 const token='a'.repeat(64);
 db.prepare('INSERT INTO devices(device_id,role,credential_hash,status,created_at) VALUES (?,?,?,?,?)').run('device','ping','cred','active',0);
 db.prepare('INSERT INTO device_sessions VALUES (?,?,?,?,?,?,?,?,?)').run('session','ping','device',hash(token),1,'epoch','auth',null,Date.now()+30_000);
 const server=http.createServer((req,res)=>{
  const recheck=()=>authenticate(db,req,publication,Date.now(),{touchActivity:false});
  try{serveMessageStream({db,ctx:recheck(),req,res,url:new URL(req.url,'http://localhost'),recheck});}
  catch(error){res.writeHead(error.status??500).end();}
 });
 await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
 const endpoint='http://127.0.0.1:'+server.address().port+'/api/v2/message-events';
 const headers={Authorization:'Bearer '+token};
 try{
  assert.equal((await fetch(endpoint)).status,401);
  assert.equal((await fetch(endpoint+'?cursor=1',{headers})).status,400);
  assert.equal((await fetch(endpoint,{headers:{...headers,'Last-Event-ID':'invalid'}})).status,400);
  const live=await fetch(endpoint,{headers,signal:AbortSignal.timeout(10_000)});
  assert.equal(live.status,200);
  assert.equal(live.headers.get('content-type'),'text/event-stream; charset=utf-8');
  const reader=live.body.getReader();
  const decoder=new TextDecoder();
  let buffered='';
  const next=async()=>{
   while(!buffered.includes('\n\n')){
    const chunk=await reader.read();
    if(chunk.done)return null;
    buffered+=decoder.decode(chunk.value,{stream:true});
   }
   const frame=buffered.slice(0,buffered.indexOf('\n\n'));
   buffered=buffered.slice(frame.length+2);
   return frame;
  };
  const baseline=await next();
  assert.match(baseline,/event: cursor/);
  add(db,'new');
  add(db,'private-other-role',{recipient:'peng',actor:'ping'});
  const frame=await next();
  assert.match(frame,/"id":"new","revision":1/);
  assert.doesNotMatch(frame,/private-other-role|synthetic private body|target-new/);
  const cursor=/^id: (.+)$/m.exec(baseline)[1];
  const missed=await fetch(endpoint+'?once=1',{headers:{...headers,'Last-Event-ID':cursor},signal:AbortSignal.timeout(3_000)});
  assert.equal(missed.status,200);
  const batch=await missed.text();
  assert.match(batch,/"id":"new","revision":1/);
  assert.doesNotMatch(batch,/private-other-role/);
  const nextCursor=/^id: (.+)$/m.exec(batch)[1];
  const repeated=await fetch(endpoint+'?once=1',{headers:{...headers,'Last-Event-ID':nextCursor},signal:AbortSignal.timeout(3_000)});
  assert.doesNotMatch(await repeated.text(),/event: messages/);
  assert.equal(db.prepare('SELECT count(*) n FROM auth_device_activity').get().n,0);
  db.prepare("UPDATE device_sessions SET revoked_at=1 WHERE session_id='session'").run();
  add(db,'after-revoke');
  assert.equal(await next(),null);
 }finally{
  server.closeAllConnections();
  await new Promise(resolve=>server.close(resolve));
  db.close();
 }
});
