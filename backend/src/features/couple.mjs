import {publicEntry} from '../entries/projection.mjs';
import {readEvents} from './events.mjs';
import {selectSpecialDates} from './events-contract.mjs';
import crypto from 'node:crypto';
import {fail,authorize} from '../auth/authorize.mjs';
import {requestHash} from '../commands/canonical.mjs';
import {readEntries} from '../entries/queries.mjs';
import {parseCoupleCommand,businessDate,daysTogether,selectHomeEntries} from './couple-contract.mjs';
export function readCouple(db,now=Date.now()){
 const profiles=['peng','ping'].map(role=>{const p=db.prepare('SELECT * FROM profiles WHERE role=?').get(role);return{role,name:p?.name??null,avatarAssetId:p?.avatar_asset_id??null,revision:p?.revision??null}});
 const r=db.prepare("SELECT * FROM relationship_settings WHERE id='couple-lab'").get(),today=businessDate(now);
 return{profiles,start:{date:r?.start_date??null,revision:r?.revision??null},today,daysTogether:daysTogether(r?.start_date??null,today)};
}
const homeRevisionBatchSize = 256;

function homeRevisions(db, selected) {
 const revisions = new Map();
 for (let offset = 0; offset < selected.length; offset += homeRevisionBatchSize) {
  const ids = selected.slice(offset, offset + homeRevisionBatchSize).map(entry => entry.id);
  const placeholders = ids.map(() => '?').join(',');
  const rows = db.prepare(`SELECT entity_id,revision FROM entity_versions
    WHERE couple_id=? AND entity_type=? AND entity_id IN (${placeholders})`).all('couple-lab', 'entry', ...ids);
  for (const row of rows) revisions.set(row.entity_id, row.revision);
 }
 return revisions;
}

export function readHome(db,now=Date.now()){
 const couple = readCouple(db, now);
 const allEntries = readEntries(db);
 const selection = selectHomeEntries(allEntries, couple.today);
 const revisions = homeRevisions(db, selection.entries);
 const entries = selection.entries.map(entry => {
  if (!revisions.has(entry.id)) throw Error('ENTRY_VERSION_MISSING');
  return {...publicEntry(entry), revision: revisions.get(entry.id), orderRevision: entry.orderRevision ?? 0};
 });
 const hasEvents=db.prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name='events'").get();
 return{specialDates:selectSpecialDates(hasEvents?readEvents(db,now).events:[],couple.today),couple,...selection,entries,storyCount:allEntries.length,today:couple.today};
}
export function executeCoupleCommand(db,ctx,input,path,now,abort=()=>false){return db.transaction(()=>{
 const envelope=parseCoupleCommand(path,input),profile=path.startsWith('/api/v2/profiles/'),id=profile?path.split('/').at(-1):'couple-lab',kind=profile?'profile':'relationship';
 if(envelope.deviceId!==ctx.deviceId)fail(403,'DEVICE_MISMATCH');if(envelope.datasetEpoch!==ctx.datasetEpoch)fail(409,'DATASET_CHANGED');
 if(profile)authorize(ctx,id);else if(ctx.role!=='admin')fail(403,'FORBIDDEN');
 const key=[ctx.role,ctx.deviceId,ctx.datasetEpoch,envelope.operationId],digest=requestHash('PUT',path,envelope),prior=db.prepare('SELECT * FROM operation_receipts WHERE role=? AND device_id=? AND dataset_epoch=? AND operation_id=?').get(...key);
 if(prior){if(prior.request_hash!==digest)fail(409,'IDEMPOTENCY_MISMATCH');return{status:prior.status_code,result:JSON.parse(prior.result_json),replayed:true}}
 const before=profile?db.prepare('SELECT * FROM profiles WHERE role=?').get(id):db.prepare('SELECT * FROM relationship_settings WHERE id=?').get(id);
 if((before?.revision??null)!==envelope.expectedRevision)fail(409,'REVISION_CONFLICT');
 const revision=(before?.revision??0)+1,p=envelope.payload;
 if(profile){
  if(p.avatarAssetId){const a=db.prepare("SELECT * FROM media_assets WHERE asset_id=? AND state='verified' AND source_verified=1 AND source_sha256=sha256").get(p.avatarAssetId);if(!a)fail(409,'MEDIA_NOT_VERIFIED');if(ctx.role!=='admin'&&a.owner_role!==ctx.role&&before?.avatar_asset_id!==a.asset_id)fail(403,'FORBIDDEN')}
  db.prepare('INSERT INTO profiles VALUES (?,?,?,?,?) ON CONFLICT(role) DO UPDATE SET name=excluded.name,avatar_asset_id=excluded.avatar_asset_id,revision=excluded.revision,updated_at=excluded.updated_at').run(id,p.name,p.avatarAssetId,revision,now);
  db.prepare("UPDATE media_links SET deleted_at=?,revision=? WHERE owner_type='profile' AND owner_id=? AND deleted_at IS NULL").run(now,revision,'profile:'+id);
  if(p.avatarAssetId)db.prepare('INSERT INTO media_links VALUES (?,?,?,?,?,?,?,NULL)').run(crypto.randomUUID(),'couple-lab','profile','profile:'+id,p.avatarAssetId,0,revision);
 }else db.prepare('INSERT INTO relationship_settings VALUES (?,?,?,?) ON CONFLICT(id) DO UPDATE SET start_date=excluded.start_date,revision=excluded.revision,updated_at=excluded.updated_at').run(id,p.date,revision,now);
 if(abort())fail(503,'TRANSACTION_ABORTED');
 const result={kind,id,revision};db.prepare('INSERT INTO change_log(entity_type,entity_id,revision,operation_id,event_type,at) VALUES (?,?,?,?,?,?)').run(kind,id,revision,envelope.operationId,'PUT',now);
 db.prepare('INSERT INTO operation_receipts VALUES (?,?,?,?,?,?,?,?,?,?,?)').run(...key,digest,200,JSON.stringify(result),kind,id,revision,now);
 return{status:200,result,replayed:false};
 }).immediate()}
