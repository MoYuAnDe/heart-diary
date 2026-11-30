import fs from 'node:fs';
import {spawn} from 'node:child_process';
import {fileURLToPath} from 'node:url';
import {pipeline} from 'node:stream/promises';
import {Transform} from 'node:stream';
import {dirname} from 'node:path';
import {syncDir} from '../media/publish.mjs';

const zip = fileURLToPath(new URL('./archive.py', import.meta.url));
export const maxArchiveBytes = 8 * 1024**3;
export const validRecipient = value => typeof value === 'string' && /^age1[023456789acdefghjklmnpqrstuvwxyz]{58}$/.test(value);
export function backupArchiveName(id, at) {
  const time = new Date(at + 8*3600000).toISOString();
  return '心动日记_完整备份_' + time.slice(0,10) + '_' + time.slice(11,19).replaceAll(':','') + '_' + id.slice(0,8) + '.zip.age';
}

export function diskBudget(directory, needed) {
  const {bsize,bavail} = fs.statfsSync(directory);
  if (needed + 32*1024**2 > bsize*bavail) throw Error('BACKUP_SPACE_REQUIRED');
}

export function limitBytes(limit) {
  let total = 0;
  return new Transform({transform(chunk,_encoding,cb) {
    total += chunk.length;
    cb(total > limit ? Error('ARCHIVE_TOO_LARGE') : null,chunk);
  }});
}

export function runTool(command,args,code) {
  return new Promise((resolve,reject) => {
    const child = spawn(command,args,{stdio:'ignore',timeout:30*60_000});
    child.once('error',() => reject(Error(code)));
    child.once('close',status => status === 0 ? resolve() : reject(Error(status === 3 && command === 'python3' ? 'BACKUP_SPACE_REQUIRED' : code)));
  });
}

export async function archiveBundle(bundle, file, recipient) {
  if (!validRecipient(recipient)) throw Error('BACKUP_RECIPIENT_REQUIRED');
  const plain = file+'.zip.tmp', encrypted = file+'.partial';
  try {
    await runTool('python3',['-B',zip,'pack',bundle,plain],'ARCHIVE_INVALID');
    await runTool('age',['-r',recipient,'-o',encrypted,plain],'BACKUP_ENCRYPT_FAILED');
    fs.chmodSync(encrypted,0o600);
    const fd=fs.openSync(encrypted,'r');
    try{fs.fsyncSync(fd);}finally{fs.closeSync(fd);}
    fs.renameSync(encrypted,file);
    syncDir(dirname(file));
  } finally {
    for (const path of [plain,encrypted]) fs.rmSync(path,{force:true});
  }
}

export async function openBackupArchive(file, output, identity) {
  if (!identity) throw Error('BACKUP_RECOVERY_KEY_REQUIRED');
  const plain = output+'.zip.tmp';
  const size = fs.statSync(file).size;
  if (size > maxArchiveBytes) throw Error('ARCHIVE_TOO_LARGE');
  diskBudget(dirname(output),size);
  const child = spawn('age',['-d','-i',identity,file],{stdio:['ignore','pipe','ignore'],timeout:30*60_000});
  const exited = new Promise((resolve,reject) => {
    child.once('error',() => reject(Error('BACKUP_DECRYPT_FAILED')));
    child.once('close',status => status === 0 ? resolve() : reject(Error('BACKUP_DECRYPT_FAILED')));
  });
  try {
    await Promise.all([exited,pipeline(child.stdout,limitBytes(maxArchiveBytes),fs.createWriteStream(plain,{flags:'wx',mode:0o600}))]);
    await runTool('python3',['-B',zip,'extract',plain,output],'ARCHIVE_INVALID');
  } finally {
    if (child.exitCode === null) child.kill();
    await exited.catch(()=>{});
    fs.rmSync(plain,{force:true});
  }
}
