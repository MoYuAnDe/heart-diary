import assert from 'node:assert/strict';
import fs from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import test from 'node:test';
import {openDatabase} from '../src/db/worker.mjs';
import {seedCredentials} from '../src/auth/sessions.mjs';
import {runBackupWorker} from '../src/admin/backup-jobs.mjs';

test('backup worker delivers a successful result over IPC before disconnecting',async t=>{
  const temp=fs.mkdtempSync(join(tmpdir(),'hd-backup-worker-ipc-'));
  let db;
  t.after(()=>{
    db?.close();
    fs.rmSync(temp,{recursive:true,force:true});
  });
  const base=join(temp,'live'),dir=join(temp,'job');
  fs.mkdirSync(dir,{recursive:true});
  const publication={schemaVersion:23,dataRootId:'source',
    dbRelativePath:'roots/source/db/main.sqlite',mediaRelativePath:'roots/source/media'};
  db=openDatabase(publication,base);
  seedCredentials(db,{admin:'synthetic admin password',peng:'synthetic peng password',ping:'synthetic ping password'});

  const result=await runBackupWorker('backupCut',{
    dir,base,publication,id:'ipc-backup-test',at:Date.now()
  });

  assert.equal(result.schema,23);
  assert.equal(result.counts.diary,1);
  assert.ok(fs.existsSync(join(dir,'bundle','manifest.json')));
});

test('backup worker delivers structured errors over IPC before disconnecting',async()=>{
  await assert.rejects(
    runBackupWorker('unknown-diagnostic-action',{}),
    error=>error.message==='BACKUP_JOB_FAILED'
  );
});

test('the Sites worker reports archive validation before an incomplete upload fails',async t=>{
  const dir=fs.mkdtempSync(join(tmpdir(),'hd-sites-worker-phase-'));
  t.after(()=>fs.rmSync(dir,{recursive:true,force:true}));
  fs.mkdirSync(join(dir,'sites-upload'));
  const phases=[];
  await assert.rejects(runBackupWorker('sitesCheck',{dir},phase=>phases.push(phase)),/SITES_MANIFEST_REQUIRED/);
  assert.deepEqual(phases,['unpacking']);
});
