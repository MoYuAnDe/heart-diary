import test from 'node:test';import assert from 'node:assert/strict';import {startBusiness,createEntry,evidence} from './support/business-lab.mjs';
import {uid} from './support/business-lab.mjs';
for(const [name,text,escaped]of [['ASCII','a'.repeat(20000),false],['Chinese','日'.repeat(100000),false],['escaped astral','😀'.repeat(100000),true]])test('schema-valid long text survives HTTP: '+name,async()=>{
 const l=await startBusiness();try{const p=await l.login(),id=uid('entry'),command=l.command(p,{entryId:id,date:'2026-10-21',text});let r;
 if(escaped){const raw=JSON.stringify(command).replace(text,'\\ud83d\\ude00'.repeat(100000));r=await l.raw('PUT','/api/v1/entries/'+id,raw,p,{'content-type':'application/json'})}else r=await l.request('PUT','/api/v1/entries/'+id,command,p);
 assert.equal(r.status,200);const saved=await l.request('GET','/api/v1/entries/'+id,undefined,p);assert.equal(saved.data.text===text,true);
 }finally{await l.stop()}
});
test('oversized HTTP is controlled413 while over-contract character count is400 and commits nothing',async()=>{
 const l=await startBusiness();try{const p=await l.login();for(const [count,status]of [[100001,400],[1300000,413]]){const id=uid('entry');const r=await l.request('PUT','/api/v1/entries/'+id,l.command(p,{entryId:id,date:'2026-10-21',text:'a'.repeat(count)}),p);assert.equal(r.status,status);assert.equal((await l.control('inspect',{entryId:id})).revision,null)}
 }finally{await l.stop()}
});
test('distinct entry updates merge current state and stale same entry CAS conflicts',async()=>{
 const l=await startBusiness();try{const p=await l.login(),a=await createEntry(l,p),b=await createEntry(l,p);assert.equal(a.status,200);assert.equal(b.status,200);
 const update=e=>l.request('PUT','/api/v1/entries/'+e.id,l.command(p,{...e.envelope.payload,text:'synthetic-updated'},1),p);
 assert.deepEqual((await Promise.all([update(a),update(b)])).map(r=>r.status),[200,200]);assert.equal((await update(a)).status,409);
 const rows=await l.request('GET','/api/v1/entries',undefined,p);assert.equal(rows.data.entries.filter(e=>[a.id,b.id].includes(e.id)&&e.revision===2).length,2);
 }finally{await l.stop()}
});
test('transaction exception rolls back entry, notification, change and successful receipt',async()=>{
 const l=await startBusiness();try{const p=await l.login();await l.control('failTransaction',{});const e=await createEntry(l,p);assert.equal(e.status,503);const c=await l.control('inspect',{entryId:e.id});assert.equal(c.revision,null);assert.equal(c.receipts,0);assert.equal(c.notifications,0);assert.equal(c.changes,0);evidence('transaction-rollback',c);
 assert.equal((await l.request('PUT','/api/v1/entries/'+e.id,e.envelope,p)).status,200);
 }finally{await l.stop()}
});
