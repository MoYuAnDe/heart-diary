import {backupSourceRoot,executableEnvironment,loadRuntimeConfig,mounts,recoveryApiEnvironment} from '../config/runtime.mjs';
import fs from 'node:fs';import {fork,spawnSync} from 'node:child_process';import {once} from 'node:events';import {fileURLToPath} from 'node:url';
import Database from '../db/sqlite.mjs';import {verifyBundle,identity} from '../backup/verify.mjs';import {digests,hash} from '../backup/policy.mjs';import {durableJson} from '../backup/snapshot.mjs';import {syncDir} from '../media/publish.mjs';import {runtimeBase,readPublication} from './descriptor.mjs';import {validateRoot,validateStartup} from './startup.mjs';import {prepareRestore,newId} from './prepare.mjs';import {publishPrepared} from './publish.mjs';
import {acquireCoordination} from '../backup/coordination.mjs';
import {assertCorruptPreservation,snapshotCorruptDescriptor} from './preservation.mjs';
import {applyWebRestore} from './web-restore.mjs';
import {restoreTargetDigest} from '../admin/backup-jobs.mjs';
const modulePath=n=>fileURLToPath(new URL(n,import.meta.url));
export class RecoveryManager {
 constructor(base,hooks={}){this.base=runtimeBase(base);this.hooks=hooks;this.api=null;this.pending=new Map();this.busy=false}
 async phase(point,details){await this.hooks.phase?.(point,details)}
 async start(){this.config=loadRuntimeConfig(process.env,{recoveryBase:this.base});process.umask(0o027);if(process.getuid()!==0)throw Error('MANAGER_IDENTITY_REQUIRED');process.setgroups([20000]);const lock=this.base+'/control/restore.lock',fds=fs.readdirSync('/proc/self/fd').some(n=>{try{return fs.readlinkSync('/proc/self/fd/'+n)===lock}catch{return false}});if(!fds||spawnSync('/usr/bin/flock',['-n',lock,'true']).status!==1)throw Error('OS_LOCK_REQUIRED');
  for(const dir of [this.base,this.base+'/control',this.base+'/roots']){fs.mkdirSync(dir,{recursive:true,mode:0o2750});fs.chownSync(dir,0,20000);fs.chmodSync(dir,0o2750)}return this.launchApi()}
 async launchApi(){if(this.api)await this.stopApi();const child=fork(modulePath('./run-as.mjs'),['10001','20000',modulePath('../server.mjs')],{env:recoveryApiEnvironment(this.config),stdio:['ignore','ignore','ignore','ipc']});this.api=child;
  return await new Promise((resolve,reject)=>{
   let startupError='API_START_FAILED';
   let ready=false;
   const timer=setTimeout(()=>{child.kill('SIGKILL');reject(Error('API_READY_TIMEOUT'))},120_000);
   child.on('message',m=>{
    if(m.event==='config-error')startupError=m.code;
    else if(m.event==='ready'){ready=true;clearTimeout(timer);this.status=m;resolve(m)}
    else if(m.event==='web-backup-restore'&&this.api===child&&process.env.M1_BACKUP_RESTORE_ENABLED==='1'){
     void applyWebRestore(this,m.input).catch(()=>{});
    }
    else if(m.id){const p=this.pending.get(m.id);if(p){this.pending.delete(m.id);m.ok?p.resolve(m.value):p.reject(Error(m.code))}}
   });
   child.once('exit',()=>{
    clearTimeout(timer);
    if(this.api===child){this.api=null;if(ready)this.onUnexpectedExit?.();}
    for(const p of this.pending.values())p.reject(Error('API_EXIT'));
    this.pending.clear();
    reject(Error(startupError));
   });
  });
 }
 control(command){
  const child=this.api;
  if(!child?.connected)return Promise.reject(Error('API_UNAVAILABLE'));
  return new Promise((resolve,reject)=>{
   const id=newId('control'),timer=setTimeout(()=>{this.pending.delete(id);reject(Error('DRAIN_TIMEOUT'))},5000);
   this.pending.set(id,{resolve:v=>{clearTimeout(timer);resolve(v)},reject:e=>{clearTimeout(timer);reject(e)}});
   child.send({id,command},error=>{
    if(!error)return;
    const pending=this.pending.get(id);
    this.pending.delete(id);
    pending?.reject(Error('API_UNAVAILABLE'));
   });
  });
 }
 async stopApi(){if(!this.api)return;const child=this.api;this.api=null;if(child.exitCode!==null||child.signalCode!==null)return;const exit=once(child,'exit'),timer=setTimeout(()=>child.kill('SIGKILL'),5000);child.kill('SIGTERM');try{await exit}finally{clearTimeout(timer)}}
 async stop(){await this.stopApi()}
 async exclusive(fn){if(this.busy)throw Error('RECOVERY_BUSY');this.busy=true;try{this.coordinationFd=acquireCoordination(this.base+'/control/publication.lock',{exclusive:true});return await fn()}finally{if(this.coordinationFd!==undefined){fs.closeSync(this.coordinationFd);this.coordinationFd=undefined}this.busy=false}}
 gate(){let pub;try{pub=readPublication(this.base)}catch{}durableJson(this.base+'/control/maintenance.json',{attemptId:newId('attempt'),state:'RECOVERY',publicationId:pub?.publicationId??null,dataRootId:pub?.dataRootId??null})}
 async drain(){const r=await this.control('drain');if(r.inFlight!==0)throw Error('DRAIN_TIMEOUT');return r}
 backup(pub){if(fs.existsSync(mounts.vault+'/locks/backup'))throw Error('BACKUP_IN_FLIGHT');const id=newId('protect'),config=this.base+'/control/'+id+'.json';durableJson(config,{backupId:id,sourceRoot:backupSourceRoot(this.base),publication:pub,compact:true});const r=spawnSync(process.execPath,[modulePath('./run-as.mjs'),'10002','10003',modulePath('../backup/worker.mjs'),config],{env:executableEnvironment(),encoding:'utf8',stdio:['ignore','pipe','pipe',this.coordinationFd],timeout:30*60_000,maxBuffer:1024*1024});let result;try{result=JSON.parse(r.stdout)}catch{throw Error('PROTECTION_WORKER_FAILED')}if(r.status!==0||!result.ok)throw Error(result.code??'PROTECTION_FAILED');durableJson(this.base+'/control/protection-'+pub.publicationId+'.json',{publicationId:pub.publicationId,protectionId:id,bundle:result.bundle,businessDigests:result.businessDigests});return result}
 async closeHandles(){const r=await this.control('closeHandles');if(r.closedHandles!==0||r.inFlight!==0)throw Error('HANDLES_NOT_CLOSED');await this.stopApi();return r}
 async initialize({bundle}){return this.exclusive(async()=>{if(fs.existsSync(this.base+'/control/current.json'))throw Error('CURRENT_ALREADY_EXISTS');verifyBundle(bundle);this.gate();await this.drain();await this.closeHandles();const prepared=prepareRestore(this.base,bundle,null);await publishPrepared(this.base,prepared,()=>{});return this.openPrepared(prepared)})}
 async restore(input){return this.exclusive(async()=>{verifyBundle(input.bundle);const old=readPublication(this.base);if(input.expectedPublication&&old.publicationId!==input.expectedPublication)throw Error('BACKUP_TARGET_CHANGED');this.gate();this.webGatedJob=input.webJobId;await this.phase('F01',{maintenanceFsynced:true});const drained=await this.drain();await this.phase('F02',drained);let protection;
   if(input.expectedTargetDigest){const db=new Database(this.base+'/'+old.dbRelativePath,{readonly:true,fileMustExist:true});try{if(restoreTargetDigest(db)!==input.expectedTargetDigest)throw Error('BACKUP_TARGET_CHANGED')}finally{db.close()}}
   if(input.corruptPreservationId){const record=JSON.parse(fs.readFileSync(this.base+'/control/corrupt-preservation.json'));assertCorruptPreservation(this.base,old,record,input.corruptPreservationId)}
   else{validateRoot(this.base,old);protection=this.backup(old)}
   const handles=await this.closeHandles();await this.phase('F03',{...handles,protectionId:protection?.backupId??input.corruptPreservationId});const prepared=prepareRestore(this.base,input.bundle,old,{schemaVersion:input.schemaVersion,auditRestore:input.auditRestore});durableJson(this.base+'/control/rollback-target.json',{parentPublicationId:old.publicationId,bundle:protection?.bundle??null});await publishPrepared(this.base,prepared,this.phase.bind(this));return {...await this.openPrepared(prepared),protectionId:protection?.backupId}})}
 async openPrepared(prepared,{preserved}={}){const pub=prepared.publication;const ready=await this.launchApi();if(!ready.healthy)throw Error('REOPEN_HEALTH_FAILURE');durableJson(this.base+'/control/open-intent.json',{publicationId:pub.publicationId,datasetEpoch:pub.datasetEpoch,authGeneration:pub.authGeneration,possiblyExposed:true});await this.phase('F08',{openIntentFsynced:true,possiblyExposed:true});fs.unlinkSync(this.base+'/control/maintenance.json');syncDir(this.base+'/control');this.status={...ready,closed:false,open:true};return {...this.status,publication:pub,hashes:prepared.hashes,...(preserved?{preserved}:{})}}
 async finish(){return this.exclusive(async()=>{const pub=readPublication(this.base);validateRoot(this.base,pub);let intent;try{intent=JSON.parse(fs.readFileSync(this.base+'/control/open-intent.json'))}catch{}if(intent?.publicationId!==pub.publicationId||intent.datasetEpoch!==pub.datasetEpoch||intent.authGeneration!==pub.authGeneration||intent.possiblyExposed!==true){const prepared=JSON.parse(fs.readFileSync(this.base+'/control/prepared.json'));if(prepared.publicationId!==pub.publicationId||prepared.dataRootId!==pub.dataRootId||!fs.existsSync(this.base+'/control/maintenance.json'))throw Error('OPEN_INTENT_REQUIRED');durableJson(this.base+'/control/open-intent.json',{publicationId:pub.publicationId,datasetEpoch:pub.datasetEpoch,authGeneration:pub.authGeneration,possiblyExposed:true})}const ready=await this.launchApi();if(!ready.healthy)throw Error('REOPEN_HEALTH_FAILURE');if(fs.existsSync(this.base+'/control/maintenance.json')){fs.unlinkSync(this.base+'/control/maintenance.json');syncDir(this.base+'/control')}return this.status={...ready,closed:false,open:true}})}
 target(){const t=JSON.parse(fs.readFileSync(this.base+'/control/rollback-target.json'));if(!t.bundle)throw Error('ROLLBACK_TARGET_UNAVAILABLE');verifyBundle(t.bundle);return t}
 async reviewRollback(){return this.exclusive(async()=>{const target=this.target(),pub=readPublication(this.base);this.gate();await this.drain();validateRoot(this.base,pub);const protectedNow=this.backup(pub),diff=businessDiff(target.bundle,protectedNow.bundle),record={publicationId:pub.publicationId,protectionId:protectedNow.backupId,bundle:protectedNow.bundle,targetBundle:target.bundle,...diff};durableJson(this.base+'/control/rollback-review.json',record);return record})}
 async rollback(input){return this.exclusive(async()=>{let review;try{review=JSON.parse(fs.readFileSync(this.base+'/control/rollback-review.json'))}catch{throw Error('ROLLBACK_REVIEW_REQUIRED')}const pub=readPublication(this.base);if(review.publicationId!==pub.publicationId||input?.protectionId!==review.protectionId||input?.reviewedDiffHash!==review.diffHash||!fs.existsSync(this.base+'/control/maintenance.json'))throw Error('ROLLBACK_REVIEW_REQUIRED');validateRoot(this.base,pub);const currentDb=new Database(this.base+'/'+pub.dbRelativePath,{readonly:true,fileMustExist:true});try{if(JSON.stringify(digests(currentDb))!==JSON.stringify(verifyBundle(review.bundle).manifest.businessDigests))throw Error('ROLLBACK_STATE_CHANGED')}finally{currentDb.close()}await this.drain();await this.closeHandles();const prepared=prepareRestore(this.base,review.targetBundle,pub);await publishPrepared(this.base,prepared,this.phase.bind(this),{rollback:true});return this.openPrepared(prepared,{preserved:review})})}
 async preserveCorrupt(){return this.exclusive(async()=>{this.gate();await this.drain();await this.closeHandles();const pub=readPublication(this.base);let healthy=true;try{validateRoot(this.base,pub)}catch{healthy=false}if(healthy)throw Error('ROOT_NOT_CORRUPT');const files=[],walk=(dir,relative)=>{for(const e of fs.readdirSync(dir,{withFileTypes:true})){if(e.isSymbolicLink())throw Error('SYMLINK_REJECTED');const rel=relative+'/'+e.name;if(e.isDirectory())walk(dir+'/'+e.name,rel);else files.push({relativePath:rel,...identity(dir+'/'+e.name)})}};walk(this.base+'/roots/'+pub.dataRootId,'roots/'+pub.dataRootId);const preservationId=newId('preserve'),descriptorSnapshot=snapshotCorruptDescriptor(this.base,preservationId);files.push(descriptorSnapshot);const record={kind:'corrupt-preservation',backupSuccess:false,preservationId,descriptorSnapshot,publicationId:pub.publicationId,files,sidecars:['-wal','-shm'].map(s=>({suffix:s,present:fs.existsSync(this.base+'/'+pub.dbRelativePath+s)})),inPlace:true};durableJson(this.base+'/control/corrupt-preservation.json',record);this.status=await this.launchApi();return record})}
}
function businessDiff(oldBundle,newBundle){const open=b=>new Database(b+'/business.sqlite',{readonly:true,fileMustExist:true}),a=open(oldBundle),b=open(newBundle);try{const entries=db=>new Map(JSON.parse(db.prepare('SELECT payload FROM diary').get().payload).entries.map(e=>[e.id,hash(JSON.stringify(e))])),before=entries(a),after=entries(b),added=[...after.keys()].filter(k=>!before.has(k)),deleted=[...before.keys()].filter(k=>!after.has(k)),modified=[...after.keys()].filter(k=>before.has(k)&&before.get(k)!==after.get(k)),summary={added,deleted,modified,before:digests(a),after:digests(b)};return {...summary,diffHash:hash(JSON.stringify(summary))}}finally{a.close();b.close()}}
