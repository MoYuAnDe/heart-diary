import {spawnSync} from 'node:child_process';
import test from 'node:test';import assert from 'node:assert/strict';import fs from 'node:fs';
import {initManaged,gate,asUser,evidence} from './support/backup-lab.mjs';
import {startBusiness,publication} from './support/business-lab.mjs';
import {verifyBundle} from '../src/backup/verify.mjs';
test('profiles, start and shared avatar references are in a self-contained incremental backup',async()=>{
 initManaged();const l=await startBusiness({managed:true});try{
  const session=await l.login('peng'),couple=await l.request('GET','/api/v2/couple',undefined,session),entries=await l.request('GET','/api/v2/entries',undefined,session);assert.equal(couple.status,200);assert.ok(couple.data.profiles.every(p=>p.avatarAssetId));
  gate();let b;try{
   const backupId='profiles-'+Date.now(),file='/publication/config-'+backupId+'.json';fs.writeFileSync(file,JSON.stringify({backupId,sourceRoot:'/source',publication,canaryRegistry:'/vault/registry.json'}),{mode:0o644});
   const r=spawnSync(process.execPath,['/lab/backend/test/support/run-as.mjs','10002','10003','/lab/backend/src/backup/worker.mjs',file],{encoding:'utf8',timeout:120000,env:{...process.env,PYTHONPATH:'/opt/python'},maxBuffer:4*1024*1024});
   evidence('couple-backup-native',{status:r.status,signal:r.signal,stdout:r.stdout,stderr:r.stderr});b={status:r.status,report:JSON.parse(r.stdout||'{}')};
   const denied=asUser(10001,20000,'data:text/javascript,'+encodeURIComponent("import fs from 'node:fs';try{fs.readdirSync('/vault');process.exitCode=1}catch(e){if(e.code!=='EACCES')throw e}"));assert.equal(denied.status,0);b.report.rawApiDenied=true;
  }finally{gate('backup-gate.json',false)}assert.equal(b.status,0,JSON.stringify(b.report));assert.equal(b.report.businessScope,'m2.incremental');assert.equal(b.report.sourceWriteDenied,true);assert.equal(b.report.sourceUnchanged,true);
  const verified=verifyBundle(b.report.bundle);assert.equal(verified.manifest.source.schemaVersion,4);assert.ok(verified.manifest.includedModules.includes('profiles'));assert.ok(verified.manifest.businessDigests.profiles);assert.ok(verified.manifest.businessDigests.relationship_settings);
  const hashes=couple.data.profiles.map(p=>({role:p.role,...verified.assets.find(a=>a.assetId===p.avatarAssetId)}));assert.ok(hashes.every(h=>h.assetId&&h.sha256===h.backupSha256));
  const dir=fs.mkdtempSync('/runtime/roots/results/couple-backup-');fs.cpSync(b.report.bundle,dir+'/bundle',{recursive:true,errorOnExist:true,force:false});
  fs.writeFileSync(dir+'/expected.json',JSON.stringify({couple:couple.data,entries:entries.data,hashes,oldEpoch:publication.datasetEpoch,sourceRoot:publication.dataRootId}));
  evidence('couple-backup-producer',{businessScope:'m2.incremental',exportDirectory:dir,modules:verified.manifest.includedModules,sourceReadOnly:true,sourceUnchanged:true,backupUid:b.report.uid,apiVaultDenied:b.report.rawApiDenied,hashes,backupOnlyConsumerRequired:true});
 }finally{await l.stop()}
});
