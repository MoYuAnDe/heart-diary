import {fail,authorize} from '../auth/authorize.mjs';
import {readEntries,purgeMarker} from '../entries/queries.mjs';
import {unlinkWishes,unlinkDeletedWishes} from '../wishes/entry-links.mjs';
import {invalidateMonthlyRefs} from '../features/monthly-invalidation.mjs';
import {removeEntrySourceCopies} from './source-copies.mjs';
import {recordBusinessEvent} from '../admin/audit.mjs';
import {entryLocationSchemaVersion} from '../db/migrations/028-entry-locations.mjs';
import {syncEntryCity} from '../entries/location.mjs';

export function listTrash(db,ctx){return db.prepare("SELECT entity_id id,owner_role,deleted_revision,deleted_at,actor_role FROM tombstones WHERE entity_type='entry' AND restored_revision IS NULL"+(ctx.role==='admin'?'':' AND owner_role=?')).all(...(ctx.role==='admin'?[]:[ctx.role]))}

export function purgeEntry(db,ctx,envelope,now){
 const id=envelope.payload.entryId,entries=readEntries(db),tomb=db.prepare("SELECT * FROM tombstones WHERE couple_id='couple-lab' AND entity_id=? AND entity_type IN ('entry','entry_purge')").get(id),entry=entries.find(e=>e.id===id);
 const owner=entry?.owner_role??tomb?.owner_role;if(!owner)fail(404,'NOT_FOUND');authorize(ctx,owner);
 if(entry||!tomb||tomb.restored_revision!==null)fail(409,'ENTRY_NOT_DELETED');
 if(envelope.expectedRevision!==tomb.deleted_revision)fail(409,'REVISION_CONFLICT');
 const marker=purgeMarker(db,id);if(marker)return {id,revision:marker.revision,deleted:true,purged:true};
 const version=db.prepare("SELECT revision FROM entity_versions WHERE couple_id='couple-lab' AND entity_type='entry' AND entity_id=?").get(id);
 if(version?.revision!==envelope.expectedRevision)fail(409,'REVISION_CONFLICT');
 const revision=version.revision+1;
 recordBusinessEvent(db,ctx,{eventType:'entry_purged',owner,targetType:'entry',targetId:id,operationId:envelope.operationId,
  before:{revision:version.revision,state:'deleted'},after:{revision,state:'purged'}},now);
 const schema=db.prepare('SELECT schema_version FROM dataset_meta').get().schema_version;
 const rootRow=db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get(),root=JSON.parse(rootRow.payload),commentIds=new Set(schema>=10?db.prepare('SELECT id FROM entry_comments WHERE entry_id=?').all(id).map(c=>c.id):[]);
 removeEntrySourceCopies(root,id,commentIds,now);const cleaned=JSON.stringify(root);
 if(cleaned!==rootRow.payload)db.prepare("UPDATE diary SET payload=?,version=version+1 WHERE id='couple-lab'").run(cleaned);
 if(schema>=14)invalidateMonthlyRefs(db,[],[{kind:'entry',id}]);
 if(schema>=6){
  unlinkWishes(db,id,envelope.operationId,now);
  unlinkDeletedWishes(db,id,now);
 }
 // Delete projections before their parents. Shared asset rows and all files,
 // album data and local drafts remain outside the purge transaction.
 db.prepare("DELETE FROM notifications WHERE (entity_type='entry' AND entity_id=?) OR parent_entity_id=?").run(id,id);
 if(schema>=10){
  if(schema>=11)db.prepare("DELETE FROM read_receipts WHERE content_type='entry_comment' AND content_id IN (SELECT id FROM entry_comments WHERE entry_id=?)").run(id);
  db.prepare('DELETE FROM entry_comment_history WHERE comment_id IN (SELECT id FROM entry_comments WHERE entry_id=?)').run(id);
  db.prepare("DELETE FROM notifications WHERE entity_type='entry_comment' AND entity_id IN (SELECT id FROM entry_comments WHERE entry_id=?)").run(id);
  db.prepare('DELETE FROM entry_comments WHERE entry_id=?').run(id);
 }
 db.prepare("DELETE FROM history_media WHERE history_id IN (SELECT history_id FROM entity_history WHERE couple_id='couple-lab' AND entity_type='entry' AND entity_id=?)").run(id);
 db.prepare("DELETE FROM entity_history WHERE couple_id='couple-lab' AND entity_type='entry' AND entity_id=?").run(id);
 db.prepare("DELETE FROM media_links WHERE couple_id='couple-lab' AND owner_type='entry' AND owner_id=?").run(id);
 if(schema>=3)db.prepare('DELETE FROM entry_photos WHERE entry_id=?').run(id);
 if(schema>=entryLocationSchemaVersion){
  syncEntryCity(db,id,null);
  db.prepare(`UPDATE operation_receipts SET result_json=json_remove(result_json,'$.location')
    WHERE entity_type='entry' AND entity_id=? AND json_type(result_json,'$.location') IS NOT NULL`).run(id);
 }
 if(schema>=2){db.prepare('DELETE FROM entry_mood_assignments WHERE entry_id=?').run(id);db.prepare('DELETE FROM entry_orders WHERE entry_id=?').run(id)}
 db.prepare("UPDATE entity_versions SET entity_type='entry_purge',revision=?,updated_at=? WHERE couple_id='couple-lab' AND entity_type='entry' AND entity_id=?").run(revision,now,id);
 db.prepare("UPDATE tombstones SET entity_type='entry_purge' WHERE couple_id='couple-lab' AND entity_type='entry' AND entity_id=?").run(id);
 return {id,revision,deleted:true,purged:true};
}
