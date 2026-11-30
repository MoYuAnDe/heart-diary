import test from 'node:test';import assert from 'node:assert/strict';import crypto from 'node:crypto';
import {startBusiness,publication,uid,evidence} from './support/business-lab.mjs';import {query,command as entryCommand} from './support/entry-v2.mjs';import {fixtures,receive,complete} from './support/media-fixtures.mjs';
test('schema15 catalog HTTP authorization receipts upload publication historical selection and monthly preservation',async()=>{
 assert.equal(publication.schemaVersion,15);const l=await startBusiness({managed:true});try{
  const a=await l.login('admin'),p=await l.login('peng'),q=await l.login('ping'),endpoint='/api/v2/admin/catalogs',get=async(path,session=a)=>{const r=await l.request('GET',path,undefined,session);assert.equal(r.status,200,JSON.stringify(r.data));return r.data},catalog=()=>get(endpoint),write=async payload=>{const before=await catalog(),input=l.command(a,payload,before.revision),r=await l.request('PUT',endpoint,input,a);assert.equal(r.status,200,JSON.stringify(r.data));return {input,result:r.data.result}};
  for(const member of [p,q])for(const [method,path,body]of [['GET',endpoint],['PUT',endpoint,{}],['POST','/api/v2/admin/sticker-uploads',{}]])assert.equal((await l.request(method,path,body,member)).status,403);assert.equal((await l.request('GET',endpoint)).status,401);
  const mood=crypto.randomUUID(),unused=crypto.randomUUID();await write({kind:'mood',action:'create',id:mood,label:'心'+mood.slice(0,4)});const create=await write({kind:'mood',action:'create',id:unused,label:'未'+unused.slice(0,4)});const revision=(await catalog()).revision;assert.deepEqual((await l.request('PUT',endpoint,create.input,a)).data,{status:200,result:create.result,replayed:true});assert.equal((await catalog()).revision,revision);
  assert.equal((await l.request('PUT',endpoint,{...create.input,deviceId:'wrong'},a)).data.code,'DEVICE_MISMATCH');assert.equal((await l.request('PUT',endpoint,{...create.input,datasetEpoch:'old'},a)).data.code,'DATASET_CHANGED');const stale=l.command(a,{kind:'mood',action:'update',id:mood,label:'过期'},1);assert.equal((await l.request('PUT',endpoint,stale,a)).data.code,'REVISION_CONFLICT');
  const f=fixtures.find(f=>f.mime==='image/png'),assetId=uid('sticker-asset'),begin={deviceId:a.deviceId,datasetEpoch:publication.datasetEpoch,assetId,sha256:f.H0,bytes:f.bytes,mime:f.mime},upload=await l.request('POST','/api/v2/admin/sticker-uploads',begin,a);assert.equal(upload.status,200);const sticker=crypto.randomUUID(),stickerPayload={kind:'sticker',action:'create',id:sticker,label:'合成图',assetId};assert.equal((await l.request('PUT',endpoint,l.command(a,stickerPayload,(await catalog()).revision),a)).data.code,'STICKER_MEDIA_NOT_READY');assert.equal((await receive(l,a,upload.data.uploadId,f.content)).status,200);assert.equal((await complete(l,a,upload.data.uploadId)).status,200);await write(stickerPayload);
  const id=uid('catalog-entry'),used=new Set(query('SELECT month FROM monthly_memories').map(m=>m.month));let month;for(let year=1950;year<2000&&!month;year++)for(let m=1;m<=12&&!month;m++){const value=year+'-'+String(m).padStart(2,'0');if(!used.has(value))month=value}assert.ok(month);const entryPath='/api/v2/entries/'+id,original=entryCommand(p,{entryId:id,date:month+'-20',text:'正文一直保留',mood:'原来的自由文字',moodOptionId:mood,stickerId:sticker,favorite:false});assert.equal((await l.request('PUT',entryPath,original,p)).status,200);
  const monthlyPath='/api/v2/monthly-memories/'+month,source=(await get('/api/v2/monthly-memories/sources?month='+month,p)).items.find(s=>s.id===id),ref={kind:source.kind,id:source.id,revision:source.revision},event={id:uid('catalog-monthly-event'),dateStart:month+'-20',dateEnd:null,datePrecision:'day',title:'月卡原题',body:'月卡原文',sourceRefs:[ref]};assert.equal((await l.request('PUT',monthlyPath,l.command(p,{type:'upsertEvent',event}),p)).status,200);const monthly=()=>get('/api/v2/monthly-memories?month='+month,p);let detail=await monthly();assert.equal((await l.request('PUT',monthlyPath,l.command(p,{type:'editSummary',summary:'原月总结'},detail.revision),p)).status,200);detail=await monthly();
  const suggestionId=uid('catalog-pending'),pending={summary:'待确认总结',events:[{...event,id:uid('catalog-pending-event')}],sourceRefs:[ref]};query('INSERT INTO monthly_memory_suggestions(id,monthly_id,base_revision,payload,status,created_at) VALUES (?,?,?,?,?,?)',[suggestionId,detail.id,detail.revision,JSON.stringify(pending),'pending',new Date().toISOString()]);const monthlyBefore=await monthly(),tokensBefore=query('SELECT * FROM monthly_memory_control');
  const rootBefore=query("SELECT payload,version FROM diary WHERE id='couple-lab'")[0];await write({kind:'mood',action:'update',id:mood,label:'改'+mood.slice(4,8),enabled:false});await write({kind:'sticker',action:'update',id:sticker,label:'新图',enabled:false});for(const kind of ['mood','sticker']){const rows=(await catalog())[kind==='mood'?'moods':'stickers'];await write({kind,action:'reorder',ids:rows.map(r=>r.id).reverse()})}
  assert.deepEqual(query("SELECT payload,version FROM diary WHERE id='couple-lab'")[0],rootBefore);assert.deepEqual(await monthly(),monthlyBefore);assert.deepEqual(query('SELECT * FROM monthly_memory_control'),tokensBefore);assert.equal((await get(entryPath,p)).mood,'原来的自由文字');
  for(const kind of ['mood','sticker'])assert.equal((await l.request('PUT',endpoint,l.command(a,{kind,action:'delete',id:kind==='mood'?mood:sticker,confirm:'这个操作无法撤销。'},(await catalog()).revision),a)).data.code,'CATALOG_IN_USE');const rejected=entryCommand(p,{entryId:uid('disabled-new'),moodOptionId:mood,stickerId:sticker});assert.equal((await l.request('PUT','/api/v2/entries/'+rejected.payload.entryId,rejected,p)).data.code,'CATALOG_NOT_SELECTABLE');
  const favorite={apiVersion:2,...l.command(q,{entryId:id,favorite:true,expectedOrderRevision:1},1)};assert.equal((await l.request('PATCH',entryPath+'/favorite',favorite,q)).status,200);assert.deepEqual(await monthly(),monthlyBefore);assert.deepEqual(query('SELECT * FROM monthly_memory_control'),tokensBefore);assert.equal((await get(entryPath,p)).favorite,true);
  const edit=entryCommand(p,{...original.payload,text:'正文真正修改',favorite:true,expectedOrderRevision:2},2);assert.equal((await l.request('PUT',entryPath,edit,p)).status,200);const after=await monthly();assert.equal(after.summary,'');assert.equal(after.events[0].body,'');assert.equal(after.pendingSuggestions.length,0);assert.deepEqual(query('SELECT status,payload FROM monthly_memory_suggestions WHERE id=?',[suggestionId])[0],{status:'invalid',payload:'{}'});
  const beforeAbort=await catalog(),aborted=l.command(a,{kind:'mood',action:'update',id:unused,label:'失败修改'},beforeAbort.revision);await l.control('failTransaction');assert.equal((await l.request('PUT',endpoint,aborted,a)).status,503);assert.deepEqual(await catalog(),beforeAbort);assert.equal((await l.request('GET','/api/v1/operations/'+aborted.operationId,undefined,a)).status,404);
  await write({kind:'mood',action:'delete',id:unused,confirm:'这个操作无法撤销。'});const unusedSticker=crypto.randomUUID();await write({kind:'sticker',action:'create',id:unusedSticker,label:'未用图',assetId});await write({kind:'sticker',action:'delete',id:unusedSticker,confirm:'这个操作无法撤销。'});assert.equal((await l.raw('GET','/api/v1/media/'+assetId+'/original',undefined,a)).status,200);
  evidence('catalog-admin-http',{passed:true,schema:15,monthlyMetadataAndFavoritePreserved:true,realBodyInvalidates:true,receiptReplayAndRollback:true,disabledExistingReferencePreserved:true,deleteRetainsOriginal:true});
 }finally{await l.stop()}
});

test('catalog administration changes the rich directory ETag for labels, ordering and deletion',async()=>{
 const l=await startBusiness({managed:true});try{
  const a=await l.login('admin'),p=await l.login('peng'),rich='/api/v2/catalogs?media=1',admin='/api/v2/admin/catalogs';
  const read=async etag=>{
   const r=await l.raw('GET',rich,undefined,p,etag?{'if-none-match':etag}:{});assert.equal(r.status,200);assert.notEqual(r.headers.get('etag'),etag);
   return {etag:r.headers.get('etag'),body:await r.json()};
  };
  const id=crypto.randomUUID(),second=crypto.randomUUID();
  const write=async payload=>{
   const {data:before}=await l.request('GET',admin,undefined,a),r=await l.request('PUT',admin,l.command(a,payload,before.revision),a);
   assert.equal(r.status,200,JSON.stringify(r.data));return r.data.result.revision;
  };
  await write({kind:'mood',action:'create',id,label:'标签'+id.slice(0,3)});
  await write({kind:'mood',action:'create',id:second,label:'排序'+second.slice(0,3)});
  const initial=await read();
  const label='新标签'+id.slice(0,2),revision=await write({kind:'mood',action:'update',id,label});
  const changed=await read(initial.etag);assert.equal(changed.body.catalogRevision,revision);assert.equal(changed.body.moods.find(m=>m.id===id).label,label);
  const order=changed.body.moods.map(m=>m.id).reverse();await write({kind:'mood',action:'reorder',ids:order});
  const reordered=await read(changed.etag);assert.deepEqual(reordered.body.moods.map(m=>m.id),order);
  const deleted=await write({kind:'mood',action:'delete',id,confirm:'这个操作无法撤销。'});
  const after=await read(reordered.etag);assert.equal(after.body.catalogRevision,deleted);assert.ok(!after.body.moods.some(m=>m.id===id));
  await write({kind:'mood',action:'delete',id:second,confirm:'这个操作无法撤销。'});
 }finally{await l.stop()}
});
