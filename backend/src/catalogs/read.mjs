import {canReadMedia,readMediaAccess} from '../media/read.mjs';
import {readEntryMoods} from './entry-moods.mjs';
import {readStickers} from './stickers.mjs';

export const catalogManifestLimit=1_220_000;
export const readCatalog=db=>({moods:readEntryMoods(db),stickers:readStickers(db)});

export function readCatalogSnapshot(db,ctx){
 return db.transaction(()=>{
  const catalog=readCatalog(db),stickerMedia=Object.create(null);
  // Schema 2 introduced the public directory; its admin revision was added in schema 15.
  const hasRevision=db.prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name='catalog_meta'").get();
  const catalogRevision=hasRevision?db.prepare("SELECT revision FROM catalog_meta WHERE id='global'").get().revision:0;
  const assets=db.prepare(`SELECT a.asset_id,a.owner_role,a.state,a.source_verified,a.source_sha256,a.sha256
   FROM (SELECT DISTINCT asset_id FROM stickers WHERE state='ready') s JOIN media_assets a ON a.asset_id=s.asset_id
   WHERE a.state='verified' AND a.source_verified=1 AND a.source_sha256=a.sha256`).all();
  const access=readMediaAccess(db,ctx,assets);
  const readable=assets.filter(a=>access.reusableStickers.has(a.asset_id)&&canReadMedia(ctx,a,access)).map(a=>a.asset_id);
  if(readable.length){
   const variants=db.prepare(`SELECT asset_id,variant,sha256,bytes,width,height,generator_version AS generatorVersion
    FROM media_variants WHERE state='ready' AND variant IN ('thumb','preview')
    AND asset_id IN (SELECT value FROM json_each(?)) ORDER BY asset_id,variant`).all(JSON.stringify(readable));
   for(const {asset_id,variant,...descriptor} of variants)(stickerMedia[asset_id]??={})[variant]=descriptor;
  }
  return {...catalog,catalogFormat:1,catalogRevision,stickerMedia};
 })();
}
