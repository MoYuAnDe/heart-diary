import assert from 'node:assert/strict';
import fs from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {spawnSync} from 'node:child_process';
import test from 'node:test';
import {openDatabase} from '../src/db/worker.mjs';
import {seedCredentials} from '../src/auth/sessions.mjs';
import {backupCut,backupPack,rehearseRestore} from '../src/backup/web-worker.mjs';
import {openBackupArchive} from '../src/backup/archive.mjs';
import {verifyBundle} from '../src/backup/verify.mjs';
import Database from '../src/db/sqlite.mjs';
import {digests} from '../src/backup/policy.mjs';
import {prepareRestore} from '../src/restore/prepare.mjs';

test('Web worker preserves encrypted business data and rehearses without live source',async t=>{
  const temp=fs.mkdtempSync(join(tmpdir(),'hd-backup-rehearse-'));
  t.after(()=>fs.rmSync(temp,{recursive:true,force:true}));
  const base=join(temp,'live'),dir=join(temp,'job'),restore=join(temp,'restored');
  fs.mkdirSync(dir);fs.mkdirSync(restore);
  const publication={schemaVersion:23,dataRootId:'source',dbRelativePath:'roots/source/db/main.sqlite',
    mediaRelativePath:'roots/source/media'};
  const db=openDatabase(publication,base);
  seedCredentials(db,{admin:'synthetic excluded password',peng:'synthetic peng password',ping:'synthetic ping password'});
  const id='abcdefgh',at=Date.now();
  const overview=await backupCut({dir,base,publication,id,at});
  assert.equal(overview.schema,23);
  assert.equal(overview.counts.diary,1);
  db.close();
  fs.renameSync(base,base+'-offline');
  const key=join(temp,'identity');
  const recipient=spawnSync('age-keygen',['-o',key],{encoding:'utf8'}).stderr.trim().split(' ').at(-1);
  const result=await backupPack({dir,id,at,recipient});
  fs.copyFileSync(join(dir,'archive.age'),join(restore,'upload.age'));
  await openBackupArchive(join(dir,'archive.age'),join(temp,'inspect'),key);
  assert.equal(verifyBundle(join(temp,'inspect')).authRows,0);
  const clean=new Database(join(temp,'inspect','business.sqlite'),{readonly:true});
  assert.equal(clean.prepare('SELECT count(*) n FROM credentials').get().n,0);
  assert.equal(clean.prepare('SELECT count(*) n FROM message_stream_heads').get().n,0);
  clean.close();
  const check=await rehearseRestore({dir:restore,identityPath:key,schema:23});
  assert.equal(check.fingerprint,result.sha256);
  assert.equal(check.rehearsedSchema,23);
  const upgraded=await rehearseRestore({dir:restore,identityPath:key,schema:24});
  assert.equal(upgraded.schema,23);
  assert.equal(upgraded.rehearsedSchema,24);
  const upgradedRoot=join(temp,'schema-24');
  fs.mkdirSync(join(upgradedRoot,'control'),{recursive:true});
  const sourceBundle=join(temp,'inspect');
  const prepared=prepareRestore(upgradedRoot,sourceBundle,null,{isolated:true,schemaVersion:24});
  const migrated=new Database(join(upgradedRoot,prepared.publication.dbRelativePath),{readonly:true});
  try {
    const {sites_import_map,sites_import_runs,...old}=digests(migrated);
    assert.equal(sites_import_map.rows+sites_import_runs.rows,0);
    assert.deepEqual(old,verifyBundle(sourceBundle).manifest.businessDigests);
  } finally {migrated.close();}
  await assert.rejects(rehearseRestore({dir:restore,identityPath:key,schema:22}),/BACKUP_SCHEMA_MISMATCH/);
});
