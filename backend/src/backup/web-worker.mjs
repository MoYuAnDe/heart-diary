import fs from 'node:fs';
import path from 'node:path';
import Database from '../db/sqlite.mjs';
import {buildBusinessBundle} from './snapshot.mjs';
import {verifyBundle,identity} from './verify.mjs';
import {digests} from './policy.mjs';
import {archiveBundle,openBackupArchive,diskBudget,backupArchiveName} from './archive.mjs';
import {prepareRestore} from '../restore/prepare.mjs';
import {passwordMatches} from '../auth/sessions.mjs';
import {readSitesArchive} from '../import/sites-archive.mjs';
import {sitesSource,planSitesMerge,stageSitesMedia,publishSitesMedia} from '../import/sites-merge.mjs';

function summary(manifest) {
  return {format:manifest.formatVersion ?? 1,schema:manifest.source.schemaVersion,backupId:manifest.backupId,
    snapshotAt:manifest.source.snapshotAt ?? null,modules:manifest.includedModules ?? ['entries'],
    counts:Object.fromEntries(Object.entries(manifest.businessDigests).map(([k,v])=>[k,v.rows])),
    media:manifest.media.length,rebuild:manifest.rebuildVariants.length,excluded:manifest.excluded};
}

export async function backupCut({dir,base,publication,id,at}) {
  const source = path.join(base,publication.dbRelativePath), raw = path.join(dir,'raw.sqlite'), bundle = path.join(dir,'bundle');
  fs.mkdirSync(bundle,{mode:0o700});
  const db = new Database(source,{readonly:true,fileMustExist:true});
  try {
    const bytes = db.pragma('page_count',{simple:true}) * db.pragma('page_size',{simple:true});
    diskBudget(dir,bytes*2);
    await db.backup(raw);
  } finally {db.close();}
  try {
    const {manifest} = await buildBusinessBundle(raw,bundle,{pub:publication,backupId:id,mediaRoot:path.join(base,publication.mediaRelativePath),
      snapshot:{snapshotAt:new Date(at).toISOString(),timezone:'Asia/Shanghai',application:'heart-diary-backend'},budget:bytes=>diskBudget(dir,bytes)});
    return summary(manifest);
  } finally {fs.rmSync(raw,{force:true});}
}

export async function backupPack({dir,id,at,recipient}) {
  const file = path.join(dir,'archive.age'), bundle = path.join(dir,'bundle');
  try {
    await archiveBundle(bundle,file,recipient);
    return {...identity(file),name:backupArchiveName(id,at)};
  } finally {fs.rmSync(bundle,{recursive:true,force:true});}
}

export async function rehearseRestore({dir,identityPath,schema}) {
  const file = path.join(dir,'upload.age'), bundle = path.join(dir,'restore-bundle'), root = path.join(dir,'rehearsal');
  try {
    process.send?.({phase:'unpacking'});
    await openBackupArchive(file,bundle,identityPath);
    const {manifest} = verifyBundle(bundle);
    if (manifest.source.schemaVersion>schema) throw Error('BACKUP_SCHEMA_MISMATCH');
    process.send?.({phase:'reporting'});
    fs.mkdirSync(path.join(root,'control'),{recursive:true,mode:0o700});
    const prepared = prepareRestore(root,bundle,null,{isolated:true,schemaVersion:schema});
    const secrets = JSON.parse(fs.readFileSync(path.join(root,'secrets',prepared.publication.publicationId+'.json'),'utf8'));
    const db = new Database(path.join(root,prepared.publication.dbRelativePath),{readonly:true,fileMustExist:true});
    try {
      const credential = db.prepare("SELECT * FROM credentials WHERE role='admin'").get();
      const restored = digests(db);
      const rows = table=>db.prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?").get(table)?
        db.prepare('SELECT count(*) n FROM '+table).get().n:0;
      if (!passwordMatches(secrets.admin,credential) || rows('devices') || rows('admin_web_sessions') ||
          rows('message_stream_entries') || rows('location_device_state') ||
          prepared.hashes.some(a=>a.hbackup!==a.hrestore) ||
          manifest.source.schemaVersion===schema && JSON.stringify(restored)!==JSON.stringify(manifest.businessDigests))
        throw Error('RESTORE_REHEARSAL_FAILED');
      return {...summary(manifest),fingerprint:identity(file).sha256,rehearsedSchema:schema,originals:prepared.hashes.length};
    } finally {db.close();}
  } finally {
    fs.rmSync(root,{recursive:true,force:true});
    fs.rmSync(bundle,{recursive:true,force:true});
  }
}

async function unpackRestore({dir,identityPath}) {
  const bundle=path.join(dir,'restore-bundle');
  await openBackupArchive(path.join(dir,'upload.age'),bundle,identityPath);
  verifyBundle(bundle);
  return true;
}

async function sitesCheck({dir,base,publication,conflictPolicy='preserve'}) {
  const bundle=path.join(dir,'sites-bundle'), stage=path.join(dir,'sites-stage');
  fs.rmSync(bundle,{recursive:true,force:true});
  fs.rmSync(stage,{recursive:true,force:true});
  try{
    process.send?.({phase:'unpacking'});
    const {inventory}=await readSitesArchive(path.join(dir,'sites-upload'),bundle);
    process.send?.({phase:'reporting'});
    const {data,files}=readSitesPlanInputs(bundle);
    const db=new Database(path.join(base,publication.dbRelativePath),{readonly:true,fileMustExist:true});
    let plan;
    try{plan=db.transaction(()=>planSitesMerge(db,{source:sitesSource,data,files,counts:inventory.counts,
      conflictPolicy,snapshotAt:inventory.snapshotAt}))();}
    finally{db.close();}
    fs.mkdirSync(stage,{mode:0o700});
    stageSitesMedia(plan,bundle,stage);
    return {inventory,preview:plan.preview,stateHash:plan.stateHash,conflictPolicy};
  }finally{
    fs.rmSync(bundle,{recursive:true,force:true});
    fs.rmSync(stage,{recursive:true,force:true});
  }
}
export function readSitesPlanInputs(bundle){
  return {data:JSON.parse(fs.readFileSync(path.join(bundle,'data.json'),'utf8')),
    files:JSON.parse(fs.readFileSync(path.join(bundle,'manifest.json'),'utf8')).files};
}
async function sitesStage({dir,base,publication,review}){
  const bundle=path.join(dir,'sites-bundle'),stage=path.join(dir,'sites-stage');
  fs.rmSync(bundle,{recursive:true,force:true});
  fs.rmSync(stage,{recursive:true,force:true});
  const {inventory}=await readSitesArchive(path.join(dir,'sites-upload'),bundle);
  if(inventory.fingerprint!==review.inventory.fingerprint)throw Error('SITES_SOURCE_CHANGED');
  const {data,files}=readSitesPlanInputs(bundle);
  const db=new Database(path.join(base,publication.dbRelativePath),{readonly:true,fileMustExist:true});
  let plan;
  try{plan=db.transaction(()=>planSitesMerge(db,{source:sitesSource,data,files,counts:inventory.counts,
    conflictPolicy:review.conflictPolicy??'preserve',snapshotAt:inventory.snapshotAt}))();}
  finally{db.close();}
  if(plan.stateHash!==review.stateHash)throw Error('BACKUP_TARGET_CHANGED');
  if(plan.preview.blocked)throw Error('SITES_REVIEW_BLOCKED');
  fs.mkdirSync(stage,{mode:0o700});
  const staged=stageSitesMedia(plan,bundle,stage);
  publishSitesMedia(staged,stage,path.join(base,publication.mediaRelativePath));
  durableSitesPlan(dir,plan,staged);
}
function durableSitesPlan(dir,plan,staged){
  fs.writeFileSync(path.join(dir,'sites-plan.json'),JSON.stringify({plan,staged}),{flag:'wx',mode:0o600});
}

function sendWorkerResponse(message) {
  if (typeof process.send !== 'function' || !process.connected) {
    process.exitCode = 1;
    return;
  }
  try {
    process.send(message,error=>{
      if (error) process.exitCode = 1;
      if (process.connected) process.disconnect();
    });
  } catch {
    process.exitCode = 1;
    if (process.connected) process.disconnect();
  }
}

if (process.send) process.once('message',async ({action,input})=>{
  let response;
  try {
    const handlers = {backupCut,backupPack,rehearseRestore,unpackRestore,sitesCheck,sitesStage};
    response = {ok:true,result:await handlers[action](input)};
  } catch(e) {
    response = {ok:false,details:e.details,code:e.code==='ENOENT' && action==='backupCut'?'SOURCE_MEDIA_MISSING':
      /^[A-Z][A-Z0-9_]{2,64}$/.test(e.code??e.message) ? e.code??e.message : 'BACKUP_JOB_FAILED'};
  }
  // process.send is asynchronous: close the IPC channel only after Node
  // confirms that the response has been flushed to the parent process.
  sendWorkerResponse(response);
});
