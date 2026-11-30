import crypto from 'node:crypto';import {fail,authorize} from '../auth/authorize.mjs';import {parseEntryV2} from './contract.mjs';import {recordHistory} from '../history/record.mjs';
import {validatePhotoSet,replaceEntryPhotos} from './photos.mjs';
import {entryLocationSchemaVersion} from '../db/migrations/028-entry-locations.mjs';
import {normalizeEntryLocation,syncEntryCity} from './location.mjs';
export function resolveEntryAuthor(ctx,before,p){const owner=before?.owner_role??(ctx.role==='admin'?p.authorRole:ctx.role);if(!owner)fail(400,'AUTHOR_REQUIRED');if(!['peng','ping'].includes(owner))fail(409,'AUTHOR_REVIEW_REQUIRED');if(before)authorize(ctx,owner);if(p.authorRole&&p.authorRole!==owner)fail(403,'AUTHOR_IMMUTABLE');return owner;}
export function saveEntryV2(db,ctx,input,now){
 const envelope=parseEntryV2(input),p=envelope.payload,id=p.entryId,row=db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get(),root=JSON.parse(row.payload),entries=root.entries,index=entries.findIndex(e=>e.id===id),before=entries[index],owner=resolveEntryAuthor(ctx,before,p);
 const current=db.prepare('SELECT revision FROM entity_versions WHERE entity_id=?').get(id)?.revision??null,order=db.prepare('SELECT order_revision FROM entry_orders WHERE entry_id=?').get(id)?.order_revision??0;
 if(current!==envelope.expectedRevision||order!==p.expectedOrderRevision)fail(409,'REVISION_CONFLICT');if(db.prepare('SELECT 1 FROM tombstones WHERE entity_id=? AND restored_revision IS NULL').get(id))fail(409,'ENTRY_DELETED');
 for(const [field,table]of [['moodOptionId','entry_moods'],['stickerId','stickers']])if(p[field]){const value=db.prepare('SELECT * FROM '+table+' WHERE id=?').get(p[field]);if(!value||value.enabled!==1&&before?.[field]!==p[field]||table==='stickers'&&value.state!=='ready')fail(409,'CATALOG_NOT_SELECTABLE')}
 const schema=db.prepare('SELECT schema_version FROM dataset_meta').get().schema_version;
 const locationChanged=Object.hasOwn(p,'location');
 if(locationChanged&&schema<entryLocationSchemaVersion)fail(426,'ENTRY_LOCATION_UNSUPPORTED');
 const location=locationChanged?normalizeEntryLocation(p.location,now):null;
 if(schema>=3)validatePhotoSet(db,ctx,p);else{if(p.photos.length>1)fail(409,'PHOTO_SCHEMA_UPGRADE_REQUIRED');for(const photo of p.photos){const a=db.prepare("SELECT * FROM media_assets WHERE asset_id=? AND state='verified' AND source_verified=1").get(photo.assetId);if(!a)fail(409,'MEDIA_NOT_VERIFIED');if(a.owner_role!==ctx.role&&ctx.role!=='admin'&&!before?.photos?.some(x=>x.assetId===a.asset_id))fail(403,'FORBIDDEN')}}
 const revision=(current??0)+1,orderRevision=order+1,links=db.prepare("SELECT * FROM media_links WHERE owner_type='entry' AND owner_id=? AND deleted_at IS NULL ORDER BY sort_order").all(id);recordHistory(db,ctx,before,links,current,revision,envelope.operationId,now);
 if(schema>=3)replaceEntryPhotos(db,ctx,{...p,revision},now);
 const after={...before,id,apiVersion:2,owner_role:owner,authorRole:owner,author:owner==='peng'?0:1,date:p.date,time:p.time,text:p.text,why:p.why,mood:p.mood,moodOptionId:p.moodOptionId,stickerId:p.stickerId,favorite:p.favorite,memorial:p.memorial,photos:p.photos,orderRevision,legacyOrder:before?.legacyOrder??Math.max(-1,...entries.map(e=>e.legacyOrder??-1))+1};
 if(locationChanged){if(location)after.location=location;else delete after.location;syncEntryCity(db,id,location)}
 delete after.assetId;if(p.photos.length===1)after.assetId=p.photos[0].assetId;if(before)entries[index]=after;else entries.push(after);
 db.prepare("UPDATE diary SET payload=?,version=version+1 WHERE id='couple-lab'").run(JSON.stringify(root));db.prepare('INSERT INTO entity_versions VALUES (?,?,?,?,?) ON CONFLICT(couple_id,entity_type,entity_id) DO UPDATE SET revision=excluded.revision,updated_at=excluded.updated_at').run('couple-lab','entry',id,revision,now);
 db.prepare('INSERT INTO entry_orders VALUES (?,?) ON CONFLICT(entry_id) DO UPDATE SET order_revision=excluded.order_revision').run(id,orderRevision);db.prepare('DELETE FROM entry_mood_assignments WHERE entry_id=?').run(id);if(p.moodOptionId)db.prepare('INSERT INTO entry_mood_assignments VALUES (?,?)').run(id,p.moodOptionId);
 db.prepare("UPDATE media_links SET deleted_at=?,revision=? WHERE owner_type='entry' AND owner_id=? AND deleted_at IS NULL").run(now,revision,id);for(const photo of p.photos)db.prepare('INSERT INTO media_links VALUES (?,?,?,?,?,?,?,NULL)').run(crypto.randomUUID(),'couple-lab','entry',id,photo.assetId,photo.sortOrder,revision);
 return{id,revision,orderRevision,deleted:false,...(locationChanged?{location}:{})};
}
