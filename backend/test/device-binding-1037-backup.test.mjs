import test from 'node:test';
import assert from 'node:assert/strict';
import Database from '../../tools/runtime/database.mjs';
import {schemaDDL,checkSchema,excludedTables,businessTablesFor,digests} from '../src/backup/policy.mjs';
import {migrateDeviceBinding,rollbackDeviceBinding} from '../src/db/migrations/016-device-binding.mjs';
import {moduleDeclaration} from '../src/backup/modules.mjs';
import {validateContract} from '../src/protocol/contracts.mjs';

test('schema16 stays frozen and incremental migration has the exact approved schema17 shape',()=>{
 const db=new Database(':memory:');try{db.exec(schemaDDL(16));assert.equal(checkSchema(db),16);migrateDeviceBinding(db);assert.equal(checkSchema(db),17);rollbackDeviceBinding(db);assert.equal(checkSchema(db),16);}finally{db.close();}
});
test('schema17 device keys, challenges and reset proofs are runtime data excluded from business backups',()=>{
 const db=new Database(':memory:');try{db.exec(schemaDDL(17));assert.equal(checkSchema(db),17);
  for(const table of ['auth_installations','auth_device_challenges']){assert.ok(excludedTables.includes(table));assert.equal(businessTablesFor(db).includes(table),false);assert.equal(Object.hasOwn(digests(db),table),false);}
  assert.deepEqual({...moduleDeclaration(17),sourceSchemaVersion:16},moduleDeclaration(16));
  const p={protocolVersion:1,publicationId:'isolated-pub',parentPublicationId:null,dataRootId:'isolated-root',datasetEpoch:'isolated-epoch',authGeneration:'isolated-auth',dbRelativePath:'roots/isolated-root/db/main.sqlite',mediaRelativePath:'roots/isolated-root/media',schemaVersion:17,rootManifestSha256:'a'.repeat(64)};
  assert.equal(validateContract('publication',p),true);
  db.exec('CREATE INDEX unknown1037 ON auth_installations(state)');assert.throws(()=>checkSchema(db),/UNKNOWN_SCHEMA/);
 }finally{db.close();}
});
