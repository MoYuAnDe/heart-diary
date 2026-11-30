import test from 'node:test';
import assert from 'node:assert/strict';
import Database from '../../tools/runtime/database.mjs';
import {schemaDDL,checkSchema,policy,rows} from '../src/backup/policy.mjs';
import {closure} from '../src/backup/closure.mjs';
import {executeCommand} from '../src/commands/execute.mjs';
import {convertQuestions,insertQuestionBundle} from '../src/db/migrations/008-questions.mjs';

const ctx={role:'peng',deviceId:'synthetic1035-device',datasetEpoch:'synthetic1035-epoch'},now=1793764800000;
const run=(db,operationId,payload,expectedRevision,suffix='',method='POST')=>executeCommand(db,ctx,{operationId,deviceId:ctx.deviceId,datasetEpoch:ctx.datasetEpoch,expectedRevision,payload},method,'/api/v1/entries/synthetic1035-A'+suffix,now,()=>false);
function seed(version){const db=new Database(':memory:');db.exec(schemaDDL(version));db.pragma('foreign_keys=ON');db.prepare('INSERT INTO dataset_meta VALUES (?,?)').run('synthetic1035-root',version);db.prepare('INSERT INTO diary VALUES (?,?,0)').run('couple-lab',JSON.stringify({entries:[{id:'synthetic1035-A',owner_role:'peng',date:'2026-11-04',text:'synthetic1035-secret'}]}));db.prepare('INSERT INTO entity_versions VALUES (?,?,?,?,?)').run('couple-lab','entry','synthetic1035-A',1,now);if(version>=9)insertQuestionBundle(db,convertQuestions({diary:{entries:[]}}));if(version>=15)db.prepare("INSERT INTO catalog_meta VALUES ('global',1)").run();return db}

test('schema1 and16 backup closure admit explicit purge markers and retain them through policy-column copy',()=>{
 for(const version of [1,16]){const db=seed(version);try{closure(db);run(db,'synthetic1035-delete',{entryId:'synthetic1035-A'},1,'','DELETE');closure(db);const historical=db.serialize();run(db,'synthetic1035-purge',{entryId:'synthetic1035-A',confirm:'这个操作无法撤销。'},2,'/purge');closure(db);assert.equal(checkSchema(db),version);
  const old=new Database(historical);try{closure(old);assert.equal(old.prepare('SELECT count(*) n FROM entity_history').get().n,1);assert.ok(old.prepare('SELECT snapshot_json FROM entity_history').get().snapshot_json.includes('synthetic1035-secret'))}finally{old.close()}
  const copied=new Database(':memory:');try{copied.exec(schemaDDL(version));for(const table of ['diary','entity_versions','tombstones'])for(const row of rows(db,table)){const columns=policy[table].split(' ');copied.prepare('INSERT INTO '+table+' ('+columns.join(',')+') VALUES ('+columns.map(()=>'?').join(',')+')').run(...columns.map(k=>row[k]))}if(version>=9)insertQuestionBundle(copied,convertQuestions({diary:{entries:[]}}));if(version>=15)copied.prepare("INSERT INTO catalog_meta VALUES ('global',1)").run();copied.prepare('INSERT INTO dataset_meta VALUES (?,?)').run('synthetic1035-restored-root',version);closure(copied);assert.equal(copied.prepare("SELECT revision FROM entity_versions WHERE entity_type='entry_purge'").get().revision,3);assert.equal(copied.prepare('SELECT count(*) n FROM entity_history').get().n,0);
   assert.equal(run(copied,'synthetic1035-after-restore',{entryId:'synthetic1035-A',confirm:'这个操作无法撤销。'},2,'/purge').result.purged,true);
   assert.throws(()=>run(copied,'synthetic1035-late-restore',{entryId:'synthetic1035-A'},2,'/restore'),e=>e.status===409&&e.code==='ENTRY_PURGED');
  }finally{copied.close()}
 }finally{db.close()}}
});

test('backup closure rejects counterfeit or partial purge markers and any surviving purged content',()=>{
 const db=seed(1);try{run(db,'synthetic1035-delete',{entryId:'synthetic1035-A'},1,'','DELETE');run(db,'synthetic1035-purge',{entryId:'synthetic1035-A',confirm:'这个操作无法撤销。'},2,'/purge');const bytes=db.serialize();
  for(const mutation of [
   "UPDATE entity_versions SET entity_type='entry'",
   "UPDATE tombstones SET entity_type='entry'",
   'UPDATE entity_versions SET revision=2',
   "UPDATE tombstones SET restored_revision=3",
   "UPDATE diary SET payload='{\"entries\":[{\"id\":\"synthetic1035-A\",\"owner_role\":\"peng\",\"date\":\"2026-11-04\",\"text\":\"resurrected\"}]}'",
   "INSERT INTO entity_history VALUES ('synthetic1035-history','couple-lab','entry','synthetic1035-A',1,2,'peng','synthetic1035-other',0,'{}')",
   "UPDATE diary SET payload=json_set(payload,'$.entryMigration',json('{\"sourcePayload\":{\"entries\":[{\"id\":\"synthetic1035-A\",\"text\":\"leftover-source\"}]}}'))"
  ]){const bad=new Database(bytes);try{bad.exec(mutation);assert.throws(()=>closure(bad),/BUSINESS_RELATION_FAILURE/,mutation)}finally{bad.close()}}
 }finally{db.close()}
});
