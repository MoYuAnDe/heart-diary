import test from 'node:test';import assert from 'node:assert/strict';import fs from 'node:fs';import crypto from 'node:crypto';import {spawn,fork} from 'node:child_process';import {once} from 'node:events';
import {RecoveryManager} from '../src/restore/manager.mjs';
test('new empty root reads profiles, start, diaries and original avatars using backup only',async()=>{
 assert.equal(fs.existsSync('/source'),false);assert.equal(fs.existsSync('/publication'),false);assert.equal(fs.existsSync('/fixtures'),false);assert.equal(fs.existsSync('/runtime/control/current.json'),false);
 const expected=JSON.parse(fs.readFileSync('/input/expected.json')),manager=new RecoveryManager('/runtime');
 // The outer command holds the existing flock used by RecoveryManager.
 try{await manager.start();const ready=await manager.initialize({bundle:'/input/bundle'}),pub=ready.publication;assert.notEqual(pub.datasetEpoch,expected.oldEpoch);assert.notEqual(pub.dataRootId,expected.sourceRoot);
  const passwords=JSON.parse(fs.readFileSync('/runtime/secrets/'+pub.publicationId+'.json')),login=await fetch(ready.baseUrl+'/api/v1/login',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({role:'peng',password:passwords.peng})});assert.equal(login.status,200);const session=await login.json(),headers={authorization:'Bearer '+session.token};
  const get=async path=>{const r=await fetch(ready.baseUrl+path,{headers});assert.equal(r.status,200);return r.json()};
  const couple=await get('/api/v2/couple');assert.deepEqual(couple.profiles,expected.couple.profiles);assert.deepEqual(couple.start,expected.couple.start);assert.deepEqual(await get('/api/v2/entries'),expected.entries);
  const chain=[];for(const h of expected.hashes){const r=await fetch(ready.baseUrl+'/api/v1/media/'+h.assetId+'/original',{headers});assert.equal(r.status,200);const bytes=Buffer.from(await r.arrayBuffer()),restored=crypto.createHash('sha256').update(bytes).digest('hex');assert.equal(restored,h.sha256);assert.equal(bytes.length,h.bytes);chain.push({...h,restoreSha256:restored})}
  fs.mkdirSync('/runtime/roots/results',{recursive:true});fs.writeFileSync('/runtime/roots/results/couple-backup-only.json',JSON.stringify({passed:true,sourceMounted:false,fixturesMounted:false,independentRoot:true,newEpoch:true,credentialsFresh:true,profilesAndStartUnchanged:true,diariesUnchanged:true,hashes:chain}));
 }finally{await manager.stop()}
});
