import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import {inventoryTree,backupName,backupDirectories} from '../src/ops/nas-cold-backup.mjs';

test('cold backup inventory detects byte changes and rejects symlink escapes',t=>{
 const root=fs.mkdtempSync(path.join(os.tmpdir(),'nas-backup-'));
 t.after(()=>fs.rmSync(root,{recursive:true,force:true}));
 fs.mkdirSync(path.join(root,'runtime'));fs.writeFileSync(path.join(root,'runtime','db'),'AAA');
 const first=inventoryTree(root,['runtime']);
 fs.writeFileSync(path.join(root,'runtime','db'),'BBB');
 assert.notDeepEqual(inventoryTree(root,['runtime']),first);
 fs.mkdirSync(path.join(root,'runtime','backups'));
 assert.throws(()=>inventoryTree(root,['runtime'],path.join(root,'runtime','backups')),/NAS_BACKUP_DESTINATION_OVERLAP/);
 if(process.platform!=='win32'){
  fs.symlinkSync('/tmp',path.join(root,'runtime','escape'));
  assert.throws(()=>inventoryTree(root,['runtime']),/NAS_BACKUP_UNSAFE_FILE/);
 }
});
test('backup names have no local-clock ambiguity or path traversal',()=>{
 assert.match(backupName('2026-11-13T12:00:00.000Z','0123456789ab'),/^heart-diary-0123456789ab-20261113T120000000Z-[a-f0-9-]+\.tar\.age$/);
 assert.throws(()=>backupName('2026-11-13T12:00:00.000Z','../wrong'),/NAS_INSTANCE_REQUIRED/);
});
test('a self-hosted cold backup includes instance configuration and managed APKs, with the age private key kept separately',t=>{
 const root=fs.mkdtempSync(path.join(os.tmpdir(),'self-host-backup-'));
 t.after(()=>fs.rmSync(root,{recursive:true,force:true}));
 assert.deepEqual(backupDirectories(root),['runtime','publication','updates','vault']);
 for(const name of ['config','apk-management','secrets'])fs.mkdirSync(path.join(root,name));
 assert.deepEqual(backupDirectories(root),['runtime','publication','updates','vault','config','apk-management']);
 assert.equal(backupDirectories(root).includes('secrets'),false);
});
