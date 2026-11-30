import fs from 'node:fs';import {fail} from '../auth/authorize.mjs';import {sha} from './publish.mjs';
import {readEntries} from '../entries/queries.mjs';

const jsonIds='SELECT value FROM json_each(?)';
const queryIds=ids=>JSON.stringify([...new Set(ids)]);

// This is the same active-entry-first rule as ownerFor, evaluated in bulk.
function readEntryOwners(db,entries,ids){
 const owners=new Map();
 for(const entry of entries)if(!owners.has(entry.id))owners.set(entry.id,entry.owner_role);
 const missing=ids.filter(id=>owners.get(id)==null);
 if(missing.length)for(const row of db.prepare(`SELECT entity_id,owner_role FROM tombstones WHERE restored_revision IS NULL AND entity_id IN (${jsonIds}) ORDER BY rowid`).all(queryIds(missing))){
  if(owners.get(row.entity_id)==null)owners.set(row.entity_id,row.owner_role);
 }
 return owners;
}

// One batch for a directory, or one asset for the existing file endpoint. This
// reads only database facts; actual bytes are verified by openMedia as before.
export function readMediaAccess(db,ctx,assets){
 const publicToCaller=new Set(),reusableStickers=new Set();
 if(!assets.length)return {publicToCaller,reusableStickers};
 const ids=queryIds(assets.map(a=>a.asset_id));
 const tables=new Set(db.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name IN ('album_photos','stickers','small_notes','entry_comments')").all().map(row=>row.name));
 const albumRule=tables.has('album_photos')?" AND (l.owner_type<>'album-photo' OR EXISTS(SELECT 1 FROM album_photos p WHERE p.id=l.owner_id AND p.asset_id=l.asset_id AND p.deleted_at IS NULL))":'';
 for(const row of db.prepare(`SELECT DISTINCT l.asset_id FROM media_links l WHERE l.asset_id IN (${jsonIds}) AND l.deleted_at IS NULL${albumRule}`).all(ids))publicToCaller.add(row.asset_id);
 for(const row of db.prepare(`SELECT DISTINCT l.asset_id FROM media_links l JOIN tombstones t ON t.entity_id=l.owner_id WHERE l.owner_type='entry' AND l.asset_id IN (${jsonIds}) AND t.owner_role=?`).all(ids,ctx.role))publicToCaller.add(row.asset_id);
 const history=db.prepare(`SELECT DISTINCT hm.asset_id,h.entity_id FROM history_media hm JOIN entity_history h ON h.history_id=hm.history_id WHERE hm.asset_id IN (${jsonIds})`).all(ids);

 const verified=assets.filter(a=>a.state==='verified'&&a.source_verified===1&&a.source_sha256===a.sha256);
 const stickers=tables.has('stickers')&&verified.length?db.prepare(`SELECT id,asset_id,enabled FROM stickers WHERE state='ready' AND asset_id IN (${jsonIds})`).all(queryIds(verified.map(a=>a.asset_id))):[];
 for(const sticker of stickers)if(sticker.enabled===1){
  reusableStickers.add(sticker.asset_id);publicToCaller.add(sticker.asset_id);
 }
 const disabled=stickers.filter(s=>!reusableStickers.has(s.asset_id));
 if(!history.length&&!disabled.length)return {publicToCaller,reusableStickers};

 const entries=readEntries(db),activeEntries=new Set(entries.map(e=>e.id));
 const commentRefs=[],parentIds=history.map(h=>h.entity_id),references=new Set(),shared=new Set();
 if(disabled.length){
  const stickerIds=queryIds(disabled.map(s=>s.id));
  for(const entry of entries)if(entry.stickerId)shared.add(entry.stickerId);
  const historicalStickers="json_extract(snapshot_json,'$.entry.stickerId')";
  for(const row of db.prepare(`SELECT DISTINCT ${historicalStickers} AS id FROM entity_history WHERE ${historicalStickers} IN (${jsonIds})`).all(stickerIds))shared.add(row.id);
  if(tables.has('small_notes')){
   const noteSticker="json_extract(payload_json,'$.stickerId')";
   for(const row of db.prepare(`SELECT DISTINCT ${noteSticker} AS id FROM small_notes WHERE ${noteSticker} IN (${jsonIds})`).all(stickerIds))shared.add(row.id);
  }
  if(tables.has('entry_comments')){
   const commentSticker="json_extract(payload_json,'$.stickerId')";
   for(const row of db.prepare(`SELECT ${commentSticker} AS id,entry_id,deleted_at FROM entry_comments WHERE ${commentSticker} IN (${jsonIds})`).all(stickerIds)){
    if(row.deleted_at===null&&activeEntries.has(row.entry_id))shared.add(row.id);
    else commentRefs.push(row);
   }
   const historySticker="json_extract(h.snapshot_json,'$.stickerId')";
   for(const row of db.prepare(`SELECT DISTINCT ${historySticker} AS id,c.entry_id FROM entry_comment_history h JOIN entry_comments c ON c.id=h.comment_id WHERE ${historySticker} IN (${jsonIds})`).all(stickerIds))commentRefs.push(row);
   for(const row of commentRefs)parentIds.push(row.entry_id);
  }
 }
 const owners=readEntryOwners(db,entries,parentIds);
 for(const row of history)if(owners.get(row.entity_id)===ctx.role)publicToCaller.add(row.asset_id);
 const allowedHistory=new Set();
 for(const row of commentRefs){
  references.add(row.id);
  const owner=owners.get(row.entry_id);
  if(owner&&(ctx.role==='admin'||ctx.role===owner))allowedHistory.add(row.id);
 }
 for(const sticker of disabled){
  if(shared.has(sticker.id)||references.has(sticker.id))reusableStickers.add(sticker.asset_id);
  if(shared.has(sticker.id)||allowedHistory.has(sticker.id))publicToCaller.add(sticker.asset_id);
 }
 return {publicToCaller,reusableStickers};
}

export function canReadMedia(ctx,asset,access){
 return ctx.role==='admin'||ctx.role===asset.owner_role||access.publicToCaller.has(asset.asset_id);
}

export function openMedia(db,ctx,root,assetId,variant,headers){
 const a=db.prepare('SELECT * FROM media_assets WHERE asset_id=?').get(assetId);if(!a)fail(404,'NOT_FOUND');
 if(!canReadMedia(ctx,a,readMediaAccess(db,ctx,[a])))fail(403,'FORBIDDEN');if(a.state!=='verified')fail(409,'MEDIA_NOT_READY');
 const row=variant==='original'?a:db.prepare("SELECT * FROM media_variants WHERE asset_id=? AND variant=? AND state='ready'").get(assetId,variant);
 if(!row)fail(404,'NOT_FOUND');const bytes=fs.readFileSync(root+'/'+row.relative_key);if(bytes.length!==row.bytes||sha(bytes)!==row.sha256)fail(503,'MEDIA_INTEGRITY_FAILURE');
 const derivedMime=bytes.subarray(0,8).equals(Buffer.from([137,80,78,71,13,10,26,10]))?'image/png':bytes.toString('ascii',0,4)==='RIFF'&&bytes.toString('ascii',8,12)==='WEBP'?'image/webp':null;if(variant!=='original'&&!derivedMime)fail(503,'MEDIA_INTEGRITY_FAILURE');
 const responseHeaders={'content-type':variant==='original'?a.mime:derivedMime,'content-length':String(bytes.length),'etag':'"'+row.sha256+'"','accept-ranges':'bytes','cache-control':'private, no-cache','x-content-type-options':'nosniff'};
 if(headers['if-none-match']===responseHeaders.etag)return {status:304,headers:responseHeaders};
 if(headers.range){const match=/^bytes=(\d+)-(\d*)$/.exec(headers.range);if(!match)fail(416,'INVALID_RANGE');const start=Number(match[1]),end=match[2]?Number(match[2]):bytes.length-1;if(!Number.isSafeInteger(start)||!Number.isSafeInteger(end)||start>end||start>=bytes.length||end>=bytes.length)fail(416,'INVALID_RANGE');responseHeaders['content-range']=`bytes ${start}-${end}/${bytes.length}`;responseHeaders['content-length']=String(end-start+1);return {status:206,headers:responseHeaders,bytes:bytes.subarray(start,end+1)}}
 return {status:200,headers:responseHeaders,bytes};
}
