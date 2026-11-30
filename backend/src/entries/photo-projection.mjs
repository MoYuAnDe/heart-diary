// Legacy assetId is exact only for a single photo; multi-photo identity is ordered.
export function photoAliasMatches(entry,maxPhotos=9){
 if(entry.apiVersion!==2)return true;
 return Array.isArray(entry.photos)&&entry.photos.length<=maxPhotos&&entry.photos.every((p,i)=>p&&p.sortOrder===i)&&new Set(entry.photos.map(p=>p.attachmentId)).size===entry.photos.length&&(entry.photos.length===1?entry.photos[0]?.assetId===entry.assetId:entry.assetId===undefined);
}
export function photoProjectionMatches(entry,links){
 if(!photoAliasMatches(entry))return false;
 const photos=entry.apiVersion===2?entry.photos:entry.assetId?[{assetId:entry.assetId,sortOrder:0}]:[],ordered=[...links].sort((a,b)=>a.sort_order-b.sort_order);
 return ordered.length===photos.length&&ordered.every((l,i)=>l.asset_id===photos[i].assetId&&l.sort_order===photos[i].sortOrder);
}
