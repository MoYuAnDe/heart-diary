import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {createHash} from 'node:crypto';
import {execFileSync} from 'node:child_process';
import test from 'node:test';
import Database from '../../../backend/src/db/sqlite.mjs';
import {passwordMatches} from '../../../backend/src/auth/sessions.mjs';
import {prepare,inspect} from '../initialize.mjs';

// A synthetic public age recipient. It is never used for real backups.
const recipient='age1qyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqs3290gq';
function instance(t) {
  const parent=fs.mkdtempSync(path.join(os.tmpdir(),'heart-diary-fresh-'));
  t.after(() => {
    for (const entry of fs.readdirSync(parent,{recursive:true,withFileTypes:true}))
      if(entry.isDirectory()) fs.chmodSync(path.join(entry.parentPath,entry.name),0o700);
    fs.rmSync(parent,{recursive:true,force:true});
  });
  return path.join(parent,'instance');
}
const options=root=>({root,origin:'https://diary.example.com',backupRecipient:recipient,localTest:true});
const read=file=>JSON.parse(fs.readFileSync(file,'utf8'));
const hash=file=>createHash('sha256').update(fs.readFileSync(file)).digest('hex');

test('fresh initialization creates an empty real Schema28 instance with unique usable credentials',t=>{
  const root=instance(t), info=prepare(options(root));
  assert.equal(info.schemaVersion,28);
  assert.equal(info.state,'ready');
  const publication=read(path.join(root,'publication/current.json'));
  const credentials=read(path.join(root,'publication/bootstrap.json'));
  const db=new Database(path.join(root,'runtime',publication.dbRelativePath),{readonly:true});
  try {
    assert.equal(db.prepare('SELECT schema_version FROM dataset_meta').get().schema_version,28);
    assert.equal(db.pragma('quick_check',{simple:true}),'ok');
    assert.deepEqual(db.pragma('foreign_key_check'),[]);
    assert.deepEqual(JSON.parse(db.prepare('SELECT payload FROM diary').get().payload),{entries:[]});
    for(const table of ['profiles','relationship_settings','auth_installations','events','wishes','diary_entry_cities','album_photos'])
      assert.equal(db.prepare(`SELECT count(*) n FROM ${table}`).get().n,0,table);
    for(const role of ['peng','ping','admin']) {
      assert.match(credentials[role],/^[a-f0-9]{64}$/);
      assert.equal(passwordMatches(credentials[role],db.prepare('SELECT * FROM credentials WHERE role=?').get(role)),true);
      assert.equal(JSON.stringify(info).includes(credentials[role]),false);
    }
    assert.equal(new Set(Object.values(credentials)).size,3);
  } finally {db.close();}
  assert.equal(inspect(root).schemaVersion,28);
  assert.deepEqual(fs.readdirSync(path.join(root,'updates')),[]);
  assert.deepEqual(fs.readdirSync(path.join(root,'apk-management')),[]);
  const otherRoot=instance(t), other=prepare(options(otherRoot));
  assert.notEqual(other.expectedInstance,info.expectedInstance);
  assert.notDeepEqual(read(path.join(root,'publication/bootstrap.json')),
    read(path.join(otherRoot,'publication/bootstrap.json')));
});

test('repeated initialization preserves changed database data, credentials and instance identity',t=>{
  const root=instance(t), info=prepare(options(root));
  const publication=read(path.join(root,'publication/current.json'));
  const file=path.join(root,'runtime',publication.dbRelativePath);
  const db=new Database(file);
  try {
    db.prepare('INSERT INTO profiles VALUES (?,?,NULL,1,1)').run('peng','我的名字');
    db.prepare("UPDATE credentials SET password_hash=? WHERE role='admin'").run('c'.repeat(64));
    db.pragma('wal_checkpoint(TRUNCATE)');
  } finally {db.close();}
  const watched=['config/instance.json','publication/current.json','publication/bootstrap.json'];
  const before=Object.fromEntries(watched.map(name=>[name,hash(path.join(root,name))]));
  const databaseBefore=hash(file);
  const repeated=prepare(options(root));
  assert.equal(repeated.expectedInstance,info.expectedInstance);
  assert.equal(hash(file),databaseBefore);
  for(const name of watched) assert.equal(hash(path.join(root,name)),before[name],name);
  assert.throws(()=>prepare({...options(root),origin:'https://other.example.com'}),
    {message:'EXISTING_CONFIGURATION_MISMATCH'});
  assert.equal(hash(file),databaseBefore);
});

test('HTTPS on an explicitly chosen private network hostname remains supported',t=>{
  const root=instance(t);
  assert.equal(prepare({...options(root),origin:'https://diary.home.arpa'}).origin,'https://diary.home.arpa');
});

test('default initialization generates an independent age key and never rotates or exposes it on retry',t=>{
  const root=instance(t), info=prepare({...options(root),backupRecipient:undefined});
  const key=path.join(root,'secrets/backup-identity.age');
  const bytes=fs.readFileSync(key);
  assert.equal(execFileSync('age-keygen',['-y',key],{encoding:'utf8'}).trim(),info.backupRecipient);
  assert.equal(fs.statSync(key).mode & 0o777,0o600);
  assert.equal(JSON.stringify(info).includes('AGE-SECRET-KEY-'),false);
  const repeated=prepare({...options(root),backupRecipient:undefined});
  assert.equal(repeated.backupRecipient,info.backupRecipient);
  assert.deepEqual(fs.readFileSync(key),bytes);
});

test('a full check rejects a different caller UID before SQLite can create WAL or SHM files',t=>{
  const root=instance(t);
  prepare(options(root));
  const publication=read(path.join(root,'publication/current.json'));
  const file=path.join(root,'runtime',publication.dbRelativePath);
  const db=new Database(file);
  try {db.pragma('wal_checkpoint(TRUNCATE)');} finally {db.close();}
  const directory=path.dirname(file), before=fs.readdirSync(directory).sort();
  assert.deepEqual(before,['main.sqlite']);
  // The filesystem remains real; only the caller identity at the permission
  // boundary is varied, because an ordinary host test cannot change its UID.
  const uid=t.mock.method(process,'getuid',()=>fs.statSync(file).uid+1);
  try {
    assert.throws(()=>inspect(root),{message:'DATABASE_CHECK_REQUIRES_DATA_OWNER'});
    assert.deepEqual(fs.readdirSync(directory).sort(),before);
    assert.equal(inspect(root,{checkDatabase:false}).databaseChecked,false);
  } finally {uid.mock.restore();}
  assert.equal(inspect(root).databaseChecked,true);
});
