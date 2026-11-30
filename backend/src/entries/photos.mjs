import {fail} from '../auth/authorize.mjs';
// Attachment identity belongs permanently to one parent and one immutable asset.
export function validatePhotoSet(db,ctx,{entryId,photos,expectedOrderRevision}){
 const order=db.prepare('SELECT order_revision FROM entry_orders WHERE entry_id=?').get(entryId)?.order_revision??0;
 if(order!==expectedOrderRevision)fail(409,'REVISION_CONFLICT');
 if(!Array.isArray(photos)||photos.length>9||photos.some((p,i)=>p.sortOrder!==i||p.attachmentId===p.assetId)||new Set(photos.map(p=>p.attachmentId)).size!==photos.length)fail(400,'INVALID_ENTRY');
 for(const p of photos){const asset=db.prepare("SELECT * FROM media_assets WHERE asset_id=? AND state='verified' AND source_verified=1 AND source_sha256=sha256").get(p.assetId),previous=db.prepare('SELECT * FROM entry_photos WHERE attachment_id=?').get(p.attachmentId);if(!asset)fail(409,'MEDIA_NOT_VERIFIED');if(asset.owner_role!==ctx.role&&ctx.role!=='admin'&&!(previous?.entry_id===entryId&&previous.asset_id===p.assetId))fail(403,'FORBIDDEN');if(previous&&(previous.entry_id!==entryId||previous.asset_id!==p.assetId))fail(409,'ATTACHMENT_IDENTITY_CONFLICT')}
 return structuredClone(photos);
}
export function replaceEntryPhotos(db,ctx,{entryId,photos,revision,expectedOrderRevision},now){
 validatePhotoSet(db,ctx,{entryId,photos,expectedOrderRevision});
 db.prepare("UPDATE entry_photos SET deleted_at=?,state='detached',revision=?,updated_at=? WHERE entry_id=? AND deleted_at IS NULL").run(now,revision,now,entryId);
 for(const p of photos){const a=db.prepare('SELECT * FROM media_assets WHERE asset_id=?').get(p.assetId);db.prepare("INSERT INTO entry_photos VALUES (?,?,?,?,?,?,?,?,?,?,NULL) ON CONFLICT(attachment_id) DO UPDATE SET sort_order=excluded.sort_order,revision=excluded.revision,state='attached',updated_at=excluded.updated_at,deleted_at=NULL").run(p.attachmentId,entryId,p.assetId,a.owner_role,a.origin_kind,p.sortOrder,revision,'attached',now,now)}
 return{orderRevision:expectedOrderRevision+1};
}
export function authorityMatches(entry,rows,revision){
 if(entry.apiVersion!==2)return rows.length===0;
 const ordered=[...rows].sort((a,b)=>a.sort_order-b.sort_order);
 return ordered.length===entry.photos.length&&ordered.every((p,i)=>p.attachment_id===entry.photos[i].attachmentId&&p.asset_id===entry.photos[i].assetId&&p.entry_id===entry.id&&p.sort_order===i&&p.state==='attached'&&p.deleted_at===null&&p.revision===revision);
}
export const attachmentHasProvenance=(a,snapshots)=>snapshots.some(e=>e?.id===a.entry_id&&e.apiVersion===2&&Array.isArray(e.photos)&&e.photos.some(p=>p.attachmentId===a.attachment_id&&p.assetId===a.asset_id));
