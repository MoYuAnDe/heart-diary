import test from 'node:test';
import assert from 'node:assert/strict';
import {startBusiness,uid,publication} from './support/business-lab.mjs';

test('synthetic1035 single-record purge HTTP confirmation, owner/admin, rollback, replay and restart fences',async()=>{
 const l=await startBusiness({managed:true});try{
 const p=await l.login(),q=await l.login('ping'),admin=await l.login('admin');
 const id=uid('synthetic1035-entry'),path='/api/v1/entries/'+id;
 const payload={entryId:id,date:'2026-11-04',text:'synthetic1035-text'};
 const create=publication.schemaVersion>=2?{apiVersion:2,...l.command(p,{...payload,time:null,why:'',mood:null,moodOptionId:null,stickerId:null,favorite:false,memorial:false,photos:[],expectedOrderRevision:0})}:l.command(p,payload);
 const createPath=(publication.schemaVersion>=2?'/api/v2/entries/': '/api/v1/entries/')+id;
 assert.equal((await l.request('PUT',createPath,create,p)).status,200);
 assert.equal((await l.request('POST',path+'/purge',l.command(p,{entryId:id,confirm:'这个操作无法撤销。'},1),p)).data.code,'ENTRY_NOT_DELETED');
 assert.equal((await l.request('DELETE',path,l.command(q,{entryId:id},1),q)).status,403);
 assert.equal((await l.request('DELETE',path,l.command(admin,{entryId:id},1),admin)).status,403);
 assert.equal((await l.request('GET',createPath,undefined,p)).data.revision,1);
 const otherId=uid('synthetic1035-entry'),otherPath='/api/v1/entries/'+otherId;
 const other=l.command(q,{...create.payload,entryId:otherId});
 assert.equal((await l.request('PUT',createPath.replace(id,otherId),publication.schemaVersion>=2?{apiVersion:2,...other}:other,q)).status,200);
 assert.equal((await l.request('DELETE',otherPath,l.command(p,{entryId:otherId},1),p)).status,403);
 assert.equal((await l.request('DELETE',otherPath,l.command(q,{entryId:otherId},1),q)).status,200);
 const del=l.command(p,{entryId:id},1);assert.equal((await l.request('DELETE',path,del,p)).status,200);
 assert.equal((await l.request('GET','/api/v1/trash',undefined,q)).data.entries.some(e=>e.id===id),false);
 assert.equal((await l.request('POST',path+'/purge',l.command(q,{entryId:id,confirm:'这个操作无法撤销。'},2),q)).status,403);
 assert.equal((await l.request('POST',path+'/purge',l.command(p,{entryId:id},2),p)).status,400);
 const purge=l.command(p,{entryId:id,confirm:'这个操作无法撤销。'},2);
 await l.control('failTransaction',{});assert.equal((await l.request('POST',path+'/purge',purge,p)).status,503);
 assert.equal((await l.request('GET','/api/v1/trash',undefined,p)).data.entries.some(e=>e.id===id),true);
 const first=await l.request('POST',path+'/purge',purge,p);assert.equal(first.status,200);assert.deepEqual(first.data.result,{id,revision:3,deleted:true,purged:true});
 assert.equal((await l.request('POST',path+'/purge',purge,p)).data.replayed,true);
 assert.equal((await l.request('GET',path,undefined,p)).status,404);
 assert.equal((await l.request('GET',path+'/history',undefined,p)).data.code,'ENTRY_PURGED');
 assert.equal((await l.request('GET','/api/v1/trash',undefined,admin)).data.entries.some(e=>e.id===id),false);
 await l.kill();await l.restart();
 assert.equal((await l.request('POST',path+'/purge',l.command(admin,{entryId:id,confirm:'这个操作无法撤销。'},2),admin)).data.result.purged,true);
 assert.equal((await l.request('DELETE',path,del,p)).data.code,'ENTRY_PURGED');
 assert.equal((await l.request('PUT',createPath,create,p)).data.code,'ENTRY_PURGED');
 assert.equal((await l.request('POST',path+'/restore',l.command(p,{entryId:id},2),p)).data.code,'ENTRY_PURGED');
 }finally{await l.stop()}
});
