import test from 'node:test';import assert from 'node:assert/strict';import {startBusiness,createEntry,uid,evidence} from './support/business-lab.mjs';
test('receipt namespace permits identical operation IDs on separate bound devices',async()=>{
 const l=await startBusiness();try{const p=await l.login(),q=await l.login(),op=uid('op'),a=uid('entry'),b=uid('entry');
 const results=await Promise.all([[p,a],[q,b]].map(([s,id])=>l.request('PUT','/api/v1/entries/'+id,l.command(s,{entryId:id,date:'2026-10-21',text:'synthetic'},null,op),s)));
 assert.deepEqual(results.map(r=>r.status),[200,200]);
 }finally{await l.stop()}
});
test('same operation executes once, changed command conflicts; revocation and epoch precede receipts',async()=>{
 const l=await startBusiness();try{const p=await l.login(),e=await createEntry(l,p);assert.equal(e.status,200);
 const retry=await l.request('PUT','/api/v1/entries/'+e.id,e.envelope,p);assert.equal(retry.status,200);assert.equal(retry.data.replayed,true);assert.equal(retry.data.result.revision,1);
 assert.equal((await l.request('PUT','/api/v1/entries/'+e.id,{...e.envelope,payload:{...e.envelope.payload,text:'different synthetic'}},p)).status,409);
 assert.equal((await l.request('PUT','/api/v1/entries/'+e.id,{...e.envelope,datasetEpoch:'stale'},p)).data.code,'DATASET_CHANGED');
 const counts=await l.control('inspect',{entryId:e.id});assert.equal(counts.receipts,1);assert.equal(counts.notifications,1);assert.equal(counts.revision,1);evidence('transaction-once',counts);
 await l.request('POST','/api/v1/logout',{},p);assert.equal((await l.request('GET','/api/v1/operations/'+e.envelope.operationId,undefined,p)).status,401);
 }finally{await l.stop()}
});
test('successDeleteLostAckReplaysBeforeRevisionCheck',async()=>{
 const l=await startBusiness();try{const p=await l.login(),e=await createEntry(l,p);assert.equal(e.status,200);const del=l.command(p,{entryId:e.id},1);const first=await l.request('DELETE','/api/v1/entries/'+e.id,del,p);assert.equal(first.status,200);
 const before=await l.control('inspect',{entryId:e.id});for(let i=0;i<2;i++){const retry=await l.request('DELETE','/api/v1/entries/'+e.id,del,p);assert.equal(retry.status,first.status);assert.equal(retry.data.replayed,true);assert.equal(retry.data.result.revision,first.data.result.revision)}
 assert.deepEqual(await l.control('inspect',{entryId:e.id}),before);
 assert.equal((await l.request('PUT','/api/v1/entries/'+e.id,l.command(p,e.envelope.payload,2),p)).status,409);evidence('delete-replay',{before,after:await l.control('inspect',{entryId:e.id})});
 }finally{await l.stop()}
});
test('committed delete with real response loss survives restart and reauthentication on same device',async()=>{
 const l=await startBusiness();try{const p=await l.login(),e=await createEntry(l,p);assert.equal(e.status,200);const del=l.command(p,{entryId:e.id},1);await l.pauseAt('response.held');const hit=l.waitFor('response.held');let lost=false;const request=l.request('DELETE','/api/v1/entries/'+e.id,del,p).catch(()=>{lost=true});
 const reached=await Promise.race([hit.then(()=>true),new Promise(r=>setTimeout(()=>r(false),1000))]);assert.equal(reached,true);await l.kill();await request;assert.equal(lost,true);await l.restart();const again=await l.login('peng',p);const result=await l.request('DELETE','/api/v1/entries/'+e.id,del,again);assert.equal(result.status,200);assert.equal(result.data.replayed,true);const counts=await l.control('inspect',{entryId:e.id});assert.equal(counts.revision,2);assert.equal(counts.notifications,2);assert.equal(counts.history,1);evidence('real-delete-ack-loss',{lost,counts});
 }finally{await l.stop()}
});
