import {mounts,validBackupSource} from '../config/runtime.mjs';
import {moduleDeclaration} from './modules.mjs';
import {footprintsSchemaVersion,footprintTables} from '../db/migrations/026-footprints.mjs';
import {albumInferenceSchemaVersion,albumInferenceTable} from '../db/migrations/027-album-location-inference.mjs';
import {entryLocationSchemaVersion,diaryEntryCityTable} from '../db/migrations/028-entry-locations.mjs';
import {monthlyTables} from '../import/monthly-memories.mjs';
import fs from 'node:fs';import path from 'node:path';import Database from '../db/sqlite.mjs';import {validateContract} from '../protocol/contracts.mjs';import {checkSchema,policy,privateDraftTables,sitesTables,copyRows,digests,hash,schemaDDL} from './policy.mjs';import {closure} from './closure.mjs';import {identity,verifyBundle} from './verify.mjs';import {syncDir} from '../media/publish.mjs';
import {acquireCoordination,inheritedRecoveryLock} from './coordination.mjs';
export function durableJson(file,value,mode=0o640){fs.writeFileSync(file,JSON.stringify(value),{mode});const fd=fs.openSync(file,'r');fs.fsyncSync(fd);fs.closeSync(fd);syncDir(path.dirname(file))}
function listSource(file){return [file,file+'-wal',file+'-shm'].map(p=>({file:path.basename(p),...identity(p),mode:fs.statSync(p).mode&0o777,uid:fs.statSync(p).uid,gid:fs.statSync(p).gid}))}
export function copyBusinessDatabase(copy,file,sourceVersion,summary,data){
 const tables=[
  'diary','entity_versions','entity_history','tombstones','notifications','media_assets','media_variants',
  ...(sourceVersion>=2?['entry_moods','stickers','entry_mood_assignments','entry_orders']:[]),
  ...(sourceVersion>=3?['entry_photos']:[]),
  ...(sourceVersion>=4?['profiles','relationship_settings']:[]),
  ...(sourceVersion>=5?['events']:[]),
  ...(sourceVersion>=6?['wishes']:[]),
  ...(sourceVersion>=7?['small_notes']:[]),
  ...(sourceVersion>=8?['daily_moods']:[]),
  ...(sourceVersion>=9?['couple_questions','question_cycles','daily_question_assignments','question_answers','question_batches','question_catalog_meta']:[]),
  ...(sourceVersion>=11?['read_receipts']:[]),
  ...(sourceVersion>=12?['suggestions']:[]),
  ...(sourceVersion>=13?['album_photos','album_photo_history']:[]),
  ...(sourceVersion>=18?['album_comments']:[]),
  ...(sourceVersion>=21?['album_comment_delete_history']:[]),
  ...(sourceVersion>=24?sitesTables:[]),
  ...(sourceVersion>=footprintsSchemaVersion?footprintTables:[]),
  ...(sourceVersion>=albumInferenceSchemaVersion?[albumInferenceTable]:[]),
  ...(sourceVersion>=entryLocationSchemaVersion?[diaryEntryCityTable]:[]),
  ...(sourceVersion>=19?privateDraftTables:[]),
  ...(sourceVersion>=20?['admin_audit_events']:[]),
  ...(sourceVersion>=14?Object.values(monthlyTables):[]),
  ...(sourceVersion>=15?['catalog_meta','catalog_item_meta']:[]),
  ...(sourceVersion>=10?['entry_comments','entry_comment_history']:[]),
  'media_links','history_media',
 ];
 const out=new Database(file);
 try{
  out.pragma('journal_mode=DELETE');
  out.exec(schemaDDL(sourceVersion));
  if(sourceVersion>=14)out.exec('DELETE FROM monthly_memory_control');
  if(sourceVersion>=15)out.exec('DELETE FROM catalog_meta');
  out.transaction(()=>{
   for(const table of tables){
    const selected=table==='media_assets'?data.assets:table==='media_variants'?data.variants:copyRows(copy,table);
    const columns=policy[table].split(' ');
    const insert=out.prepare(`INSERT INTO ${table} (${columns.join(',')}) VALUES (${columns.map(()=>'?').join(',')})`);
    for(const row of selected)insert.run(...columns.map(k=>row[k]));
   }
  })();
  if(JSON.stringify(digests(out))!==JSON.stringify(summary))throw Error('BUSINESS_COPY_CHANGED');
 }finally{out.close()}
}
export async function buildBusinessBundle(raw,bundle,{pub,backupId,mediaRoot,canaries=[],work=path.dirname(raw),snapshot,budget=()=>{},beforeVerify=async()=>{},beforeComplete=async()=>{}}){
  const copy=new Database(raw,{readonly:true,fileMustExist:true});let data,summary,cutSeq,sourceVersion,sourceTables;
  try{sourceVersion=checkSchema(copy);sourceTables=copy.prepare("SELECT count(*) n FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'").get().n;const sourceMeta=copy.prepare('SELECT * FROM dataset_meta').get();if(sourceMeta?.root_id!==pub.dataRootId||sourceMeta.schema_version!==pub.schemaVersion||sourceVersion!==pub.schemaVersion)throw Error('ROOT_MISMATCH');cutSeq=copy.prepare('SELECT COALESCE(max(seq),0) n FROM change_log').get().n;summary=digests(copy);data=closure(copy);
   budget(fs.statSync(raw).size+[...data.assets,...data.variants].reduce((bytes,file)=>bytes+file.bytes,0));
   copyBusinessDatabase(copy,bundle+'/business.sqlite',sourceVersion,summary,data);
  }finally{copy.close()}
  const media=[];for(const a of [...data.assets,...data.variants]){const relativePath='media/'+a.relative_key;const sourceFile=path.join(mediaRoot,a.relative_key);if(a.relative_key.includes('..')||path.isAbsolute(a.relative_key))throw Error('INVALID_MEDIA_PATH');const actual=identity(sourceFile);if(actual.sha256!==a.sha256||actual.bytes!==a.bytes)throw Error('SOURCE_MEDIA_INTEGRITY_FAILURE');fs.mkdirSync(path.dirname(bundle+'/'+relativePath),{recursive:true,mode:0o750});fs.copyFileSync(sourceFile,bundle+'/'+relativePath,fs.constants.COPYFILE_EXCL);const fd=fs.openSync(bundle+'/'+relativePath,'r');fs.fsyncSync(fd);fs.closeSync(fd);media.push({assetId:a.asset_id,relativePath,...actual})}
  const manifest={protocolVersion:1,status:'complete',businessScope:'m1.entry-only',...(sourceVersion>=2?moduleDeclaration(sourceVersion):{}),backupId,source:{rootId:pub.dataRootId,schemaVersion:sourceVersion,cutSeq,...snapshot},database:{relativePath:'business.sqlite',...identity(bundle+'/business.sqlite')},media,businessDigests:summary,excluded:data.excluded,rebuildVariants:data.rebuildVariants};durableJson(bundle+'/manifest.json',manifest);
  await beforeVerify({raw:work+'/raw.sqlite',bundle,manifest});verifyBundle(bundle,{requireComplete:false,canaries});await beforeComplete({bundle});durableJson(bundle+'/COMPLETE',{backupId,manifestSha256:hash(fs.readFileSync(bundle+'/manifest.json'))});const verified=verifyBundle(bundle,{canaries});
  return {manifest,verified,summary,data,sourceTables};
}
export async function makeSnapshot(config,{afterRaw=async()=>{},beforeVerify=async()=>{},beforeComplete=async()=>{}}={}){
 process.umask(0o027);if(process.getuid()!==10002||!validBackupSource(config.sourceRoot)||! /^[A-Za-z0-9_-]{1,80}$/.test(config.backupId??'')||!validateContract('publication',config.publication))throw Error('BACKUP_IDENTITY_REQUIRED');
 const pub=config.publication;if(pub.dbRelativePath!=='roots/'+pub.dataRootId+'/db/main.sqlite'||pub.mediaRelativePath!=='roots/'+pub.dataRootId+'/media')throw Error('CROSS_ROOT_PATH');
 const coordinated=fs.existsSync(config.sourceRoot+'/control/publication.lock'),inherited=coordinated&&inheritedRecoveryLock(config.sourceRoot+'/control/publication.lock');let coordinationFd;
 try{
 if(coordinated&&!inherited)coordinationFd=acquireCoordination(config.sourceRoot+'/control/publication.lock');
 const gateFile=coordinated?config.sourceRoot+'/control/maintenance.json':fs.existsSync(mounts.publication+'/backup-gate.json')?mounts.publication+'/backup-gate.json':mounts.publication+'/maintenance.json';let gate;try{gate=JSON.parse(fs.readFileSync(gateFile))}catch{}if(gate?.publicationId!==pub.publicationId||gate?.dataRootId!==pub.dataRootId||gate.state!==(inherited?'RECOVERY':'BACKUP'))throw Error('SNAPSHOT_GATE_REQUIRED');
 fs.mkdirSync(mounts.vault+'/locks',{recursive:true,mode:0o700});const lock=mounts.vault+'/locks/backup';try{fs.mkdirSync(lock,{mode:0o700})}catch(e){if(e.code==='EEXIST')throw Error('BACKUP_LOCKED');throw e}
 const work=mounts.vault+'/work/'+config.backupId,bundle=mounts.vault+'/staging/'+config.backupId,source=config.sourceRoot+'/'+pub.dbRelativePath;
 try{
  fs.mkdirSync(work,{recursive:true,mode:0o700});fs.mkdirSync(bundle,{recursive:true,mode:0o750});const before=listSource(source);for(const suffix of ['', '-wal','-shm']){let writable=false;try{fs.accessSync(source+suffix,fs.constants.W_OK);writable=true}catch(e){if(!['EROFS','EACCES'].includes(e.code))throw e}if(writable)throw Error('SOURCE_WRITE_GRANTED')}
  const raw=work+'/raw.sqlite',db=new Database(source,{readonly:true,fileMustExist:true});try{await db.backup(raw)}finally{db.close()}
  const after=listSource(source);if(JSON.stringify(before)!==JSON.stringify(after))throw Error('SOURCE_CHANGED_DURING_SNAPSHOT');await afterRaw({raw,bundle,work});
  const canaries=config.canaryRegistry?JSON.parse(fs.readFileSync(config.canaryRegistry,'utf8')):[];
  const {manifest,verified,summary,data,sourceTables}=await buildBusinessBundle(raw,bundle,{pub,backupId:config.backupId,mediaRoot:path.join(config.sourceRoot,pub.mediaRelativePath),canaries,work,beforeVerify,beforeComplete});
  fs.mkdirSync(mounts.vault+'/completed',{recursive:true,mode:0o750});const final=mounts.vault+'/completed/'+config.backupId;fs.renameSync(bundle,final);syncDir(mounts.vault+'/completed');durableJson(mounts.vault+'/catalog-'+config.backupId+'.json',{backupId:config.backupId,state:'complete',manifestSha256:hash(fs.readFileSync(final+'/manifest.json'))});
  return {ok:true,complete:true,bundle:final,backupId:config.backupId,businessScope:manifest.businessScope,uid:process.getuid(),sourceWriteDenied:true,sourceUnchanged:true,sourceFiles:before,schemaTables:sourceTables,excluded:data.excluded,assets:verified.assets,businessDigestsMatch:true,businessDigests:summary,authRows:0,manifest,archiveInventory:verified.scanFiles,rawMode:fs.statSync(work).mode&0o777,rawDirectory:work,trigger:config.scheduleMs?'timer':'manual'};
 }catch(e){if(fs.existsSync(bundle+'/COMPLETE'))fs.unlinkSync(bundle+'/COMPLETE');throw e}finally{fs.rmdirSync(lock)}
 }finally{if(coordinationFd!==undefined)fs.closeSync(coordinationFd)}
}
