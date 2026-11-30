import crypto from 'node:crypto';
import {authorize,fail} from '../auth/authorize.mjs';
import {decodeSnapshot} from '../history/snapshot.mjs';
import {recordHistory} from '../history/record.mjs';
import {fileIdentity} from '../media/publish.mjs';
import {readEntries,ownerFor,assertNotPurged} from './queries.mjs';
import {photoProjectionMatches} from './photo-projection.mjs';
import {replaceEntryPhotos} from './photos.mjs';
import {hasDiaryEntryLocations,syncEntryCity,validStoredEntryLocation} from './location.mjs';

export function restoredEntrySnapshot(entry,currentOrder){const after=structuredClone(entry);if(after.apiVersion===2){if(!Number.isSafeInteger(currentOrder)||currentOrder<1)fail(409,'HISTORY_RELATION_CONFLICT');after.orderRevision=currentOrder+1}return after;}
export function restoreEntry(db,ctx,envelope,now,mediaRoot){
 const id=envelope.payload.entryId,owner=ownerFor(db,id);if(!owner)fail(404,'NOT_FOUND');authorize(ctx,owner);
 assertNotPurged(db,id);
 const revision=db.prepare('SELECT revision FROM entity_versions WHERE entity_id=?').get(id)?.revision;if(revision!==envelope.expectedRevision)fail(409,'REVISION_CONFLICT');
 const tombstone=db.prepare('SELECT * FROM tombstones WHERE entity_id=? AND restored_revision IS NULL').get(id);
 const h=envelope.payload.historyId?db.prepare('SELECT * FROM entity_history WHERE history_id=? AND entity_id=?').get(envelope.payload.historyId,id):tombstone?db.prepare('SELECT * FROM entity_history WHERE entity_id=? AND to_revision=?').get(id,tombstone.deleted_revision):null;
 if(!h)fail(409,'HISTORY_PARENT_CONFLICT');const snapshot=decodeSnapshot(h.snapshot_json),after=restoredEntrySnapshot(snapshot.entry,snapshot.entry.apiVersion===2?db.prepare('SELECT order_revision FROM entry_orders WHERE entry_id=?').get(id)?.order_revision:undefined);
 if(after.id!==id||after.owner_role!==owner||snapshot.deleted)fail(409,'HISTORY_RELATION_CONFLICT');
 const locationSupported=hasDiaryEntryLocations(db);
 if(locationSupported&&Object.hasOwn(after,'location')&&!validStoredEntryLocation(after.location))
  fail(409,'HISTORY_RELATION_CONFLICT');
 const ids=snapshot.links.map(l=>l.asset_id);if(!photoProjectionMatches(after,snapshot.links))fail(409,'HISTORY_RELATION_CONFLICT');
 for(const assetId of ids){const a=db.prepare("SELECT * FROM media_assets WHERE asset_id=? AND state='verified'").get(assetId);if(!a)fail(409,'HISTORY_MEDIA_NOT_READY');const f=fileIdentity(mediaRoot+'/'+a.relative_key);if(f.sha256!==a.sha256||f.bytes!==a.bytes)fail(503,'MEDIA_INTEGRITY_FAILURE')}
 const entries=readEntries(db),index=entries.findIndex(e=>e.id===id);const latest=tombstone?db.prepare('SELECT snapshot_json FROM entity_history WHERE entity_id=? AND to_revision=?').get(id,tombstone.deleted_revision):null;
 const before=index>=0?entries[index]:latest?decodeSnapshot(latest.snapshot_json).entry:null;
 const links=index>=0?db.prepare("SELECT * FROM media_links WHERE owner_type='entry' AND owner_id=? AND deleted_at IS NULL").all(id):latest?decodeSnapshot(latest.snapshot_json).links:[];
 recordHistory(db,ctx,before,links,revision,revision+1,envelope.operationId,now,index<0);
 if(index>=0)entries[index]=after;else entries.push(after);
 const root=JSON.parse(db.prepare('SELECT payload FROM diary WHERE id=?').get('couple-lab').payload);root.entries=entries;
 db.prepare('UPDATE diary SET payload=?,version=version+1 WHERE id=?').run(JSON.stringify(root),'couple-lab');
 if(locationSupported)syncEntryCity(db,id,after.location);
 db.prepare('UPDATE entity_versions SET revision=?,updated_at=? WHERE entity_id=?').run(revision+1,now,id);
 if(after.apiVersion===2){if(db.prepare('SELECT schema_version FROM dataset_meta').get().schema_version>=3)replaceEntryPhotos(db,ctx,{entryId:id,photos:after.photos,revision:revision+1,expectedOrderRevision:after.orderRevision-1},now);db.prepare('UPDATE entry_orders SET order_revision=? WHERE entry_id=?').run(after.orderRevision,id);db.prepare('DELETE FROM entry_mood_assignments WHERE entry_id=?').run(id);if(after.moodOptionId)db.prepare('INSERT INTO entry_mood_assignments VALUES (?,?)').run(id,after.moodOptionId)}
 db.prepare("UPDATE media_links SET deleted_at=?,revision=? WHERE owner_type='entry' AND owner_id=? AND deleted_at IS NULL").run(now,revision+1,id);
 for(const link of [...snapshot.links].sort((a,b)=>a.sort_order-b.sort_order))db.prepare('INSERT INTO media_links VALUES (?,?,?,?,?,?,?,NULL)').run(crypto.randomUUID(),'couple-lab','entry',id,link.asset_id,link.sort_order,revision+1);
 if(tombstone)db.prepare('UPDATE tombstones SET restored_revision=? WHERE entity_id=?').run(revision+1,id);
 return {id,revision:revision+1,deleted:false,restoredFrom:h.history_id};
}
