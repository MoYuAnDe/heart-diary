import fs from 'node:fs';
import path from 'node:path';
import {randomUUID} from 'node:crypto';
import {fork} from 'node:child_process';
import {fileURLToPath} from 'node:url';
import {pipeline} from 'node:stream/promises';
import {fail} from '../auth/authorize.mjs';
import {hash} from '../auth/devices.mjs';
import {checkPasswordAttempts,clearPasswordAttempts,passwordMatches,recordPasswordFailure} from '../auth/sessions.mjs';
import {durableJson} from '../backup/snapshot.mjs';
import {diskBudget,limitBytes,maxArchiveBytes,validRecipient} from '../backup/archive.mjs';
import {syncDir} from '../media/publish.mjs';
import {digests} from '../backup/policy.mjs';
import {recordAdminEvent} from './audit.mjs';
import {commitSitesMerge,sitesSource} from '../import/sites-merge.mjs';
import Database from '../db/sqlite.mjs';
import {sitesSchemaVersion} from '../db/migrations/024-sites-import.mjs';

const workerFile = fileURLToPath(new URL('../backup/web-worker.mjs',import.meta.url));
const uuid = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/;
const running = new Set(['queued','snapshotting','packaging','uploading','validating','rehearsing','sites-importing']);
const siteFilename=/^(?:manifest\.json|heart-diary-(?:data|files-[0-9]{4})\.zip)$/;
const stateError = error => /^[A-Z][A-Z0-9_]{2,64}$/.test(error.message) ? error.message : 'BACKUP_JOB_FAILED';
const publicSitesResult = result => {
  if(!result)return result;
  const {audit,...summary}=result;
  return summary;
};
export const instanceId = publication => hash('heartdiary-data-instance:' + publication.datasetEpoch).slice(0,12);
export function restoreTargetDigest(db) {
  const values = digests(db);
  delete values.admin_audit_events;
  return hash(JSON.stringify(values));
}

export function confirmBackupPassword(context, password) {
  const admin = context.reauthorize(), {db,now} = context, at = now();
  if (typeof password !== 'string' || !password.length || password.length>256) fail(400,'BACKUP_PASSWORD_REQUIRED');
  checkPasswordAttempts(db,'admin',at);
  if (!passwordMatches(password,db.prepare("SELECT * FROM credentials WHERE role='admin'").get())) {
    recordPasswordFailure(db,'admin',at);
    fail(403,'CURRENT_PASSWORD_INVALID');
  }
  clearPasswordAttempts(db,'admin');
  return admin;
}

export function runBackupWorker(action,input,onPhase=()=>{}) {
  return new Promise((resolve,reject)=>{
    const child = fork(workerFile,[],{stdio:['ignore','ignore','ignore','ipc']});
    const timer = setTimeout(()=>child.kill('SIGKILL'),30*60_000);
    child.on('message',message=>{
      if (message.phase) onPhase(message.phase);
      else if (message.ok) resolve(message.result);
      else reject(Object.assign(Error(message.code),{details:message.details}));
    });
    child.once('error',()=>reject(Error('BACKUP_WORKER_FAILED')));
    child.once('exit',()=>{clearTimeout(timer);reject(Error('BACKUP_WORKER_INTERRUPTED'));});
    child.send({action,input},error=>{if(error)reject(Error('BACKUP_WORKER_FAILED'));});
  });
}

export function createBackupJobs({base,publication,recipient,identityPath,withCut,managerRestore}) {
  const root = path.join(base,'backup-jobs');
  let busy = false;
  const downloadGrants = new Map();
  fs.mkdirSync(root,{mode:0o700,recursive:true});
  const dir = id => path.join(root,id);
  const read = id => {
    if (!uuid.test(id)) fail(404,'NOT_FOUND');
    try {return JSON.parse(fs.readFileSync(path.join(dir(id),'job.json'),'utf8'));}
    catch (e) {if(e.code==='ENOENT')fail(404,'NOT_FOUND');throw e;}
  };
  const save = (job,state,fields={}) => {
    Object.assign(job,fields,{state,updatedAt:new Date().toISOString()});
    const file = path.join(dir(job.id),'job.json');
    durableJson(file+'.next',job,0o600);
    fs.renameSync(file+'.next',file);
    syncDir(dir(job.id));
  };
  const all = () => fs.readdirSync(root).filter(id=>uuid.test(id)).flatMap(id=>{
    try{return [read(id)];}catch(e){if(e.status===404)return [];throw e;}
  });
  const restoreInProgress = () => all().some(job=>job.publicationId===publication.publicationId&&job.state==='applying');
  for (const job of all()) {
    if (running.has(job.state) && job.publicationId===publication.publicationId) {
      for (const name of ['raw.sqlite','bundle','rehearsal','restore-bundle','restore-bundle.zip.tmp','archive.age.zip.tmp','archive.age.partial','upload.part',
        'sites-bundle','sites-stage','sites-plan.json'])
        fs.rmSync(path.join(dir(job.id),name),{recursive:true,force:true});
      if(job.kind==='sites'){
        const receipt=new Database(path.join(base,publication.dbRelativePath),{readonly:true,fileMustExist:true});
        let result;
        try{result=receipt.prepare('SELECT result_json FROM sites_import_runs WHERE id=?').get(job.id);}finally{receipt.close();}
        const phase=result?'import-complete':job.state==='sites-importing'?'import-failed':
          job.state==='uploading'?'upload-failed':'preview-failed';
        save(job,result?'sites-complete':job.review?'sites-review':'awaiting-upload',
          {phase,code:result?null:'BACKUP_WORKER_INTERRUPTED',...(result?{result:publicSitesResult(JSON.parse(result.result_json))}:{})});
      }else if(job.kind==='restore'&&job.state==='uploading'){
        save(job,'awaiting-upload',{phase:'upload-failed',code:'BACKUP_UPLOAD_INTERRUPTED'});
      }else save(job,'failed',{code:'BACKUP_WORKER_INTERRUPTED',...(job.kind==='restore'?{phase:'preview-failed'}:{})});
    }
  }
  const owns = (job,admin) => job.actor===admin.adminId && (job.target===instanceId(publication) ||
    job.kind==='backup'&&job.state==='complete' || job.kind==='restore'&&job.state==='applied');
  const publicJob = ({actor,publicationId,requestId,...rest}) => rest.kind==='sites'&&rest.result?
    {...rest,result:publicSitesResult(rest.result)}:rest;
  const audit = (context,job,event,result='success',reasonCode) => {
    recordAdminEvent(context.db,publication,context.meta,{eventType:event,actor:job.actor,targetType:'backup_job',
      targetId:job.id,result,reasonCode},context.now());
  };
  const begin = (context,input,kind) => {
    const admin = confirmBackupPassword(context,input?.password);
    if (!uuid.test(input?.requestId ?? '')) fail(400,'BACKUP_REQUEST_INVALID');
    const jobs=all();
    const existing = jobs.find(job=>job.requestId===input.requestId&&owns(job,admin));
    if (existing) {
      if (existing.kind!==kind) fail(409,'IDEMPOTENCY_MISMATCH');
      return {job:existing,existing:true};
    }
    if (busy) fail(409,'BACKUP_BUSY');
    if(kind!=='backup'&&jobs.filter(job=>job.kind!=='backup'&&['awaiting-upload','review','sites-review'].includes(job.state)).length>=10)
      fail(409,'BACKUP_TOO_MANY_OPEN_JOBS');
    const job = {id:randomUUID(),kind,actor:admin.adminId,requestId:input.requestId,target:instanceId(publication),
      publicationId:publication.publicationId,createdAt:new Date(context.now()).toISOString()};
    fs.mkdirSync(dir(job.id),{mode:0o700});
    save(job,kind==='backup'?'queued':'awaiting-upload');
    audit(context,job,'BACKUP_JOB_CREATED');
    return {job,existing:false};
  };
  const start = (context,job,fn) => {
    if (busy) fail(409,'BACKUP_BUSY');
    busy = true;
    void Promise.resolve().then(fn).catch(error=>{
      for (const name of ['raw.sqlite','bundle','upload.part'])
        fs.rmSync(path.join(dir(job.id),name),{recursive:true,force:true});
      if(job.kind==='sites'){
        for(const name of ['sites-bundle','sites-stage','sites-plan.json'])
          fs.rmSync(path.join(dir(job.id),name),{recursive:true,force:true});
        const code=stateError(error);
        save(job,job.review&&code!=='BACKUP_TARGET_CHANGED'?'sites-review':'awaiting-upload',
          {phase:job.state==='sites-importing'?'import-failed':'preview-failed',code,details:error.details??null,
            ...(code==='BACKUP_TARGET_CHANGED'?{review:null}:{})});
      }else save(job,'failed',{code:stateError(error),...(job.kind==='restore'?{phase:'preview-failed'}:{})});
      try{audit(context,job,'BACKUP_JOB_FINISHED','failure',job.code);}catch{}
    }).finally(()=>{busy=false;});
  };
  async function generate(context,job,jobDir=dir(job.id)) {
    const overview = await withCut(async ()=>{
      const at = Date.now();
      save(job,'snapshotting',{snapshotAt:new Date(at).toISOString()});
      return runBackupWorker('backupCut',{dir:jobDir,base,publication,id:job.id,at});
    });
    save(job,'packaging',{overview});
    const archive = await runBackupWorker('backupPack',{dir:jobDir,id:job.id,at:Date.parse(overview.snapshotAt),recipient});
    save(job,'complete',{archive});
    audit(context,job,'BACKUP_JOB_FINISHED');
  }
  async function siteUpload(context,job,filename) {
    const {req}=context, jobDir=dir(job.id), upload=path.join(jobDir,'sites-upload');
    if(!siteFilename.test(filename)||job.state!=='awaiting-upload')fail(409,'BACKUP_JOB_STATE');
    const length=Number(req.headers['content-length']),limit=filename==='manifest.json'?64*1024**2:1024**3;
    if(!Number.isSafeInteger(length)||length<1||length>limit)fail(413,'ARCHIVE_TOO_LARGE');
    if(busy)fail(409,'BACKUP_BUSY');
    fs.mkdirSync(upload,{mode:0o700,recursive:true});
    const file=path.join(upload,filename);
    const inventory=fs.readdirSync(upload).filter(name=>siteFilename.test(name)&&name!==filename)
      .map(name=>({name,bytes:fs.statSync(path.join(upload,name)).size}));
    if(inventory.length>=200||inventory.reduce((n,file)=>n+file.bytes,0)+length>maxArchiveBytes)
      fail(413,'ARCHIVE_TOO_LARGE');
    diskBudget(upload,length);
    busy=true;
    save(job,'uploading',{phase:'receiving',code:null});
    const partial=path.join(jobDir,'upload.part');
    try{
      req.setTimeout?.(120_000,()=>req.destroy());
      await pipeline(req,limitBytes(length),fs.createWriteStream(partial,{flags:'wx',mode:0o600}));
      context.reauthorize();
      if(fs.statSync(partial).size!==length)fail(400,'ARCHIVE_INVALID');
      fs.renameSync(partial,file);
      const uploadFiles=[...inventory,{name:filename,bytes:length}]
        .sort((a,b)=>a.name==='manifest.json'?-1:b.name==='manifest.json'?1:a.name.localeCompare(b.name));
      save(job,'awaiting-upload',{phase:'received',uploadFiles,uploaded:uploadFiles.length,code:null,details:null});
    }finally{
      fs.rmSync(partial,{force:true});
      if(job.state==='uploading')save(job,'awaiting-upload',{phase:'upload-failed',code:'BACKUP_UPLOAD_INTERRUPTED'});
      busy=false;
    }
  }
  return async function serve(context,admin) {
    const {url,req,res,json,send,db} = context;
    const parts = /^\/api\/admin\/v1\/backup-jobs(?:\/([a-f0-9-]+)(?:\/([a-z-]+))?)?$/.exec(url.pathname);
    if (!parts) return false;
    const [,id,action] = parts, verb = req.method;
    if (url.search && !(verb==='PUT'&&['sites-file','upload'].includes(action))) fail(400,'INVALID_QUERY');
    if(verb!=='GET'&&restoreInProgress())fail(409,'BACKUP_BUSY');
    if (!id && verb==='GET') {
      send(res,200,{jobs:all().filter(job=>owns(job,admin)).sort((a,b)=>b.createdAt.localeCompare(a.createdAt)).slice(0,40).map(job=>{
        const {review,details,...safe}=publicJob(job);
        return job.kind==='sites'&&review ? {...safe,review:{...review,preview:{...review.preview,
          items:review.preview.items.slice(0,500)}},details} : {...safe,details};
      }),
        target:instanceId(publication),canBackup:validRecipient(recipient),canRehearse:!!identityPath,canRestore:!!managerRestore,
        canSites:publication.schemaVersion>=sitesSchemaVersion});
    } else if (!id && verb==='POST') {
      const input = await json(req,4096);
      if (!['backup','restore','sites'].includes(input?.kind)) fail(400,'BACKUP_REQUEST_INVALID');
      if(input.kind==='sites'&&publication.schemaVersion<sitesSchemaVersion)fail(426,'SCHEMA_UPGRADE_REQUIRED');
      if (input.kind==='backup'&&!validRecipient(recipient)) fail(503,'BACKUP_RECIPIENT_REQUIRED');
      if (input.kind==='restore'&&!identityPath) fail(503,'BACKUP_RECOVERY_KEY_REQUIRED');
      const {job,existing} = begin(context,input,input.kind);
      if (!existing && job.kind==='backup') start(context,job,()=>generate(context,job));
      send(res,202,publicJob(job));
    } else if (id) {
      let job = read(id);
      if (!owns(job,admin)) fail(404,'NOT_FOUND');
      const jobDir = dir(id);
      const reread = () => {
        if(restoreInProgress())fail(409,'BACKUP_BUSY');
        job=read(id);
      };
      if (!action && verb==='GET') send(res,200,publicJob(job));
      else if(action==='discard'&&verb==='POST'&&['restore','sites'].includes(job.kind)){
        const input=await json(req,4096);
        confirmBackupPassword(context,input?.password);
        reread();
        if(!['awaiting-upload','review','sites-review','failed'].includes(job.state))fail(409,'BACKUP_JOB_STATE');
        for(const name of ['upload.age','sites-upload','sites-bundle','sites-stage','sites-plan.json','restore-bundle','rehearsal'])
          fs.rmSync(path.join(jobDir,name),{recursive:true,force:true});
        save(job,'discarded',{phase:null,code:null,review:null,overview:null,details:null,uploadFiles:null,uploaded:null});
        audit(context,job,'BACKUP_INPUT_DISCARDED');
        send(res,200,publicJob(job));
      }
      else if(action==='sites-file'&&verb==='PUT'&&job.kind==='sites'){
        if([...url.searchParams].length!==1)fail(400,'INVALID_QUERY');
        await siteUpload(context,job,url.searchParams.get('name')??'');
        send(res,200,publicJob(job));
      }else if(action==='sites-preview'&&verb==='POST'&&job.kind==='sites'){
        const input=Number(req.headers['content-length']??0)>0||req.headers['transfer-encoding']?await json(req,4096):{};
        const conflictPolicy=input?.conflictPolicy??'preserve';
        if(!['preserve','prefer-backup'].includes(conflictPolicy))fail(400,'SITES_POLICY_INVALID');
        reread();
        if(!['awaiting-upload','sites-review'].includes(job.state))fail(409,'BACKUP_JOB_STATE');
        if(busy)fail(409,'BACKUP_BUSY');
        save(job,'validating',{phase:'unpacking',review:null,code:null,details:null});
        start(context,job,async()=>{
          const review=await runBackupWorker('sitesCheck',{dir:jobDir,base,publication,conflictPolicy},
            phase=>save(job,'validating',{phase}));
          save(job,'sites-review',{phase:'review',review});
          audit(context,job,'SITES_PREVIEW_READY');
        });
        send(res,202,publicJob(job));
      }else if(action==='sites-apply'&&verb==='POST'&&job.kind==='sites'){
        const input=await json(req,4096);
        const fresh=confirmBackupPassword(context,input?.password);
        reread();
        if(input?.confirm!==true||input.target!==job.target||input.fingerprint!==job.review?.inventory.fingerprint||
            input.stateHash!==job.review?.stateHash)fail(409,'BACKUP_JOB_STATE');
        if((input.conflictPolicy??'preserve')!==(job.review?.conflictPolicy??'preserve'))fail(409,'SITES_POLICY_CHANGED');
        if(job.state==='sites-complete'){send(res,200,publicJob(job));return true;}
        if(job.state!=='sites-review'||!validRecipient(recipient))fail(409,'BACKUP_JOB_STATE');
        if(busy)fail(409,'BACKUP_BUSY');
        if(job.review.preview.blocked)fail(409,'SITES_REVIEW_BLOCKED');
        if(job.review.preview.warnings?.length&&input.acknowledgeWarnings!==true)fail(409,'SITES_WARNINGS_UNCONFIRMED');
        if(!(job.review.preview.counts.add+(job.review.preview.counts.replace??0)))fail(409,'SITES_NO_NEW_RECORDS');
        save(job,'sites-importing',{phase:'protecting',code:null});
        audit(context,job,'SITES_IMPORT_CONFIRMED');
        start(context,job,async()=>{
          // Retain a separate verified, downloadable protection point.
          const protection={id:randomUUID(),kind:'backup',actor:job.actor,requestId:randomUUID(),target:job.target,
            publicationId:job.publicationId,createdAt:new Date(context.now()).toISOString()};
          fs.mkdirSync(dir(protection.id),{mode:0o700});
          save(protection,'queued');
          try{await generate(context,protection);}
          catch(e){save(protection,'failed',{code:stateError(e)});throw e;}
          save(job,'sites-importing',{phase:'staging',protectionId:protection.id});
          await runBackupWorker('sitesStage',{dir:jobDir,base,publication,review:job.review});
          const {plan,staged}=JSON.parse(fs.readFileSync(path.join(jobDir,'sites-plan.json'),'utf8'));
          save(job,'sites-importing',{phase:'committing'});
          const result=db.transaction(()=>{
            const result=commitSitesMerge(db,plan,staged,{jobId:job.id,source:sitesSource,
              fingerprint:job.review.inventory.fingerprint,at:context.now()});
            audit(context,{...job,actor:fresh.adminId},'SITES_IMPORT_COMPLETED');
            return result;
          }).immediate();
          save(job,'sites-complete',{phase:'import-complete',result,protectionId:protection.id});
          for(const name of ['sites-bundle','sites-stage','sites-plan.json'])
            fs.rmSync(path.join(jobDir,name),{recursive:true,force:true});
        });
        send(res,202,publicJob(job));
      }else if (action==='upload' && verb==='PUT' && job.kind==='restore') {
        const filename=url.searchParams.get('name');
        if(url.search&&([...url.searchParams].length!==1||!filename||filename.length>255||/[\\/\p{Cc}]/u.test(filename)))
          fail(400,'INVALID_QUERY');
        if (job.state!=='awaiting-upload') fail(409,'BACKUP_JOB_STATE');
        if (busy) fail(409,'BACKUP_BUSY');
        const length = Number(req.headers['content-length']);
        if (!Number.isSafeInteger(length)||length<1||length>maxArchiveBytes) fail(413,'ARCHIVE_TOO_LARGE');
        diskBudget(jobDir,length);
        busy=true;
        save(job,'uploading',{phase:'receiving',code:null});
        const partial = path.join(jobDir,'upload.part');
        try {
          req.setTimeout?.(120_000,()=>req.destroy());
          await pipeline(req,limitBytes(length),fs.createWriteStream(partial,{flags:'wx',mode:0o600}));
          context.reauthorize();
          if (fs.statSync(partial).size!==length) fail(400,'ARCHIVE_INVALID');
          fs.renameSync(partial,path.join(jobDir,'upload.age'));
          save(job,'validating',{phase:'received',uploadFiles:[{name:filename??'加密备份',bytes:length}]});
        } catch (error) {
          fs.rmSync(partial,{force:true});
          save(job,'awaiting-upload',{phase:'upload-failed',code:'BACKUP_UPLOAD_INTERRUPTED'});
          throw error;
        } finally {busy=false;}
        start(context,job,async ()=>{
          const overview = await runBackupWorker('rehearseRestore',{dir:jobDir,identityPath,schema:publication.schemaVersion},
            phase=>save(job,phase==='reporting'?'rehearsing':'validating',{phase}));
          const live = db.prepare("SELECT version FROM diary WHERE id='couple-lab'").get().version;
          const entries = db.prepare("SELECT count(*) n FROM entity_versions WHERE entity_type='entry'").get().n;
          save(job,'review',{phase:'review',overview,impact:{liveDiaryVersion:live,liveEntriesIncludingTrash:entries,
            targetDigest:restoreTargetDigest(db),deviceRePair:true}});
          audit(context,job,'BACKUP_REHEARSAL_PASSED');
        });
        send(res,202,publicJob(job));
      } else if (action==='download-ticket' && verb==='POST' && job.kind==='backup') {
        const input = await json(req,4096);
        const fresh = confirmBackupPassword(context,input?.password);
        if (job.state!=='complete') fail(409,'BACKUP_JOB_STATE');
        for (const [key,until] of downloadGrants) if(until<context.now())downloadGrants.delete(key);
        downloadGrants.set(fresh.sessionId+':'+id,context.now()+30_000);
        send(res,200,{ready:true});
      } else if (action==='download' && verb==='GET' && job.kind==='backup') {
        const key=admin.sessionId+':'+id, until=downloadGrants.get(key), fetchSite=req.headers['sec-fetch-site'];
        if (!until||until<context.now()||job.state!=='complete'||fetchSite&&fetchSite!=='same-origin')
          fail(403,'BACKUP_DOWNLOAD_FORBIDDEN');
        downloadGrants.delete(key);
        const file = path.join(jobDir,'archive.age');
        if (fs.statSync(file).size!==job.archive.bytes) fail(409,'BUNDLE_INTEGRITY_FAILURE');
        audit(context,job,'BACKUP_DOWNLOAD_STARTED');
        res.writeHead(200,{'content-type':'application/octet-stream','content-length':job.archive.bytes,
          'content-disposition':"attachment; filename*=UTF-8''"+encodeURIComponent(job.archive.name),
          'x-backup-sha256':job.archive.sha256});
        await pipeline(fs.createReadStream(file),res);
        audit(context,job,'BACKUP_DOWNLOAD_STREAMED');
      } else if (action==='apply' && verb==='POST' && job.kind==='restore') {
        if (!managerRestore) fail(503,'COORDINATED_RESTORE_REQUIRED');
        const input = await json(req,4096);
        confirmBackupPassword(context,input?.password);
        reread();
        if (job.state!=='review'||input?.confirm!==true||input.fingerprint!==job.overview.fingerprint||
            input.target!==job.target) fail(409,'BACKUP_JOB_STATE');
        if (busy) fail(409,'BACKUP_BUSY');
        if (restoreTargetDigest(db)!==job.impact.targetDigest) fail(409,'BACKUP_TARGET_CHANGED');
        save(job,'applying',{phase:'restoring'});
        audit(context,job,'BACKUP_RESTORE_CONFIRMED');
        res.once('finish',()=>managerRestore({id,publicationId:job.publicationId,fingerprint:job.overview.fingerprint}));
        send(res,202,publicJob(job));
      } else fail(405,'METHOD_NOT_ALLOWED');
    } else fail(405,'METHOD_NOT_ALLOWED');
    return true;
  };
}
