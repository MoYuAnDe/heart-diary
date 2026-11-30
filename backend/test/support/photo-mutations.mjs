// Fixed faults affect only the worker's newly copied synthetic database.
export function mutatePhotoReference(db,kind){
 if(kind==='authority-missing'){db.exec('DELETE FROM entry_photos WHERE attachment_id=(SELECT attachment_id FROM entry_photos WHERE deleted_at IS NULL LIMIT 1)');return}
 if(kind==='authority-parent'){db.exec("UPDATE entry_photos SET entry_id='wrong-parent' WHERE attachment_id=(SELECT attachment_id FROM entry_photos WHERE deleted_at IS NULL LIMIT 1)");return}
 if(kind==='authority-orphan'){db.exec("INSERT INTO entry_photos SELECT 'phantom-attachment',entry_id,asset_id,uploader_role,origin_kind,sort_order,revision,'detached',created_at,updated_at,updated_at FROM entry_photos WHERE deleted_at IS NULL LIMIT 1");return}
 const historical=kind.startsWith('history-'),part=kind.replace(/^(current|history)-/,'');let entry,save;
 if(historical){const row=db.prepare('SELECT history_id,snapshot_json FROM entity_history').all().find(r=>JSON.parse(r.snapshot_json).entry?.apiVersion===2&&JSON.parse(r.snapshot_json).entry.photos.length);if(!row)throw Error('PHOTO_HISTORY_FIXTURE_REQUIRED');const snapshot=JSON.parse(row.snapshot_json);entry=snapshot.entry;save=()=>db.prepare('UPDATE entity_history SET snapshot_json=? WHERE history_id=?').run(JSON.stringify(snapshot),row.history_id)}
 else{const root=JSON.parse(db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get().payload);entry=root.entries.find(e=>e.apiVersion===2&&e.photos.length);if(!entry)throw Error('PHOTO_CURRENT_FIXTURE_REQUIRED');save=()=>db.prepare("UPDATE diary SET payload=? WHERE id='couple-lab'").run(JSON.stringify(root))}
 if(part==='asset')entry.photos[0].assetId='synthetic-wrong-asset';else if(part==='remove')entry.photos=[];else if(part==='alias')delete entry.assetId;else throw Error('FIXED_PHOTO_FAULT_REQUIRED');save();
}
