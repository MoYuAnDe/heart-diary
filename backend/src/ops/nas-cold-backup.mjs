import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {createHash,randomUUID} from 'node:crypto';
import {spawn} from 'node:child_process';
import {pipeline} from 'node:stream/promises';
import {inspectNasFiles} from './nas-preflight.mjs';

function hashFile(file){
 const hash=createHash('sha256'), buffer=Buffer.alloc(1024*1024), fd=fs.openSync(file,'r');
 try{let count;while((count=fs.readSync(fd,buffer,0,buffer.length,null))>0)hash.update(buffer.subarray(0,count));}
 finally{fs.closeSync(fd);}
 return hash.digest('hex');
}
export function inventoryTree(root,names,forbiddenDirectory){
 const items=[];
 const forbidden=forbiddenDirectory?fs.statSync(forbiddenDirectory):null;
 function visit(relative){
  const file=path.join(root,relative), stat=fs.lstatSync(file);
  if(forbidden&&stat.isDirectory()&&stat.dev===forbidden.dev&&stat.ino===forbidden.ino)throw Error('NAS_BACKUP_DESTINATION_OVERLAP');
  if(stat.isSymbolicLink()||!stat.isDirectory()&&!stat.isFile())throw Error('NAS_BACKUP_UNSAFE_FILE');
  if(stat.isDirectory()){for(const name of fs.readdirSync(file).sort())visit(path.join(relative,name));}
  else items.push({path:relative.split(path.sep).join('/'),bytes:stat.size,sha256:hashFile(file),mode:stat.mode&0o777,uid:stat.uid,gid:stat.gid});
 }
 for(const name of names)visit(name);
 return items;
}
export function backupName(at,instance){
 if(!/^[a-f0-9]{12}$/.test(instance??''))throw Error('NAS_INSTANCE_REQUIRED');
 return `heart-diary-${instance}-${new Date(at).toISOString().replace(/[-:.]/g,'')}-${randomUUID()}.tar.age`;
}
function completion(child,code){return new Promise((resolve,reject)=>{
 child.once('error',()=>reject(Error(code)));child.once('close',status=>status===0?resolve():reject(Error(code)));
});}
function sync(file){const fd=fs.openSync(file,'r');try{fs.fsyncSync(fd);}finally{fs.closeSync(fd);}}

export function backupDirectories(source){
 const names=['runtime','publication','updates','vault'];
 for(const name of ['config','apk-management'])if(fs.existsSync(path.join(source,name)))names.push(name);
 return names;
}

export async function coldBackup(env=process.env){
 if(env.NAS_OFFLINE_BACKUP!=='confirmed-stopped')throw Error('NAS_STOP_CONFIRMATION_REQUIRED');
 const {validRecipient}=await import('../backup/archive.mjs');
 if(!validRecipient(env.HEART_DIARY_BACKUP_RECIPIENT))throw Error('NAS_BACKUP_RECIPIENT_REQUIRED');
 const source='/source',names=backupDirectories(source);
 const checked=inspectNasFiles({runtime:source+'/runtime',publication:source+'/publication',updates:source+'/updates',expectedInstance:env.HEART_DIARY_EXPECTED_INSTANCE});
 const before=inventoryTree(source,names,'/backups');
 const total=before.reduce((sum,item)=>sum+item.bytes,0), space=fs.statfsSync('/backups');
 if(space.bavail*space.bsize<total*1.05+64*1024**2)throw Error('NAS_BACKUP_SPACE_REQUIRED');
 const createdAt=new Date().toISOString(), name=backupName(createdAt,checked.instance);
 const target=path.join('/backups',name), partial=target+'.partial';
 const metadata={format:'heart-diary-nas-cold-v1',createdAt,instance:checked.instance,schemaVersion:checked.schemaVersion,files:before};
 fs.writeFileSync('/tmp/nas-backup-manifest.json',JSON.stringify(metadata),{mode:0o600,flag:'wx'});
 const tar=spawn('tar',['--numeric-owner','-cf','-','-C',source,...names,'-C','/tmp','nas-backup-manifest.json'],{stdio:['ignore','pipe','ignore']});
 const age=spawn('age',['-r',env.HEART_DIARY_BACKUP_RECIPIENT,'-o',partial],{stdio:['pipe','ignore','ignore']});
 const tarDone=completion(tar,'NAS_TAR_FAILED'), ageDone=completion(age,'NAS_ENCRYPT_FAILED');
 try{
  await Promise.all([tarDone,ageDone,pipeline(tar.stdout,age.stdin)]);
  if(JSON.stringify(before)!==JSON.stringify(inventoryTree(source,names,'/backups')))throw Error('NAS_SOURCE_CHANGED_DURING_BACKUP');
  fs.chmodSync(partial,0o600);sync(partial);
  const sha256=hashFile(partial);fs.renameSync(partial,target);sync('/backups');
  fs.writeFileSync(target+'.sha256',sha256+'  '+name+'\n',{flag:'wx',mode:0o600});sync(target+'.sha256');sync('/backups');
  return {ok:true,file:name,sha256,instance:checked.instance,schemaVersion:checked.schemaVersion,createdAt,bytes:fs.statSync(target).size};
 }finally{
  if(tar.exitCode===null)tar.kill();if(age.exitCode===null)age.kill();
  await Promise.allSettled([tarDone,ageDone]);
  // Retain a failed partial for diagnosis; it is never a completed backup.
 }
}
if(process.argv[1]&&path.resolve(process.argv[1])===fileURLToPath(import.meta.url)){
 try{console.log(JSON.stringify(await coldBackup()));}
 catch(error){console.error(JSON.stringify({ok:false,code:/^[A-Z][A-Z_]+$/.test(error.message)?error.message:'NAS_BACKUP_FAILED'}));process.exitCode=1;}
}
