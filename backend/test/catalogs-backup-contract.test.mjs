import test from 'node:test';
import assert from 'node:assert/strict';
import Database from '../../tools/runtime/database.mjs';
import {schemaDDL,checkSchema,businessTablesFor,digests} from '../src/backup/policy.mjs';
import {moduleDeclaration,verifyModuleBundle} from '../src/backup/modules.mjs';
import {validateContract} from '../src/protocol/contracts.mjs';

test('schema15 catalogs have a portable versioned contract while exact schema14 remains trusted',()=>{
 for(const version of [14,15]){const d=new Database(':memory:');try{
  d.exec(schemaDDL(version));assert.equal(checkSchema(d),version);
  const declaration=moduleDeclaration(version);assert.equal(declaration.includedModules.length,15);
  assert.equal(declaration.moduleSchemaVersions['entry-moods'],version===15?2:1);
  assert.equal(declaration.moduleSchemaVersions.stickers,version===15?2:1);
  assert.equal(declaration.requiredCapabilities.includes('admin-catalogs-v1'),version===15);
  assert.equal(verifyModuleBundle({...declaration,source:{schemaVersion:version}}),true);
  assert.equal(validateContract('publication',{protocolVersion:1,publicationId:'test-pub',parentPublicationId:null,dataRootId:'test-root',datasetEpoch:'test-epoch',authGeneration:'test-auth',dbRelativePath:'roots/test-root/db/main.sqlite',mediaRelativePath:'roots/test-root/media',schemaVersion:version,rootManifestSha256:'a'.repeat(64)}),true);
  if(version===15){
   for(const table of ['catalog_meta','catalog_item_meta']){assert.ok(businessTablesFor(d).includes(table));assert.ok(digests(d)[table]);}
   const original=digests(d);
   d.prepare('INSERT INTO catalog_item_meta VALUES (?,?,?,?,?,?,?)').run('mood','synthetic-legacy',null,null,null,null,JSON.stringify({unknownExtension:['保留',null]}));
   const changed=digests(d);assert.notEqual(changed.catalog_item_meta.sha256,original.catalog_item_meta.sha256);
   assert.equal(changed.catalog_item_meta.rows,original.catalog_item_meta.rows+1);
   assert.throws(()=>d.prepare('INSERT INTO catalog_item_meta VALUES (?,?,?,?,?,?,?)').run('mood','invalid-used',2,null,null,null,'{}'));
   assert.throws(()=>d.prepare('INSERT INTO catalog_meta VALUES (?,?)').run('other',1));
   assert.throws(()=>d.prepare('INSERT INTO catalog_meta VALUES (?,?)').run('global',0));
   d.exec('ALTER TABLE catalog_item_meta ADD COLUMN arbitrary_extension TEXT');
   assert.throws(()=>checkSchema(d),/UNKNOWN_SCHEMA/);
  }else assert.equal(businessTablesFor(d).includes('catalog_item_meta'),false);
 }finally{d.close()}}
});

test('schema15 production backup contract accepts actual WebP variant paths and still binds each path to its asset',()=>{
 const declaration=moduleDeclaration(15),digest={rows:0,sha256:'a'.repeat(64)};
 const manifest={protocolVersion:1,status:'complete',...declaration,backupId:'catalog-webp-contract',
  source:{rootId:'root',schemaVersion:15,cutSeq:0},database:{relativePath:'business.sqlite',bytes:1,sha256:'a'.repeat(64)},
  media:[{assetId:'asset',relativePath:'media/variants/asset/preview.webp',bytes:1,sha256:'b'.repeat(64)}],
  businessDigests:Object.fromEntries(['diary','entity_versions','entity_history','history_media','tombstones','media_links','notifications',
   'entry_moods','stickers','entry_mood_assignments','entry_orders'].map(table=>[table,digest])),
  excluded:{unattached:0,unfinished:0},rebuildVariants:[]};
 assert.equal(validateContract('backup',manifest),true);
 assert.equal(validateContract('backup',{...manifest,media:[{...manifest.media[0],relativePath:'media/variants/other/preview.webp'}]}),false);
 assert.equal(validateContract('backup',{...manifest,media:[{...manifest.media[0],relativePath:'media/variants/asset/preview.gif'}]}),false);
});
