import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {createHash} from 'node:crypto';
import {inspectNasFiles} from '../src/ops/nas-preflight.mjs';

function fixture(t){
 const root=fs.mkdtempSync(path.join(os.tmpdir(),'hd-nas-files-'));
 t.after(()=>fs.rmSync(root,{recursive:true,force:true}));
 const paths=Object.fromEntries(['runtime','publication','updates'].map(k=>[k,path.join(root,k)]));
 for(const p of Object.values(paths))fs.mkdirSync(p);
 const pub={protocolVersion:1,publicationId:'nas-test',parentPublicationId:null,dataRootId:'nas-test',datasetEpoch:'nas-test',authGeneration:'nas-test',schemaVersion:24,dbRelativePath:'roots/nas-test/db/main.sqlite',mediaRelativePath:'roots/nas-test/media',rootManifestSha256:'a'.repeat(64)};
 fs.mkdirSync(path.join(paths.runtime,'roots/nas-test/db'),{recursive:true});
 fs.mkdirSync(path.join(paths.runtime,pub.mediaRelativePath));
 fs.writeFileSync(path.join(paths.runtime,pub.dbRelativePath),'not-a-real-db');
 fs.writeFileSync(path.join(paths.publication,'current.json'),JSON.stringify(pub));
 fs.writeFileSync(path.join(paths.publication,'bootstrap.json'),JSON.stringify({peng:'synthetic-peng',ping:'synthetic-ping',admin:'synthetic-admin'}));
 const instance=createHash('sha256').update('heartdiary-data-instance:nas-test').digest('hex').slice(0,12);
 return {...paths,expectedInstance:instance,pub};
}
test('preflight validates the existing identity without returning credentials or creating files',t=>{
 const f=fixture(t), before=fs.readFileSync(path.join(f.publication,'current.json'));
 const result=inspectNasFiles(f);
 assert.equal(result.instance,f.expectedInstance);assert.equal(result.schemaVersion,24);
 assert.equal(JSON.stringify(result).includes('synthetic-admin'),false);
 assert.deepEqual(fs.readFileSync(path.join(f.publication,'current.json')),before);
});
test('published Schema 27 and 28 retain their instance identity',t=>{
 const f=fixture(t);
 for(const schemaVersion of [27,28]){
  fs.writeFileSync(path.join(f.publication,'current.json'),JSON.stringify({...f.pub,schemaVersion}));
  const result=inspectNasFiles(f);
  assert.equal(result.schemaVersion,schemaVersion);
  assert.equal(result.instance,f.expectedInstance);
 }
});
test('empty, mismatched, older and gated storage cannot become a fresh NAS instance',t=>{
 const f=fixture(t);
 assert.throws(()=>inspectNasFiles({...f,expectedInstance:'111111111111'}),/NAS_INSTANCE_MISMATCH/);
 fs.writeFileSync(path.join(f.publication,'current.json'),JSON.stringify({...f.pub,schemaVersion:23}));
 assert.throws(()=>inspectNasFiles(f),/NAS_SCHEMA_MISMATCH/);
 fs.writeFileSync(path.join(f.publication,'current.json'),JSON.stringify(f.pub));
 fs.writeFileSync(path.join(f.publication,'maintenance.json'),'{}');
 assert.throws(()=>inspectNasFiles(f),/NAS_MAINTENANCE_PRESENT/);
 fs.unlinkSync(path.join(f.publication,'maintenance.json'));
 fs.unlinkSync(path.join(f.runtime,f.pub.dbRelativePath));
 assert.throws(()=>inspectNasFiles(f),/NAS_DATABASE_REQUIRED/);
});
test('bootstrap secrets never appear in malformed-configuration errors',t=>{
 const f=fixture(t);
 fs.writeFileSync(path.join(f.publication,'bootstrap.json'),'secret-do-not-print');
 assert.throws(()=>inspectNasFiles(f),{message:'NAS_BOOTSTRAP_INVALID'});
});
