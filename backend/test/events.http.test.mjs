import test from 'node:test';import assert from 'node:assert/strict';
import {startBusiness,publication,uid,evidence} from './support/business-lab.mjs';
test('shared event HTTP: CRUD, CAS, frozen replay after restart, tombstone and rollback',async()=>{
 assert.equal(publication.schemaVersion,5);const l=await startBusiness({managed:true});try{
 const p=await l.login('peng'),q=await l.login('ping'),a=await l.login('admin');const call=(s,m,path,b)=>l.request(m,path,b,s);const id=uid('event'),path='/api/v2/events/'+id,payload={eventId:id,title:'未来见面',date:'2099-12-30',annual:false,meeting:true,endDate:'2100-01-02'},create=l.command(p,payload);
 assert.equal((await l.request('GET','/api/v2/events')).status,401);const original=(await call(p,'GET','/api/v2/entries')).data;
 assert.equal((await call(p,'PUT',path,create)).status,200);assert.equal((await call(q,'GET',path)).data.revision,1);
 assert.equal((await call(p,'PUT',path,create)).data.replayed,true);assert.equal((await call(p,'PUT',path,{...create,payload:{...payload,title:'不同'}})).data.code,'IDEMPOTENCY_MISMATCH');
 assert.equal((await call(p,'PUT',path,{...create,deviceId:'wrong'})).status,403);assert.equal((await call(p,'PUT',path,{...create,datasetEpoch:'old'})).status,409);
 const update=l.command(q,{eventId:id,title:'双方共享',date:'2099-12-30',annual:false},1);assert.equal((await call(q,'PUT',path,update)).status,200);assert.equal((await call(p,'GET',path)).data.endDate,'2100-01-02');
 assert.equal((await call(p,'DELETE',path,l.command(p,{eventId:id},1))).data.code,'REVISION_CONFLICT');
 const clear=l.command(a,{...payload,title:'清除结束',endDate:''},2);assert.equal((await call(a,'PUT',path,clear)).status,200);assert.equal((await call(q,'GET',path)).data.endDate,'');
 const before=(await call(p,'GET',path)).data,rollback=l.command(p,{...payload,title:'回滚'},3);await l.control('failTransaction');assert.equal((await call(p,'PUT',path,rollback)).status,503);assert.deepEqual((await call(p,'GET',path)).data,before);assert.equal((await call(p,'GET','/api/v1/operations/'+rollback.operationId)).status,404);
 const frozen=l.command(p,{...payload,title:'响应丢失'},3);await l.pauseAt('response.held');const hit=l.waitFor('response.held');const lost=call(p,'PUT',path,frozen).catch(()=>null);await hit;await l.kill();await lost;await l.restart();assert.equal((await call(p,'PUT',path,frozen)).data.replayed,true);
 const deletion=l.command(q,{eventId:id},4);assert.equal((await call(q,'DELETE',path,deletion)).status,200);assert.equal((await call(q,'DELETE',path,deletion)).data.replayed,true);const deleted=(await call(a,'GET',path)).data;assert.equal(deleted.revision,5);assert.ok(deleted.deletedAt);assert.equal((await call(p,'PUT',path,l.command(p,payload,5))).data.code,'EVENT_DELETED');assert.equal((await call(p,'GET','/api/v2/events')).data.events.some(e=>e.id===id),false);assert.equal((await call(p,'GET','/api/v2/events/'+uid('missing'))).status,404);
 const home=(await call(p,'GET','/api/v2/home')).data;assert.equal(home.specialDates.today,home.today);assert.deepEqual((await call(p,'GET','/api/v2/entries')).data,original);evidence('events-http',{shared:true,replayAcrossRestart:true,CAS:true,tombstone:true,transactionRollback:true,home:true});
 }finally{await l.stop()}
});
