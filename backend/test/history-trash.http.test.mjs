import test from 'node:test';import assert from 'node:assert/strict';import {startBusiness,createEntry,evidence,sha,uid} from './support/business-lab.mjs';import {fixtures,uploaded} from './support/media-fixtures.mjs';
const fingerprint=x=>sha(Buffer.from(JSON.stringify(x)));
const restore=(l,s,id,revision,historyId,op)=>l.request('POST','/api/v1/entries/'+id+'/restore',l.command(s,{entryId:id,...(historyId?{historyId}:{})},revision,op),s);
test('entry owner can read admin-uploaded history-only originals/variants before deletion; partner remains denied',async()=>{
 const l=await startBusiness();try{const p=await l.login(),q=await l.login('ping'),admin=await l.login('admin'),a=await createEntry(l,p),image=await uploaded(l,admin,fixtures[0]);
 assert.equal((await l.request('PUT','/api/v1/entries/'+a.id,l.command(admin,{...a.envelope.payload,assetId:image.assetId},1),admin)).status,200);
 assert.equal((await l.request('PUT','/api/v1/entries/'+a.id,l.command(admin,a.envelope.payload,2),admin)).status,200);
 assert.equal((await l.request('GET','/api/v1/entries/'+a.id+'/history',undefined,p)).status,200);
 for(const variant of ['original','preview','thumb']){const r=await l.raw('GET','/api/v1/media/'+image.assetId+'/'+variant,undefined,p);assert.equal(r.status,200);const etag=r.headers.get('etag');await r.arrayBuffer();for(const headers of [{range:'bytes=0-3'},{'if-none-match':etag}])assert.equal((await l.raw('GET','/api/v1/media/'+image.assetId+'/'+variant,undefined,q,headers)).status,403)}
 }finally{await l.stop()}
});
test('pre-restore deleted snapshot preserves entry, link and history-media correspondence',async()=>{
 const l=await startBusiness();try{const p=await l.login(),image=await uploaded(l,p,fixtures[0]),a=await createEntry(l,p,undefined,image.assetId);await l.request('DELETE','/api/v1/entries/'+a.id,l.command(p,{entryId:a.id},1),p);assert.equal((await restore(l,p,a.id,2)).status,200);
 const h=await l.request('GET','/api/v1/entries/'+a.id+'/history',undefined,p);const prior=h.data.history.find(x=>x.snapshot.deleted);assert.equal(Boolean(prior),true);assert.equal(prior.snapshot.links.some(x=>x.asset_id===prior.snapshot.entry.assetId),true);assert.equal((await l.control('historyInspect',{entryId:a.id})).historyMedia,2);
 }finally{await l.stop()}
});
test('restore only A from its history, preserve ID/date/original and later B fields/revision/links',async()=>{
 const l=await startBusiness();try{const p=await l.login(),q=await l.login('ping'),one=await uploaded(l,p,fixtures[0]),two=await uploaded(l,q,fixtures[1]);const a=await createEntry(l,p,undefined,one.assetId),b=await createEntry(l,q,undefined,two.assetId);assert.equal(a.status,200);assert.equal(b.status,200);
 assert.equal((await l.request('PUT','/api/v1/entries/'+a.id,l.command(p,{...a.envelope.payload,text:'synthetic-A-second',assetId:two.assetId},1),p)).status,403);
 assert.equal((await l.request('PUT','/api/v1/entries/'+a.id,l.command(p,{entryId:a.id,date:'2026-10-21',text:'synthetic-A-second'},1),p)).status,200);
 assert.equal((await l.request('DELETE','/api/v1/entries/'+a.id,l.command(p,{entryId:a.id},2),p)).status,200);
 assert.equal((await l.request('PUT','/api/v1/entries/'+b.id,l.command(q,{...b.envelope.payload,text:'synthetic-B-later'},1),q)).status,200);
 const beforeB=(await l.request('GET','/api/v1/entries/'+b.id,undefined,q)).data;
 const h=await l.request('GET','/api/v1/entries/'+a.id+'/history',undefined,p);assert.equal(h.status,200);const original=h.data.history.find(x=>x.fromRevision===1);assert.equal(Boolean(original),true);
 assert.equal((await l.request('GET','/api/v1/entries/'+a.id+'/history',undefined,q)).status,403);
 const oldImage=await l.raw('GET','/api/v1/media/'+one.assetId+'/original',undefined,p);assert.equal(oldImage.status,200);assert.equal(sha(Buffer.from(await oldImage.arrayBuffer())),fixtures[0].H0);
 const result=await restore(l,p,a.id,3,original.historyId);assert.equal(result.status,200);assert.equal(result.data.result.revision,4);
 const afterA=(await l.request('GET','/api/v1/entries/'+a.id,undefined,p)).data,afterB=(await l.request('GET','/api/v1/entries/'+b.id,undefined,q)).data;
 assert.equal(afterA.id,a.id);assert.equal(afterA.date,'2026-10-21');assert.equal(afterA.text===a.envelope.payload.text,true);assert.equal(afterA.assetId,one.assetId);assert.equal(fingerprint(beforeB),fingerprint(afterB));
 const downloaded=await l.raw('GET','/api/v1/media/'+afterA.assetId+'/original',undefined,p);assert.equal(sha(Buffer.from(await downloaded.arrayBuffer())),fixtures[0].H0);
 evidence('single-restore-diff',{entryA:{id:a.id,revision:afterA.revision,date:afterA.date,originalH0:fixtures[0].H0,textMatchesOriginal:afterA.text===a.envelope.payload.text},entryB:{before:fingerprint(beforeB),after:fingerprint(afterB),revision:afterB.revision,assetId:afterB.assetId,unchanged:fingerprint(beforeB)===fingerprint(afterB)},closure:await l.control('historyInspect',{entryId:a.id})});
 }finally{await l.stop()}
});
test('trash and restore enforce original owner after admin deletion; old delete replay cannot delete restored entry',async()=>{
 const l=await startBusiness();try{const p=await l.login(),q=await l.login('ping'),admin=await l.login('admin'),asset=await uploaded(l,q,fixtures[1]),e=await createEntry(l,q,undefined,asset.assetId);assert.equal(e.status,200);
 const del=l.command(admin,{entryId:e.id},1);assert.equal((await l.request('DELETE','/api/v1/entries/'+e.id,del,admin)).status,200);
 const own=await l.request('GET','/api/v1/trash',undefined,q);assert.equal(own.status,200);assert.equal(own.data.entries.some(x=>x.id===e.id&&x.owner_role==='ping'),true);
 assert.equal((await l.request('GET','/api/v1/trash',undefined,p)).data.entries.some(x=>x.id===e.id),false);
 assert.equal((await restore(l,p,e.id,2)).status,403);assert.equal((await l.raw('GET','/api/v1/media/'+asset.assetId+'/original',undefined,p,{range:'bytes=0-3'})).status,403);
 assert.equal((await l.request('PUT','/api/v1/entries/'+e.id,l.command(q,e.envelope.payload,2),q)).status,409);
 assert.equal((await restore(l,q,e.id,2)).status,200);const before=await l.control('inspect',{entryId:e.id});const replay=await l.request('DELETE','/api/v1/entries/'+e.id,del,admin);assert.equal(replay.status,200);assert.equal(replay.data.replayed,true);assert.equal(fingerprint(before),fingerprint(await l.control('inspect',{entryId:e.id})));
 assert.equal((await l.request('GET','/api/v1/entries/'+e.id,undefined,q)).data.owner_role,'ping');evidence('trash-owner-and-replay',{entryId:e.id,ownerPreserved:true,replayDidNotDelete:true,counters:before});
 }finally{await l.stop()}
});
test('wrong history parent or stale relationship revision fails without touching A or B',async()=>{
 const l=await startBusiness();try{const p=await l.login(),a=await createEntry(l,p),b=await createEntry(l,p);for(const e of [a,b])assert.equal((await l.request('PUT','/api/v1/entries/'+e.id,l.command(p,{...e.envelope.payload,text:'synthetic-modified'},1),p)).status,200);
 const h=await l.request('GET','/api/v1/entries/'+b.id+'/history',undefined,p);assert.equal(h.status,200);const beforeA=(await l.request('GET','/api/v1/entries/'+a.id,undefined,p)).data,beforeB=(await l.request('GET','/api/v1/entries/'+b.id,undefined,p)).data;
 assert.equal((await restore(l,p,a.id,2,h.data.history[0].historyId)).status,409);assert.equal((await restore(l,p,b.id,1,h.data.history[0].historyId)).status,409);
 assert.equal(fingerprint((await l.request('GET','/api/v1/entries/'+a.id,undefined,p)).data),fingerprint(beforeA));assert.equal(fingerprint((await l.request('GET','/api/v1/entries/'+b.id,undefined,p)).data),fingerprint(beforeB));
 }finally{await l.stop()}
});
test('failed restore rolls back history, links, tombstone, change and receipt, then same command retries',async()=>{
 const l=await startBusiness();try{const p=await l.login(),a=await createEntry(l,p);await l.request('DELETE','/api/v1/entries/'+a.id,l.command(p,{entryId:a.id},1),p);const before=await l.control('inspect',{entryId:a.id}),op=uid('op');await l.control('failTransaction',{});
 assert.equal((await restore(l,p,a.id,2,undefined,op)).status,503);assert.equal(fingerprint(await l.control('inspect',{entryId:a.id})),fingerprint(before));assert.equal((await l.request('GET','/api/v1/entries/'+a.id,undefined,p)).status,404);
 assert.equal((await restore(l,p,a.id,2,undefined,op)).status,200);assert.equal((await l.request('GET','/api/v1/entries/'+a.id,undefined,p)).data.revision,3);
 }finally{await l.stop()}
});
