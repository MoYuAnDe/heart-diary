import fs from 'node:fs';
import path from 'node:path';
import {fork} from 'node:child_process';
import {fileURLToPath} from 'node:url';
import {identity,verifyBundle} from '../backup/verify.mjs';
import {durableJson} from '../backup/snapshot.mjs';
import {syncDir} from '../media/publish.mjs';
import {readPublication} from './descriptor.mjs';
import {instanceId} from '../admin/backup-jobs.mjs';
import {recordAdminEvent} from '../admin/audit.mjs';

const local = name=>fileURLToPath(new URL(name,import.meta.url));
function saveJob(dir,job,state,fields) {
  const file=path.join(dir,'job.json'), temp=file+'.manager';
  durableJson(temp,{...job,...fields,state,updatedAt:new Date().toISOString()},0o600);
  fs.chownSync(temp,10001,20000);
  fs.renameSync(temp,file);
  syncDir(dir);
}

// A crash never repeats a confirmed cutover. A changed publication needs operator review.
export function reconcileWebRestore(base) {
  const jobs=path.join(base,'backup-jobs');
  if(!fs.existsSync(jobs)||fs.existsSync(path.join(base,'control','maintenance.json')))return;
  const current=readPublication(base);
  for(const entry of fs.readdirSync(jobs,{withFileTypes:true})){
    if(!entry.isDirectory()||!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(entry.name))continue;
    const dir=path.join(jobs,entry.name);
    let job;
    try{job=JSON.parse(fs.readFileSync(path.join(dir,'job.json'),'utf8'));}
    catch(error){if(error.code==='ENOENT')continue;throw error;}
    if(job.kind!=='restore'||job.state!=='applying')continue;
    for(const name of ['restore-bundle','restore-bundle.zip.tmp'])fs.rmSync(path.join(dir,name),{recursive:true,force:true});
    saveJob(dir,job,'failed',{phase:'import-failed',target:instanceId(current),previousTarget:job.target,
      code:current.publicationId===job.publicationId?'BACKUP_WORKER_INTERRUPTED':'RESTORE_RESULT_REQUIRES_REVIEW'});
  }
}

function unpack(manager,dir) {
  return new Promise((resolve,reject)=>{
    const child=fork(local('./run-as.mjs'),['10001','20000',local('../backup/web-worker.mjs')],
      {stdio:['ignore','ignore','ignore','ipc']});
    const timer=setTimeout(()=>child.kill('SIGKILL'),30*60_000);
    child.once('message',message=>message.ok?resolve():reject(Error(message.code)));
    child.once('error',()=>reject(Error('BACKUP_WORKER_FAILED')));
    child.once('exit',()=>{clearTimeout(timer);reject(Error('BACKUP_WORKER_INTERRUPTED'));});
    child.send({action:'unpackRestore',input:{dir,identityPath:manager.config.backupIdentity}},error=>{
      if(error)reject(Error('BACKUP_WORKER_FAILED'));
    });
  });
}

export async function applyWebRestore(manager,{id,publicationId,fingerprint}={}) {
  if (manager.webRestore || !/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(id??'')) return;
  const current=readPublication(manager.base), dir=path.join(manager.base,'backup-jobs',id);
  const file=path.join(dir,'job.json'), uploaded=path.join(dir,'upload.age');
  const job=JSON.parse(fs.readFileSync(file,'utf8'));
  if (job.id!==id||job.kind!=='restore'||job.state!=='applying'||job.publicationId!==publicationId||
      current.publicationId!==publicationId||job.overview.fingerprint!==fingerprint) return;
  const save = (state,fields) => saveJob(dir,job,state,fields);
  const bundle=path.join(dir,'restore-bundle');
  manager.webRestore=true;
  try {
    if (identity(uploaded).sha256!==fingerprint) throw Error('BUNDLE_INTEGRITY_FAILURE');
    await unpack(manager,dir);
    verifyBundle(bundle);
    const result=await manager.restore({bundle,schemaVersion:current.schemaVersion,
      expectedPublication:publicationId,expectedTargetDigest:job.impact.targetDigest,webJobId:id,
      auditRestore:(db,publication)=>recordAdminEvent(db,publication,{}, {eventType:'BACKUP_RESTORE_COMPLETED',actor:job.actor,
        targetType:'backup_job',targetId:id,result:'success'},Date.now())});
    save('applied',{phase:'import-complete',target:instanceId(result.publication),previousTarget:job.target,
      protectionId:result.protectionId,reauthenticationRequired:true});
  } catch(error) {
    let after;
    try{after=readPublication(manager.base);}catch{}
    const stillOriginal=after?.publicationId===publicationId;
    if(stillOriginal&&manager.webGatedJob===id) {
      try {
        await manager.launchApi();
        fs.unlinkSync(path.join(manager.base,'control','maintenance.json'));
        syncDir(path.join(manager.base,'control'));
      } catch {}
    }
    save('failed',{phase:'import-failed',...(!stillOriginal&&after?{target:instanceId(after),previousTarget:job.target}:{}),code:!stillOriginal?'RESTORE_RESULT_REQUIRES_REVIEW':
      /^[A-Z][A-Z0-9_]{2,64}$/.test(error.message)?error.message:'RESTORE_FAILED'});
  } finally {
    fs.rmSync(bundle,{recursive:true,force:true});
    manager.webRestore=false;
    manager.webGatedJob=null;
  }
}
