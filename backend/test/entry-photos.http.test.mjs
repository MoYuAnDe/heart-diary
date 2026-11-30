import test from 'node:test';import assert from 'node:assert/strict';import {startBusiness} from './support/business-lab.mjs';import {command,put,query,evidence} from './support/entry-v2.mjs';import {uploadNine,photos} from './support/nine-media.mjs';
import {begin,fixtures} from './support/media-fixtures.mjs';
test('zero/one/nine verified originals persist exact order; ten, duplicate identity and gaps fail atomically',async()=>{
 const l=await startBusiness({managed:true});try{const s=await l.login(),rows=await uploadNine(l,s);for(const n of [0,1,9]){const own=photos(rows.slice(0,n)).map(p=>({...p,attachmentId:'parent-'+n+'-'+p.attachmentId})),c=command(s,{photos:own});assert.equal((await put(l,s,c)).status,200);const e=(await l.request('GET','/api/v2/entries/'+c.payload.entryId,undefined,s)).data;assert.deepEqual(e.photos,own);assert.equal(e.orderRevision,1)}
 const invalid=[photos(rows).concat({...photos(rows)[0],attachmentId:'tenth',sortOrder:9}),[...photos(rows.slice(0,2))].map(x=>({...x,attachmentId:'duplicate'})),photos(rows.slice(0,2)).map((x,i)=>({...x,sortOrder:i+1}))];for(const p of invalid){const c=command(s,{photos:p});assert.equal((await put(l,s,c)).status,400);assert.equal(query('SELECT * FROM entity_versions WHERE entity_id=?',[c.payload.entryId]).length,0)}evidence('d11-nine-verified',{count:9,order:rows.map(r=>r.attachmentId),originals:rows.map(({content,...r})=>r)});
 }finally{await l.stop()}
});
test('one failed upload does not commit the other eight; only explicit new complete snapshot may omit it',async()=>{
 const l=await startBusiness({managed:true});try{const s=await l.login(),rows=await uploadNine(l,s),staged=await begin(l,s,fixtures[0]);assert.equal(staged.status,200);const c=command(s,{photos:photos(rows).map((x,i)=>i===8?{...x,assetId:staged.body.assetId}:x)});assert.equal((await put(l,s,c)).status,409);assert.equal(query('SELECT * FROM media_links WHERE owner_id=?',[c.payload.entryId]).length,0);const next=command(s,{...c.payload,photos:photos(rows.slice(0,8))});assert.notEqual(next.operationId,c.operationId);assert.equal((await put(l,s,next)).status,200);
 }finally{await l.stop()}
});
test('staged partner asset, attachment from another parent and concurrent stale order are refused; changed order changes operation hash',async()=>{
 const l=await startBusiness({managed:true});try{const s=await l.login(),q=await l.login('ping'),rows=await uploadNine(l,s),a=command(s,{photos:photos(rows)});assert.equal((await put(l,s,a)).status,200);assert.equal((await put(l,q,command(q,{photos:photos(rows)}))).status,403);assert.equal((await put(l,s,command(s,{photos:photos(rows)}))).status,409);
 const reordered=photos(rows).reverse().map((x,i)=>({...x,sortOrder:i})),r=command(s,{...a.payload,photos:reordered,expectedOrderRevision:1},1);assert.equal((await put(l,s,r)).status,200);assert.equal((await put(l,s,{...r,payload:{...r.payload,photos:photos(rows)}})).status,409);assert.equal((await put(l,s,command(s,{...a.payload,expectedOrderRevision:1},1))).status,409);
 const competing=[command(s,{...a.payload,photos:photos(rows),expectedOrderRevision:2},2),command(s,{...a.payload,photos:reordered,expectedOrderRevision:2},2)],results=await Promise.all(competing.map(c=>put(l,s,c)));assert.deepEqual(results.map(r=>r.status).sort(),[200,409]);
 }finally{await l.stop()}
});
