import assert from 'node:assert/strict';
import fs from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import test from 'node:test';
import {openDatabase} from '../src/db/worker.mjs';
import {planSitesMerge,commitSitesMerge} from '../src/import/sites-merge.mjs';
import {closure} from '../src/backup/closure.mjs';
const source='sites-heart-diary-legacy';
const entry=(id,text='old diary')=>({id,date:'2025-04-09',time:'10:02',text,why:'',author:0,authorRole:'peng',mood:'平静'});
const data=entries=>({diary:{payload:{entries}},entryComments:[]});
test('merge preserves dates and identity, refuses stale preview and never recreates a tombstone',t=>{
  const base=fs.mkdtempSync(join(tmpdir(),'hd-sites-merge-'));
  let db;
  t.after(()=>{db?.close();fs.rmSync(base,{recursive:true,force:true});});
  db=openDatabase({schemaVersion:24,dataRootId:'fixture',dbRelativePath:'db.sqlite'},base);
  const input={source,data:data([entry('source-a'),entry('source-b'),{...entry('deleted'),removed:true,deletedAt:'2025-05-10T00:00:00Z'}]),files:[]};
  const planned=planSitesMerge(db,input);
  assert.equal(planned.preview.counts.add,3);
  const result=commitSitesMerge(db,planned,[],{jobId:'job-a',source,fingerprint:'a'.repeat(64),at:Date.now()});
  assert.equal(result.added,3);
  assert.equal(JSON.parse(db.prepare('SELECT payload FROM diary').get().payload).entries.length,2);
  assert.equal(db.prepare('SELECT count(*) n FROM notifications').get().n,0);
  assert.equal(db.prepare('SELECT count(*) n FROM tombstones').get().n,1);
  assert.equal(closure(db).assets.length,0);
  const replay=planSitesMerge(db,input);
  assert.equal(replay.preview.counts.skip,2);
  assert.equal(replay.preview.counts.tombstone,1);
  const changed=planSitesMerge(db,{...input,data:data([entry('source-a','changed upstream')])});
  assert.equal(changed.preview.counts.conflict,1);
  const stale=planSitesMerge(db,{...input,data:data([entry('later')])});
  db.prepare('UPDATE diary SET version=version+1').run();
  assert.throws(()=>commitSitesMerge(db,stale,[],{jobId:'job-stale',source,fingerprint:'b'.repeat(64),at:Date.now()}),/BACKUP_TARGET_CHANGED/);
});

test('a proven different source ID can coexist; an uncertain collision remains a conflict',t=>{
  const base=fs.mkdtempSync(join(tmpdir(),'hd-sites-collision-'));
  const db=openDatabase({schemaVersion:24,dataRootId:'fixture',dbRelativePath:'db.sqlite'},base);
  t.after(()=>{db.close();fs.rmSync(base,{recursive:true,force:true});});
  const entries=[{...entry('known'),owner_role:'peng',legacyMetadata:{sitesSourceId:'another-source-id'}},
    {...entry('uncertain'),owner_role:'peng'}];
  db.prepare('UPDATE diary SET payload=?').run(JSON.stringify({entries}));
  for(const e of entries)db.prepare("INSERT INTO entity_versions VALUES ('couple-lab','entry',?,1,0)").run(e.id);
  const plan=planSitesMerge(db,{source,data:data([entry('known'),entry('uncertain')]),files:[]});
  assert.equal(plan.preview.counts.add,1);
  assert.equal(plan.preview.counts.conflict,1);
  assert.notEqual(plan.entries[0].entry.id,'known');
});
