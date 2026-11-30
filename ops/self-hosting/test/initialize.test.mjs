import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import {spawnSync} from 'node:child_process';
import {fileURLToPath} from 'node:url';
import {prepare} from '../initialize.mjs';

function directory(t) {
  const parent = fs.mkdtempSync(path.join(os.tmpdir(),'heart-diary-init-'));
  t.after(() => fs.rmSync(parent,{recursive:true,force:true}));
  return path.join(parent,'instance');
}

test('a new instance requires an explicit HTTPS origin without creating a template', t => {
  const root=directory(t);
  assert.throws(() => prepare({root,localTest:true}), {message:'HTTPS_ORIGIN_REQUIRED'});
  assert.equal(fs.existsSync(root), false);
  for (const origin of ['http://diary.example.com','https://diary.example.com/admin',
    'https://user:password@diary.example.com','https://diary.example.com?x=1']) {
    assert.throws(() => prepare({root,origin,localTest:true}), {message:'HTTPS_ORIGIN_REQUIRED'});
    assert.equal(fs.existsSync(root), false);
  }
});

test('pre-existing files are never removed or rewritten by initialization', t => {
  const root=directory(t);
  fs.mkdirSync(root);
  const original=Buffer.from('existing-database-and-credentials');
  fs.writeFileSync(path.join(root,'keep.sqlite'),original);
  assert.throws(() => prepare({root,origin:'https://diary.example.com',localTest:true}),
    {message:'DESTINATION_NOT_EMPTY'});
  assert.deepEqual(fs.readFileSync(path.join(root,'keep.sqlite')),original);
  assert.deepEqual(fs.readdirSync(root),['keep.sqlite']);
});

test('interrupted initialization remains closed and preserves its staged secrets', t => {
  const root=directory(t);
  fs.mkdirSync(path.join(root,'.initializing'),{recursive:true});
  fs.writeFileSync(path.join(root,'.initializing','secret'),'retain-me');
  assert.throws(() => prepare({root,origin:'https://diary.example.com',localTest:true}),
    {message:'PREPARE_INCOMPLETE'});
  assert.equal(fs.readFileSync(path.join(root,'.initializing','secret'),'utf8'),'retain-me');
});

test('a symlink destination cannot redirect instance creation into another directory', t => {
  const root=directory(t), target=path.join(path.dirname(root),'target');
  fs.mkdirSync(target);
  fs.symlinkSync(target,root);
  assert.throws(() => prepare({root,origin:'https://diary.example.com',localTest:true}),
    {message:'SYMLINK_REJECTED'});
  assert.deepEqual(fs.readdirSync(target),[]);
});

test('an invalid ready marker cannot rotate existing bootstrap credentials', t => {
  const root=directory(t);
  fs.mkdirSync(path.join(root,'config'),{recursive:true});
  fs.mkdirSync(path.join(root,'publication'));
  fs.writeFileSync(path.join(root,'config','instance.json'),'{}');
  fs.writeFileSync(path.join(root,'publication','bootstrap.json'),'retained-secret');
  assert.throws(() => prepare({root,origin:'https://diary.example.com',localTest:true}),
    {message:'INSTANCE_CONFIGURATION_INVALID'});
  assert.equal(fs.readFileSync(path.join(root,'publication','bootstrap.json'),'utf8'),'retained-secret');
});

test('a failed key generation leaves an incomplete instance that a retry cannot reset',t=>{
  const root=directory(t);
  const cli=fileURLToPath(new URL('../initialize.mjs',import.meta.url));
  const args=[cli,'prepare','--root',root,'--origin','https://diary.example.com','--local-test'];
  const failed=spawnSync(process.execPath,args,{env:{...process.env,PATH:path.dirname(root)},encoding:'utf8'});
  assert.equal(failed.status,1);
  assert.equal(JSON.parse(failed.stderr).code,'AGE_KEYGEN_REQUIRED');
  assert.equal(fs.existsSync(path.join(root,'config','instance.json')),false);
  const before=fs.readdirSync(root,{recursive:true}).sort();
  const retry=spawnSync(process.execPath,[...args,'--backup-recipient',
    'age1qyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqs3290gq'],{encoding:'utf8'});
  assert.equal(retry.status,1);
  assert.equal(JSON.parse(retry.stderr).code,'PREPARE_INCOMPLETE');
  assert.deepEqual(fs.readdirSync(root,{recursive:true}).sort(),before);
});
