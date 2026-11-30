import test from 'node:test';import assert from 'node:assert/strict';import {startBusiness,evidence,createEntry,sha} from './support/business-lab.mjs';import {fixtures,begin,receive,complete} from './support/media-fixtures.mjs';
import fs from 'node:fs';import http from 'node:http';import {publication} from './support/business-lab.mjs';
test('partial HTTP body disconnect retains explainable partial, restart and same upload retry succeed',async()=>{
 const l=await startBusiness();try{const p=await l.login(),f=fixtures[1],b=await begin(l,p,f);assert.equal(b.status,200);const id=b.data.uploadId,temp='/runtime/'+publication.mediaRelativePath+'/staging/'+id+'.part';
 const req=http.request(l.baseUrl+'/api/v1/uploads/'+id+'/content',{method:'PUT',headers:{authorization:'Bearer '+p.token,'content-length':f.content.length,'x-m1-device-id':p.deviceId,'x-m1-dataset-epoch':publication.datasetEpoch}});const disconnected=new Promise(resolve=>req.on('error',resolve));req.write(f.content.subarray(0,8192));
 const deadline=Date.now()+3000;while((!fs.existsSync(temp)||fs.statSync(temp).size===0)&&Date.now()<deadline)await new Promise(r=>setTimeout(r,10));assert.equal(fs.existsSync(temp)&&fs.statSync(temp).size>0,true);req.destroy();await disconnected;await l.kill();await l.restart();
 assert.equal((await complete(l,p,id)).status,409);assert.equal((await receive(l,p,id,f.content)).status,200);assert.equal((await complete(l,p,id)).status,200);
 const quarantined=fs.readdirSync('/runtime/'+publication.mediaRelativePath+'/staging').filter(n=>n.startsWith(id+'.part.interrupted-'));assert.equal(quarantined.length,1);
 evidence('partial-http-retry',{uploadId:id,partialBytes:fs.statSync('/runtime/'+publication.mediaRelativePath+'/staging/'+quarantined[0]).size,quarantined:quarantined.length,state:await l.control('mediaInspect',{assetId:b.body.assetId}),disk:fs.statfsSync('/runtime'),memory:process.memoryUsage().rss});
 }finally{await l.stop()}
});
for(const point of ['media.temp-synced','media.published','media.db-committed'])test('real SIGKILL/restart reconciles '+point,async()=>{
 const l=await startBusiness();try{const p=await l.login(),f=fixtures[point==='media.published'?1:0],b=await begin(l,p,f);assert.equal(b.status,200);const id=b.data.uploadId,asset=b.body.assetId;
 if(point!=='media.temp-synced')assert.equal((await receive(l,p,id,f.content)).status,200);
 await l.pauseAt(point);const hit=l.waitFor(point);let responseLost=false;const pending=(point==='media.temp-synced'?receive(l,p,id,f.content):complete(l,p,id)).catch(()=>{responseLost=true});
 await Promise.race([hit,new Promise((_,reject)=>{const t=setTimeout(()=>reject(Error('FAULT_NOT_REACHED')),5000);t.unref()})]);const beforePid=l.pid;await l.kill();await pending;assert.equal(responseLost,true);await l.restart();assert.notEqual(l.pid,beforePid);
 assert.equal((await receive(l,p,id,f.content)).status,200);assert.equal((await complete(l,p,id)).status,200);const e=await createEntry(l,p,undefined,asset);assert.equal(e.status,200);
 const state=await l.control('mediaInspect',{assetId:asset});assert.equal(state.state,'verified');assert.equal(state.originalFiles,1);assert.equal(state.actualSha256,f.H0);
 const download=await l.raw('GET','/api/v1/media/'+asset+'/original',undefined,p);assert.equal(sha(Buffer.from(await download.arrayBuffer())),f.H0);
 await l.kill();await l.restart();assert.equal((await l.control('mediaInspect',{assetId:asset})).actualSha256,f.H0);
 evidence('crash-'+point,{point,beforePid,afterPid:l.pid,responseLost,state,reconcile:await l.control('reconcileReport',{})});
 }finally{await l.stop()}
});
