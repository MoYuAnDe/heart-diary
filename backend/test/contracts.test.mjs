import test from 'node:test';
import assert from 'node:assert/strict';
import {validateContract} from './support/contracts.mjs';
import {startLab} from './support/lab.mjs';
import {FAULT_NAMES} from './support/fault-controller.mjs';
import fs from 'node:fs';import {fork} from 'node:child_process';import {fileURLToPath} from 'node:url';
const hash='a'.repeat(64);
const envelope=()=>({operationId:'op-1',deviceId:'device-1',datasetEpoch:'epoch-1',expectedRevision:null,payload:{entryId:'entry-a',date:'2026-10-21',text:'synthetic-private-marker'}});
const publication=()=>({protocolVersion:1,publicationId:'pub-1',parentPublicationId:null,dataRootId:'root-1',datasetEpoch:'epoch-1',authGeneration:'auth-1',dbRelativePath:'roots/root-1/db/main.sqlite',mediaRelativePath:'roots/root-1/media',schemaVersion:1,rootManifestSha256:hash});
const media=()=>({plaintextContentSha256:hash,plaintextBytes:100,mime:'image/png',storageSha256:hash,storageBytes:100,storageFormat:'plain',accountKey:'peng',scopeNonce:'scope-a'});
test('accepts valid device envelope, same-root publication and plain media identity',()=>{
 assert.equal(validateContract('api',envelope()),true);assert.equal(validateContract('publication',publication()),true);assert.equal(validateContract('media',media()),true);
});
test('accepts authenticated context and scope stamp while rejecting client-added authorization fields',()=>{
 const context={role:'peng',deviceId:'device-1',sessionId:'session-1',sessionGeneration:1,datasetEpoch:'epoch-1',authGeneration:'auth-1'};
 assert.equal(validateContract('authContext',context),true);
 assert.equal(validateContract('authContext',{...context,role:'unknown'}),false);
 assert.equal(validateContract('requestStamp',{accountKey:'peng',deviceId:'device-1',sessionGeneration:1,scopeNonce:'scope-a',datasetEpoch:'epoch-1',requestId:'request-1'}),true);
});
test('complete backup syntax is accepted without claiming actual backup closure verification',()=>{
 assert.equal(validateContract('backup',{protocolVersion:1,status:'complete',businessScope:'m1.entry-only',backupId:'backup-1',database:{relativePath:'business.sqlite',sha256:hash,bytes:1},media:[],source:{rootId:'root-1',schemaVersion:1,cutSeq:0},businessDigests:Object.fromEntries(['diary','entity_versions','entity_history','history_media','tombstones','media_links','notifications'].map(t=>[t,{rows:0,sha256:hash}])),excluded:{unattached:0,unfinished:0},rebuildVariants:[]}),true);
});
for(const key of ['deviceId','datasetEpoch'])test(`rejects a missing ${key}`,()=>{const v=envelope();delete v[key];assert.equal(validateContract('api',v),false)});
test('rejects unknown command fields',()=>assert.equal(validateContract('api',{...envelope(),role:'admin'}),false));
test('rejects an invalid expected revision',()=>assert.equal(validateContract('api',{...envelope(),expectedRevision:-1}),false));
test('rejects cross-root publication',()=>assert.equal(validateContract('publication',{...publication(),mediaRelativePath:'roots/other/media'}),false));
test('rejects descriptor path traversal',()=>assert.equal(validateContract('publication',{...publication(),dbRelativePath:'roots/root-1/../other/db/main.sqlite'}),false));
test('rejects an unfinished backup labelled as a complete input',()=>assert.equal(validateContract('backup',{protocolVersion:1,status:'prepared',businessScope:'m1.entry-only',backupId:'backup-1',database:{relativePath:'business.sqlite',sha256:hash,bytes:1},media:[]}),false));
test('rejects missing encrypted storage format and ciphertext hash substituted for H0',()=>{
 const v={...media(),storageSha256:'b'.repeat(64),storageBytes:128};delete v.storageFormat;assert.equal(validateContract('media',v),false);
 assert.equal(validateContract('media',{...media(),storageFormat:'aes-256-gcm-v1',storageBytes:128}),false);
});
test('rejects unsupported media and unknown storage format',()=>{
 assert.equal(validateContract('media',{...media(),mime:'image/heic'}),false);assert.equal(validateContract('media',{...media(),storageFormat:'opaque'}),false);
});
test('fault registry includes every planned point without claiming business crash coverage',()=>{
 const expected=[...Array.from({length:10},(_,i)=>`C02-F${String(i+1).padStart(2,'0')}`),'media.temp-synced','media.published','media.db-committed','response.held','viewer.force-preview'];
 assert.deepEqual(FAULT_NAMES,expected);
});
test('ordinary harness startup does not expose fault controls',async()=>{
 const lab=await startLab({runId:'A02-normal',faults:false});
 try{assert.equal(lab.faultsEnabled,false);assert.equal(typeof lab.pauseAt,'function');if(typeof lab.pauseAt!=='function')return;
 await assert.rejects(lab.pauseAt('response.held'),/FAULTS_DISABLED/);
 assert.equal((await fetch(lab.baseUrl+'/__fault',{method:'POST',body:'synthetic-private-marker'})).status,404);
 }finally{await lab.stop()}
});
test('independent controller can pause, release, kill and restart a real child preserving checkpoint identity',async()=>{
 const lab=await startLab({runId:'A02-restart',faults:true});
 try{
  assert.equal(typeof lab.pauseAt,'function');if(typeof lab.pauseAt!=='function')return;
  const before=await (await fetch(lab.baseUrl+'/probe')).json();
  assert.equal(new URL(lab.baseUrl).hostname,'127.0.0.1');
  for(const name of FAULT_NAMES){await lab.pauseAt(name);await lab.release(name)}
  await assert.rejects(lab.pauseAt('unknown'),/UNKNOWN_FAULT/);
  await lab.pauseAt('response.held');let delivered=false;const pending=fetch(lab.baseUrl+'/probe').then(r=>r.json()).then(r=>{delivered=true;return r});
  await new Promise(r=>setTimeout(r,30));assert.equal(delivered,false);await lab.release('response.held');await pending;
  await lab.killAt('C02-F03');await lab.restart();const after=await (await fetch(lab.baseUrl+'/probe')).json();
  assert.notEqual(after.pid,before.pid);assert.equal(after.checkpointId,before.checkpointId);assert.equal(after.generation,before.generation+1);
  console.log(JSON.stringify({event:'child-restart',beforePid:before.pid,afterPid:after.pid,checkpointId:after.checkpointId,generation:after.generation}));
 }finally{await lab.stop()}
});
test('worker exits when its external IPC controller is killed',async()=>{
 const controller=fork(fileURLToPath(new URL('./support/orphan-driver.mjs',import.meta.url)),[],{stdio:['ignore','ignore','ignore','ipc']});let workerPid;
 try{
  workerPid=await new Promise((resolve,reject)=>{const timer=setTimeout(()=>reject(new Error('ORPHAN_SETUP_TIMEOUT')),5000);controller.once('message',message=>{clearTimeout(timer);resolve(message.pid)});controller.once('error',reject)});
  await new Promise(resolve=>{controller.once('exit',resolve);controller.kill('SIGKILL')});
  function running(){try{return !/^State:\s+Z/m.test(fs.readFileSync('/proc/'+workerPid+'/status','utf8'))}catch{return false}}
  const deadline=Date.now()+1200;while(running()&&Date.now()<deadline)await new Promise(resolve=>setTimeout(resolve,25));
  assert.equal(running(),false);
 }finally{if(controller.exitCode===null&&!controller.signalCode)controller.kill('SIGKILL');if(workerPid){try{process.kill(workerPid,'SIGKILL')}catch{}}}
});
