import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import Database from 'better-sqlite3';
import {executeCommand} from '../src/commands/execute.mjs';
import {requestHash} from '../src/commands/canonical.mjs';
import {readEntries} from '../src/entries/queries.mjs';
import {readHistory} from '../src/history/service.mjs';
import {listTrash} from '../src/trash/service.mjs';

const now=Date.parse('2026-11-09T03:00:00Z');
const actor=role=>({role,deviceId:`device-${role}`,datasetEpoch:'epoch1038'});
const command=(ctx,id,revision,operationId)=>({operationId,deviceId:ctx.deviceId,datasetEpoch:ctx.datasetEpoch,expectedRevision:revision,payload:{entryId:id}});
const route=id=>`/api/v1/entries/${id}`;
const execute=(db,ctx,body,method,path)=>executeCommand(db,ctx,body,method,path,now,()=>false);

function fixture(){
 const db=new Database(':memory:');
 db.exec(fs.readFileSync(new URL('../src/db/schema.sql',import.meta.url),'utf8'));
 db.pragma('foreign_keys=ON');
 db.prepare('INSERT INTO dataset_meta VALUES (?,16)').run('synthetic1038-root');
 db.prepare('INSERT INTO diary VALUES (?,?,0)').run('couple-lab',JSON.stringify({entries:[]}));
 for(const role of ['peng','ping']){
  const ctx=actor(role),id=`entry-${role}`,body=command(ctx,id,null,`create-${role}`);
  execute(db,ctx,{apiVersion:2,...body,payload:{...body.payload,date:'2026-11-09',time:null,text:`Synthetic ${role}`,why:'',mood:null,moodOptionId:null,stickerId:null,favorite:false,memorial:false,photos:[],expectedOrderRevision:0}},'PUT',`/api/v2/entries/${id}`);
 }
 return db;
}

test('only the stored diary owner can move it to trash; rejected commands leave the database unchanged',()=>{
 const db=fixture();try{
  const snapshot=()=>JSON.stringify(db.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name").all().map(({name})=>[name,db.prepare('SELECT * FROM '+name).all()]));
  const original=snapshot();
  for(const [role,owner] of [['peng','ping'],['ping','peng'],['admin','peng'],['admin','ping']]){
   const ctx=actor(role),id=`entry-${owner}`,body=command(ctx,id,1,`denied-${role}-${owner}`);
   assert.throws(()=>execute(db,ctx,body,'DELETE',route(id)),{status:403,code:'FORBIDDEN'});
   assert.equal(snapshot(),original);
  }
  for(const role of ['peng','ping']){
   const ctx=actor(role),id=`entry-${role}`,body=command(ctx,id,1,`remove-${role}`),before=readEntries(db).find(e=>e.id===id);
   const result=execute(db,ctx,body,'DELETE',route(id));
   assert.deepEqual(result,{status:200,result:{id,revision:2,deleted:true},replayed:false});
   assert.deepEqual(execute(db,ctx,body,'DELETE',route(id)),{...result,replayed:true});
   assert.equal(readEntries(db).some(e=>e.id===id),false);
   assert.deepEqual(listTrash(db,ctx).map(e=>[e.id,e.owner_role,e.actor_role]),[[id,role,role]]);
   assert.equal(listTrash(db,actor(role==='peng'?'ping':'peng')).some(e=>e.id===id),false);
   const history=readHistory(db,ctx,id);
   assert.equal(history.length,1);
   assert.equal(history[0].actorRole,role);
   assert.deepEqual(history[0].snapshot.entry,before);
   assert.equal(db.prepare('SELECT event_type FROM change_log WHERE operation_id=?').get(body.operationId).event_type,'DELETE');
  }
 }finally{db.close()}
});

test('old committed admin receipt can replay without moving a restored entry again',()=>{
 const db=fixture();try{
  const owner=actor('peng'),admin=actor('admin'),id='entry-peng';
  const committed=execute(db,owner,command(owner,id,1,'remove-peng'),'DELETE',route(id));
  const legacy=command(admin,id,1,'legacy-admin-delete');
  db.prepare('INSERT INTO operation_receipts VALUES (?,?,?,?,?,?,?,?,?,?,?)').run(admin.role,admin.deviceId,admin.datasetEpoch,legacy.operationId,requestHash('DELETE',route(id),legacy),200,JSON.stringify(committed.result),'entry',id,2,now);
  const restored=execute(db,admin,command(admin,id,2,'admin-restore'),'POST',route(id)+'/restore');
  assert.equal(restored.result.revision,3);
  assert.deepEqual(execute(db,admin,legacy,'DELETE',route(id)),{...committed,replayed:true});
  assert.throws(()=>execute(db,admin,{...legacy,expectedRevision:3},'DELETE',route(id)),{status:409,code:'IDEMPOTENCY_MISMATCH'});
  assert.throws(()=>execute(db,admin,command(admin,id,3,'new-admin-delete'),'DELETE',route(id)),{status:403,code:'FORBIDDEN'});
  assert.equal(readEntries(db).find(e=>e.id===id).text,'Synthetic peng');
  assert.equal(listTrash(db,owner).length,0);
 }finally{db.close()}
});
