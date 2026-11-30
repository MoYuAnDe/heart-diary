import test from 'node:test';import assert from 'node:assert/strict';import fs from 'node:fs';
import {initManaged,seed,backup,gate,root,evidence,fixtures,sha,asUser}from'./support/backup-lab.mjs';
import {assertArchiveKind}from'../src/backup/verify.mjs';
initManaged();
for(const [name,mode]of[['character',fs.constants.S_IFCHR],['block',fs.constants.S_IFBLK]])test('device '+name+' mode rejection branch (no real device node created)',()=>{const stat=Object.create(Object.getPrototypeOf(fs.statSync('/lab/backend/src/backup/verify.mjs')));stat.mode=mode|0o600;assert.throws(()=>assertArchiveKind(stat),/SPECIAL_ARCHIVE_ENTRY/);evidence('archive-device-'+name,{coverage:'mode classification branch only; real node deliberately not created',rejected:true})});

// Regression: scanner must reject directory entries rather than silently omit them.
for(const kind of ['fifo','socket','symlink','empty-directory','nested-empty-directory'])test('archive rejects actual synthetic '+kind+' before COMPLETE without consuming its bytes',async()=>{
 const s=await seed();try{gate();const good=backup();assert.equal(good.status,0,good.report.code);
  const complete=fs.readFileSync(good.report.bundle+'/COMPLETE');const start=Date.now();
  const bad=backup(undefined,{fault:'archive-'+kind});
  evidence('archive-'+kind,{status:bad.status,report:bad.report,elapsedMs:Date.now()-start,lastCompleteUnchanged:complete.equals(fs.readFileSync(good.report.bundle+'/COMPLETE'))});
  assert.equal(bad.status,1,'archive structure must fail closed');assert.equal(bad.report.complete,false);assert.match(bad.report.code,/SPECIAL_ARCHIVE_ENTRY|UNKNOWN_ARCHIVE_DIRECTORY|SYMLINK_REJECTED/);
  assert.ok(Date.now()-start<14000,'FIFO/socket must be rejected without waiting for content');
  assert.deepEqual(fs.readFileSync(good.report.bundle+'/COMPLETE'),complete);
  assert.equal(fs.existsSync('/vault/completed/'+bad.id+'/COMPLETE'),false);
 }finally{gate(undefined,false);await s.l.stop()}
});

test('source-side missing ready derivative cannot publish COMPLETE or alter prior complete/original',async()=>{
 const s=await seed();try{gate();const good=backup();assert.equal(good.status,0,good.report.code);const complete=fs.readFileSync(good.report.bundle+'/COMPLETE');
  const asset=s.assets[0].assetId;const preview=root+'/media/variants/'+asset+'/preview.png';assert.ok(fs.existsSync(preview));
  const original=good.report.manifest.media.find(f=>f.assetId===asset&&f.relativePath.includes('/originals/'));
  const sourceOriginal=root+'/'+original.relativePath;const before=sha(fs.readFileSync(sourceOriginal));
  const injected=asUser(10001,20000,'data:text/javascript,'+encodeURIComponent("import fs from'node:fs';fs.unlinkSync("+JSON.stringify(preview)+");console.log('OWNED_SYNTHETIC_PREVIEW_REMOVED')"));assert.equal(injected.status,0,'source owner injects only this new synthetic missing derivative');const bad=backup();
  evidence('ready-source-direct-missing',{removedOnlyNewSyntheticPreview:preview,sourceBeforeBackup:true,code:bad.report.code,complete:bad.report.complete,lastCompleteUnchanged:complete.equals(fs.readFileSync(good.report.bundle+'/COMPLETE')),originalHashBefore:before,originalHashAfter:sha(fs.readFileSync(sourceOriginal)),fixtureH0:fixtures.find(f=>f.H0===before)?.H0});
  assert.equal(bad.status,1);assert.equal(bad.report.complete,false);assert.equal(bad.report.code,'ENOENT');
  assert.deepEqual(fs.readFileSync(good.report.bundle+'/COMPLETE'),complete);assert.equal(sha(fs.readFileSync(sourceOriginal)),before);assert.equal(fs.existsSync('/vault/completed/'+bad.id+'/COMPLETE'),false);
 }finally{gate(undefined,false);await s.l.stop()}
});
