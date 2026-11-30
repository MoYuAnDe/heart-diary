import test from 'node:test';import assert from 'node:assert/strict';import fs from 'node:fs';import {startBusiness,createEntry,evidence,publication,sha} from './support/business-lab.mjs';import {fixtures,uploaded,begin,receive,complete} from './support/media-fixtures.mjs';
test('completion rejects pre-existing decodable wrong original without verified metadata or association',async()=>{
 const l=await startBusiness();try{const p=await l.login(),f=fixtures[0],control=await uploaded(l,p,f);const preview=await l.raw('GET','/api/v1/media/'+control.assetId+'/preview',undefined,p);const differentPNG=Buffer.from(await preview.arrayBuffer());assert.notEqual(sha(differentPNG),f.H0);
 const b=await begin(l,p,f);assert.equal((await receive(l,p,b.data.uploadId,f.content)).status,200);await l.pauseAt('media.published');const hit=l.waitFor('media.published');const pending=complete(l,p,b.data.uploadId);await hit;
 const stored='/runtime/'+publication.mediaRelativePath+'/originals/'+b.body.assetId+'/'+f.H0;fs.writeFileSync(stored,differentPNG);const fd=fs.openSync(stored,'r');fs.fsyncSync(fd);fs.closeSync(fd);await l.release('media.published');const result=await pending;assert.equal(result.status,503);
 const state=await l.control('mediaInspect',{assetId:b.body.assetId});assert.notEqual(state.state,'verified');assert.equal((await createEntry(l,p,undefined,b.body.assetId)).status,409);
 evidence('existing-original-corruption',{injected:'preview bytes deliberately replace only unpublished synthetic copy; frozen H0 unchanged',expected:f.H0,actual:state.actualSha256,state:state.state,verifiedRejected:true,entryAssociationRejected:true,preservedForensics:true});
 }finally{await l.stop()}
});
