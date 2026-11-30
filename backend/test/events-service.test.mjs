import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import Database from 'better-sqlite3';
import {executeEventCommand,readEvent,readEvents} from '../src/features/events.mjs';

const now=Date.parse('2026-11-09T15:59:00Z');
const actor=role=>({role,deviceId:`device-${role}`,datasetEpoch:'epoch1038'});
const put=(id,meeting)=>({eventId:id,title:meeting?'合成见面':'合成纪念日',date:meeting?'2026-11-11':'2026-11-01',annual:false,meeting});
const command=(ctx,payload,expectedRevision,operationId)=>({operationId,deviceId:ctx.deviceId,datasetEpoch:ctx.datasetEpoch,expectedRevision,payload});

function fixture(){
 const db=new Database(':memory:');
 db.exec(fs.readFileSync(new URL('../src/db/schema.sql',import.meta.url),'utf8'));
 return db;
}

test('both partners can create each type and edit or safely delete the other partner’s records',()=>{
 const db=fixture();try{
  for(const [owner,partner] of [['peng','ping'],['ping','peng']]){
   const creator=actor(owner),editor=actor(partner);
   for(const meeting of [true,false]){
    const id=`${owner}-${meeting?'meeting':'anniversary'}`,payload=put(id,meeting);
    assert.equal(executeEventCommand(db,creator,command(creator,payload,null,`new-${id}`),'PUT',id,now).result.revision,1);
    assert.equal(readEvent(db,id,now).title,payload.title);
    assert.ok(readEvents(db,now).events.some(row=>row.id===id));
    const title=`${payload.title} · 已修改`;
    assert.equal(executeEventCommand(db,editor,command(editor,{...payload,title},1,`edit-${id}`),'PUT',id,now).result.revision,2);
    assert.equal(readEvent(db,id,now).title,title);
    assert.throws(()=>executeEventCommand(db,editor,command(editor,{eventId:id},1,`stale-${id}`),'DELETE',id,now),{status:409,code:'REVISION_CONFLICT'});
    const deletion=command(editor,{eventId:id},2,`remove-${id}`);
    assert.equal(executeEventCommand(db,editor,deletion,'DELETE',id,now).result.revision,3);
    assert.equal(executeEventCommand(db,editor,deletion,'DELETE',id,now).replayed,true);
    assert.equal(readEvent(db,id,now).deletedAt,now);
    assert.equal(readEvent(db,id,now).date,payload.date);
    assert.equal(readEvents(db,now).events.some(row=>row.id===id),false);
   }
  }
 }finally{db.close()}
});

test('past anniversary and future meeting use Shanghai dates across 23:59 to 00:01 without changing original dates',()=>{
 const db=fixture();try{
  const ctx=actor('peng');
  for(const [id,meeting] of [['anniversary',false],['meeting',true]])executeEventCommand(db,ctx,command(ctx,put(id,meeting),null,`new-${id}`),'PUT',id,now);
  const stored=()=>db.prepare('SELECT * FROM events ORDER BY id').all();
  const original=stored();
  for(const [instant,today,elapsed,remaining] of [[now,'2026-11-09',8,2],[Date.parse('2026-11-09T16:01:00Z'),'2026-11-10',9,1]]){
   const view=readEvents(db,instant);
   assert.equal(view.today,today);
   const anniversary=view.events.find(row=>row.id==='anniversary'),meeting=view.events.find(row=>row.id==='meeting');
   assert.deepEqual([anniversary.date,anniversary.display.phase,anniversary.display.days],['2026-11-01','past',elapsed]);
   assert.deepEqual([meeting.date,meeting.display.phase,meeting.display.days],['2026-11-11','upcoming',remaining]);
   assert.deepEqual(readEvent(db,'meeting',instant),meeting);
  }
  assert.deepEqual(stored(),original);
 }finally{db.close()}
});
