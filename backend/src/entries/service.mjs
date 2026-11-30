import crypto from 'node:crypto';import {fail} from '../auth/authorize.mjs';
import {recordHistory} from '../history/record.mjs';
import {readEntries} from './queries.mjs';
import {entryLocationSchemaVersion} from '../db/migrations/028-entry-locations.mjs';
import {syncEntryCity} from './location.mjs';
export function saveEntry(db,ctx,envelope,method,now){
 const id=envelope.payload.entryId,entries=readEntries(db),index=entries.findIndex(e=>e.id===id),before=index>=0?entries[index]:null;
 const current=db.prepare('SELECT revision FROM entity_versions WHERE entity_id=?').get(id)?.revision??null;
 if(current!==envelope.expectedRevision)fail(409,'REVISION_CONFLICT');
 if(db.prepare('SELECT 1 FROM tombstones WHERE entity_id=? AND restored_revision IS NULL').get(id))fail(409,'ENTRY_DELETED');
 const revision=(current??0)+1;
 const beforeLinks=db.prepare("SELECT * FROM media_links WHERE owner_type='entry' AND owner_id=? AND deleted_at IS NULL").all(id);
 recordHistory(db,ctx,before,beforeLinks,current,revision,envelope.operationId,now);
 if(method==='DELETE'){
  if(!before)fail(404,'NOT_FOUND');entries.splice(index,1);
  if(before.apiVersion===2)db.prepare('UPDATE entry_orders SET order_revision=order_revision+1 WHERE entry_id=?').run(id);
  const schema=db.prepare('SELECT schema_version FROM dataset_meta').get().schema_version;
  if(schema>=3)db.prepare("UPDATE entry_photos SET deleted_at=?,state='detached',revision=?,updated_at=? WHERE entry_id=? AND deleted_at IS NULL").run(now,revision,now,id);
  if(schema>=entryLocationSchemaVersion)syncEntryCity(db,id,null);
  db.prepare('INSERT INTO tombstones VALUES (?,?,?,?,?,?,?,NULL) ON CONFLICT(couple_id,entity_type,entity_id) DO UPDATE SET deleted_revision=excluded.deleted_revision,deleted_at=excluded.deleted_at,actor_role=excluded.actor_role,restored_revision=NULL').run('couple-lab','entry',id,before.owner_role,revision,now,ctx.role);
 }else{
  if(envelope.payload.assetId){const media=db.prepare("SELECT * FROM media_assets WHERE asset_id=? AND state='verified'").get(envelope.payload.assetId);if(!media)fail(409,'MEDIA_NOT_VERIFIED');if(media.owner_role!==ctx.role&&ctx.role!=='admin'&&before?.assetId!==media.asset_id)fail(403,'FORBIDDEN')}
  const after={id,owner_role:before?.owner_role??ctx.role,date:envelope.payload.date,text:envelope.payload.text,...(envelope.payload.assetId?{assetId:envelope.payload.assetId}:{})};if(before)entries[index]=after;else entries.push(after);
 }
 db.prepare("UPDATE media_links SET deleted_at=?,revision=? WHERE owner_type='entry' AND owner_id=? AND deleted_at IS NULL").run(now,revision,id);
 if(method!=='DELETE'&&envelope.payload.assetId)db.prepare('INSERT INTO media_links VALUES (?,?,?,?,?,?,?,NULL)').run(crypto.randomUUID(),'couple-lab','entry',id,envelope.payload.assetId,0,revision);
 const root=JSON.parse(db.prepare('SELECT payload FROM diary WHERE id=?').get('couple-lab').payload);root.entries=entries;
 db.prepare('UPDATE diary SET payload=?,version=version+1 WHERE id=?').run(JSON.stringify(root),'couple-lab');
 db.prepare('INSERT INTO entity_versions VALUES (?,?,?,?,?) ON CONFLICT(couple_id,entity_type,entity_id) DO UPDATE SET revision=excluded.revision,updated_at=excluded.updated_at').run('couple-lab','entry',id,revision,now);return {id,revision,deleted:method==='DELETE'};
}
