import {validPrivateDraftBackup} from '../features/private-drafts.mjs';
import {completeCommentHistory} from '../features/comments-contract.mjs';
import {monthlyBundleFromDatabase,validMonthlyBundle,validateMonthlySources} from '../import/monthly-memories.mjs';
import {validQuestionBundle,questionTables} from '../db/migrations/008-questions.mjs';
import {validProfile,validRelationship} from '../features/couple-contract.mjs';
import {rows} from './policy.mjs';
import {checkSchema} from './policy.mjs';import {backupModule} from './modules.mjs';
import {photoProjectionMatches} from '../entries/photo-projection.mjs';
import {authorityMatches,attachmentHasProvenance} from '../entries/photos.mjs';
import {removeEntrySourceCopies} from '../trash/source-copies.mjs';
import {entryLocationSchemaVersion,diaryEntryCityTable} from '../db/migrations/028-entry-locations.mjs';
import {validStoredEntryLocation} from '../entries/location.mjs';
const relation=()=>{throw Error('BUSINESS_RELATION_FAILURE')},positive=n=>Number.isSafeInteger(n)&&n>0,roles=['peng','ping','admin'];
export function closure(db){
 const links=rows(db,'media_links'),history=rows(db,'entity_history'),historyMedia=rows(db,'history_media'),assets=rows(db,'media_assets'),versions=rows(db,'entity_versions'),tombs=rows(db,'tombstones'),ids=new Set([...links,...historyMedia].map(x=>x.asset_id)),diary=rows(db,'diary');
 if(diary.length!==1||diary[0].id!=='couple-lab'||!Number.isSafeInteger(diary[0].version)||diary[0].version<0)relation();let entries,root;try{root=JSON.parse(diary[0].payload);entries=root.entries}catch{relation()}if(!Array.isArray(entries)||new Set(entries.map(e=>e?.id)).size!==entries.length)relation();
 const schema=checkSchema(db),moduleVersion=schema>=3?2:1,attachments=schema>=3?rows(db,'entry_photos'):[];
 if(schema>=entryLocationSchemaVersion){
  const indexed=new Map(rows(db,diaryEntryCityTable).map(row=>[row.entry_id,row.city_code]));
  for(const entry of entries){
   if(Object.hasOwn(entry,'location')&&!validStoredEntryLocation(entry.location))relation();
   if(entry.location?.city?.code!==indexed.get(entry.id))relation();
   indexed.delete(entry.id);
  }
  if(indexed.size)relation();
  for(const row of history){
   let snapshot;try{snapshot=JSON.parse(row.snapshot_json).entry}catch{relation()}
   if(snapshot&&Object.hasOwn(snapshot,'location')&&!validStoredEntryLocation(snapshot.location))relation();
  }
 }
 if(schema>=15){
  const catalog=rows(db,'catalog_meta'),metadata=rows(db,'catalog_item_meta'),moods=rows(db,'entry_moods'),stickers=rows(db,'stickers');
  if(catalog.length!==1||catalog[0].id!=='global'||!positive(catalog[0].revision))relation();
  const pairs=[...moods.map(m=>['mood',m]),...stickers.map(s=>['sticker',s])];
  if(metadata.length!==pairs.length||metadata.some(m=>!pairs.some(([kind,row])=>kind===m.kind&&row.id===m.id)||![null,0,1].includes(m.used)||![m.legacy_label,m.created_at,m.updated_at].every(v=>v===null||typeof v==='string')))relation();
  for(const m of metadata){try{const source=JSON.parse(m.source_json);if(!source||typeof source!=='object'||Array.isArray(source))relation()}catch{relation()}}
 }
 if(schema>=19&&!validPrivateDraftBackup(db))relation();
 const album=schema>=13?rows(db,'album_photos'):[];
 if(schema>=18){
  const comments=rows(db,'album_comments'),photoIds=new Set(album.map(p=>p.id));
  if(!backupModule('album-comments',1).validate(comments)||comments.some(c=>!photoIds.has(c.photo_id)))relation();
  if(schema>=21){
   const deletions=rows(db,'album_comment_delete_history'),commentsById=new Map(comments.map(c=>[c.id,c]));
   if(!backupModule('album-comment-deletions',1).validate(deletions))relation();
   for(const deletion of deletions){
    const comment=commentsById.get(deletion.comment_id);
    if(!comment||comment.deleted_at!==deletion.deleted_at||comment.revision!==deletion.from_revision+1||
      comment.created_at>deletion.updated_at)relation();
   }
  }
 }
 if(schema>=14){const monthly=monthlyBundleFromDatabase(db);if(!validMonthlyBundle(monthly))relation();try{validateMonthlySources(db,monthly)}catch{relation()}}
 if(schema>=13){
  if(!backupModule('album-photos',1).validate(album))relation();const changes=rows(db,'album_photo_history');
  for(const photo of album){ids.add(photo.asset_id);const active=links.filter(l=>l.owner_type==='album-photo'&&l.owner_id===photo.id&&l.deleted_at===null),all=links.filter(l=>l.owner_type==='album-photo'&&l.owner_id===photo.id),history=changes.filter(h=>h.album_id===photo.id),value=JSON.parse(photo.payload_json);
   if(photo.deleted_at===null?(active.length!==1||active[0].asset_id!==photo.asset_id||active[0].revision!==photo.revision):active.length!==0)relation();
   if(all.length!==1||all[0].asset_id!==photo.asset_id||all[0].sort_order!==value.sortOrder||all[0].revision!==photo.revision||all[0].deleted_at!==photo.deleted_at||history.length!==photo.revision-1||new Set(history.map(h=>h.to_revision)).size!==history.length)relation();
   for(const h of history){if(!positive(h.from_revision)||h.to_revision!==h.from_revision+1||h.to_revision>photo.revision||!roles.includes(h.actor_role)||!Number.isSafeInteger(h.changed_at)||h.changed_at<0||typeof h.operation_id!=='string'||!h.operation_id||!backupModule('album-photos',1).validate([{...photo,payload_json:h.snapshot_json}]))relation();const prior=JSON.parse(h.snapshot_json);for(const key of ['id','assetId','uploaderRole','sortOrder','originalFilename','originalTakenAt','createdAt','hasOriginal','mediaProvenance'])if(JSON.stringify(prior[key])!==JSON.stringify(value[key]))relation()}
   const a=assets.find(a=>a.asset_id===photo.asset_id);if(value.hasOriginal&&a?.origin_kind==='legacy-album-display')relation();
  }
  if(changes.some(h=>!album.some(p=>p.id===h.album_id)))relation();
 }
 if(schema>=2){
  if(!backupModule('entries',moduleVersion).validate(entries))relation();for(const s of rows(db,'stickers')){ids.add(s.asset_id);if(!['ready'].includes(s.state)||![0,1].includes(s.enabled))relation()}
  const assignments=rows(db,'entry_mood_assignments'),moods=rows(db,'entry_moods'),orders=rows(db,'entry_orders');
  for(const e of entries.filter(e=>e.apiVersion===2)){if(!orders.some(o=>o.entry_id===e.id&&o.order_revision===e.orderRevision)||e.moodOptionId&&!assignments.some(a=>a.entry_id===e.id&&a.mood_id===e.moodOptionId)||e.stickerId&&!rows(db,'stickers').some(s=>s.id===e.stickerId))relation()}
  for(const a of assignments)if(!moods.some(m=>m.id===a.mood_id)||!versions.some(v=>v.entity_id===a.entry_id))relation();
 }
 if(schema>=12){const suggestions=rows(db,'suggestions');if(!backupModule('suggestions',1).validate(suggestions))relation();for(const n of rows(db,'notifications'))if(['suggestion_created','suggestion_status_changed'].includes(n.type)&&(n.entity_type!=='suggestion'||!suggestions.some(s=>s.id===n.entity_id)))relation();}
 if(schema>=11){
  const notifications=rows(db,'notifications'),receipts=rows(db,'read_receipts');if(!backupModule('notifications',1).validate(notifications)||!backupModule('read-receipts',1).validate(receipts))relation();
  for(const n of notifications){if(n.type==='entry_comment_created'){let m;try{m=JSON.parse(n.metadata)}catch{relation()}if(n.entity_type!=='entry_comment'||!n.parent_entity_id||!Array.isArray(m.commentIds)||!m.commentIds.length||new Set(m.commentIds).size!==m.commentIds.length||m.count!==m.commentIds.length||n.group_started_at===null||n.group_started_at>n.created_at||!m.commentIds.includes(n.entity_id)||m.commentIds.some(id=>!rows(db,'entry_comments').some(c=>c.id===id&&c.entry_id===n.parent_entity_id)))relation()}}
  for(const receipt of receipts){const c=rows(db,receipt.content_type==='small_note'?'small_notes':'entry_comments').find(c=>c.id===receipt.content_id);if(!c||receipt.content_revision!==null&&receipt.content_revision>c.revision)relation();const p=JSON.parse(c.payload_json);if(p.role===receipt.reader_role)relation()}
 }
 if(schema>=10){
  const comments=rows(db,'entry_comments'),changes=rows(db,'entry_comment_history');if(!backupModule('entry-comments',1).validate(comments)||!completeCommentHistory(comments,changes))relation();
  const reference=p=>{if(p.stickerId!==null){const s=rows(db,'stickers').find(s=>s.id===p.stickerId);if(!s)relation();ids.add(s.asset_id)}if(p.moodOptionId!==null&&!rows(db,'entry_moods').some(m=>m.id===p.moodOptionId))relation()};
  for(const c of comments){if(!versions.some(v=>v.entity_id===c.entry_id)||!entries.some(e=>e.id===c.entry_id)&&!tombs.some(t=>t.entity_id===c.entry_id))relation();reference(JSON.parse(c.payload_json))}
  const seen=new Set();for(const h of changes){const c=comments.find(c=>c.id===h.comment_id);let p;try{p=JSON.parse(h.snapshot_json)}catch{relation()}if(!c||!positive(h.from_revision)||h.to_revision!==h.from_revision+1||h.to_revision>c.revision||!roles.includes(h.actor_role)||!Number.isSafeInteger(h.changed_at)||typeof h.operation_id!=='string'||!h.operation_id||seen.has(h.comment_id+':'+h.to_revision)||!backupModule('entry-comments',1).validate([{...c,payload_json:h.snapshot_json}]))relation();seen.add(h.comment_id+':'+h.to_revision);reference(p)}
 }
 if(schema>=9&&!validQuestionBundle(Object.fromEntries(Object.entries(questionTables).map(([k,t])=>[k,rows(db,t)]))))relation();
 if(schema>=8&&!backupModule('daily-moods',1).validate(rows(db,'daily_moods')))relation();
 if(schema>=7){const notes=rows(db,'small_notes');if(!backupModule('small-notes',1).validate(notes))relation();for(const row of notes){const n=JSON.parse(row.payload_json);if(n.stickerId!=null){const s=rows(db,'stickers').find(s=>s.id===n.stickerId);if(!s)relation();ids.add(s.asset_id)}}}
 if(schema>=6&&!backupModule('wishes',1).validate(rows(db,'wishes')))relation();
 if(schema>=5&&!backupModule('events',1).validate(rows(db,'events')))relation();
 const profiles=schema>=4?rows(db,'profiles'):[],relationship=schema>=4?rows(db,'relationship_settings'):[];
 if(!profiles.every(validProfile)||relationship.length>1||!relationship.every(validRelationship))relation();
 for(const p of profiles){const active=links.filter(l=>l.owner_type==='profile'&&l.owner_id==='profile:'+p.role&&l.deleted_at===null);if(p.avatar_asset_id===null?active.length!==0:active.length!==1||active[0].asset_id!==p.avatar_asset_id||active[0].revision!==p.revision)relation()}
 const version=id=>versions.find(v=>v.entity_id===id&&v.entity_type==='entry'),entry=id=>entries.find(e=>e.id===id),tomb=id=>tombs.find(t=>t.entity_id===id&&t.entity_type==='entry'),owner=id=>entry(id)?.owner_role??tomb(id)?.owner_role;
 if(schema>=3){
  const snapshots=[...entries,...history.map(h=>{try{return JSON.parse(h.snapshot_json).entry}catch{return null}})];if(attachments.some(a=>!attachmentHasProvenance(a,snapshots)))relation();
  for(const e of entries)if(!authorityMatches(e,attachments.filter(a=>a.entry_id===e.id&&a.deleted_at===null),version(e.id)?.revision))relation();
  for(const a of attachments){const v=version(a.entry_id),asset=assets.find(s=>s.asset_id===a.asset_id);if(!v||!asset||a.uploader_role!==asset.owner_role||a.origin_kind!==asset.origin_kind||!positive(a.revision)||a.revision>v.revision||a.state!==(a.deleted_at===null?'attached':'detached')||a.deleted_at===null&&!entry(a.entry_id)||!links.some(l=>l.owner_type==='entry'&&l.owner_id===a.entry_id&&l.asset_id===a.asset_id))relation()}
 }
 for(const v of versions){
  if(v.entity_type==='entry_purge'){
   const t=tombs.find(t=>t.entity_type==='entry_purge'&&t.entity_id===v.entity_id);
   if(v.couple_id!=='couple-lab'||!t||t.couple_id!=='couple-lab'||!roles.includes(t.owner_role)||!roles.includes(t.actor_role)||!positive(t.deleted_revision)||v.revision!==t.deleted_revision+1||t.restored_revision!==null||!Number.isSafeInteger(t.deleted_at)||t.deleted_at<0||!Number.isSafeInteger(v.updated_at)||v.updated_at<t.deleted_at||versions.filter(x=>x.entity_id===v.entity_id).length!==1||tombs.filter(x=>x.entity_id===v.entity_id).length!==1)relation();
   if(entry(v.entity_id)||history.some(h=>h.entity_id===v.entity_id)||links.some(l=>l.owner_type==='entry'&&l.owner_id===v.entity_id)||attachments.some(a=>a.entry_id===v.entity_id)||rows(db,'notifications').some(n=>n.entity_type==='entry'&&n.entity_id===v.entity_id||n.parent_entity_id===v.entity_id))relation();
   if(schema>=2&&(rows(db,'entry_orders').some(o=>o.entry_id===v.entity_id)||rows(db,'entry_mood_assignments').some(a=>a.entry_id===v.entity_id))||schema>=10&&rows(db,'entry_comments').some(c=>c.entry_id===v.entity_id)||schema>=6&&rows(db,'wishes').some(w=>JSON.parse(w.payload_json).entry===v.entity_id))relation();
   if(JSON.stringify(removeEntrySourceCopies(structuredClone(root),v.entity_id,new Set(),v.updated_at))!==JSON.stringify(root))relation();
   continue;
  }
  if(v.couple_id!=='couple-lab'||v.entity_type!=='entry'||!positive(v.revision)||!owner(v.entity_id))relation();const changes=history.filter(h=>h.entity_id===v.entity_id);if(changes.length!==v.revision-1||new Set(changes.map(h=>h.to_revision)).size!==changes.length)relation();
 }
 for(const e of entries){const v=version(e?.id);if(!e||typeof e.id!=='string'||!roles.includes(e.owner_role)||typeof e.text!=='string'||typeof e.date!=='string'||!v||tomb(e.id)?.restored_revision===null)relation();const current=links.filter(l=>l.owner_type==='entry'&&l.owner_id===e.id&&l.deleted_at===null);if(!photoProjectionMatches(e,current)||current.some(l=>l.revision!==v.revision))relation()}
 for(const l of links){if(l.owner_type==='album-photo'){const p=album.find(p=>p.id===l.owner_id);if(!p||l.couple_id!=='couple-lab'||l.asset_id!==p.asset_id||l.revision!==p.revision)relation();continue}if(l.owner_type==='profile'){const p=profiles.find(p=>'profile:'+p.role===l.owner_id);if(!p||l.couple_id!=='couple-lab'||l.sort_order!==0||!positive(l.revision)||l.revision>p.revision||l.deleted_at===null&&(p.avatar_asset_id!==l.asset_id||p.revision!==l.revision))relation();continue}const v=version(l.owner_id);if(l.couple_id!=='couple-lab'||l.owner_type!=='entry'||!v||!positive(l.revision)||l.revision>v.revision||l.deleted_at===null&&!entry(l.owner_id))relation()}
 for(const h of history){let s;try{s=JSON.parse(h.snapshot_json)}catch{relation()}const v=version(h.entity_id);if(h.couple_id!=='couple-lab'||h.entity_type!=='entry'||!v||!positive(h.from_revision)||h.to_revision!==h.from_revision+1||h.to_revision>v.revision||!s.entry||!Array.isArray(s.links)||s.entry.id!==h.entity_id||s.entry.owner_role!==owner(h.entity_id)||s.links.some(l=>l.owner_id!==h.entity_id||l.owner_type!=='entry'||l.couple_id!=='couple-lab'))relation();if(s.entry.apiVersion===2&&!backupModule('entries',moduleVersion).validate([s.entry])||!photoProjectionMatches(s.entry,s.links))relation();if(schema>=3&&s.entry.apiVersion===2&&s.entry.photos.some(p=>!attachments.some(a=>a.attachment_id===p.attachmentId&&a.entry_id===h.entity_id&&a.asset_id===p.assetId)))relation();const expected=[...new Set(s.links.map(l=>l.asset_id))].sort(),actual=historyMedia.filter(l=>l.history_id===h.history_id).map(l=>l.asset_id).sort();if(JSON.stringify(expected)!==JSON.stringify(actual))relation()}
 for(const t of tombs){if(t.entity_type==='entry_purge'){if(!versions.some(v=>v.entity_type==='entry_purge'&&v.entity_id===t.entity_id))relation();continue}const v=version(t.entity_id),e=entry(t.entity_id);if(t.couple_id!=='couple-lab'||t.entity_type!=='entry'||!roles.includes(t.owner_role)||!v||!positive(t.deleted_revision)||!history.some(h=>h.entity_id===t.entity_id&&h.to_revision===t.deleted_revision))relation();if(t.restored_revision===null){if(e||v.revision!==t.deleted_revision)relation()}else if(!e||e.owner_role!==t.owner_role||!positive(t.restored_revision)||t.restored_revision<=t.deleted_revision||v.revision<t.restored_revision)relation()}
 const selected=[...ids].map(id=>{const a=assets.find(a=>a.asset_id===id);if(!a||a.state!=='verified'||a.source_verified!==1||a.source_sha256!==a.sha256)throw Error('REFERENCED_MEDIA_NOT_VERIFIED');return a}),variants=rows(db,'media_variants').filter(v=>ids.has(v.asset_id)&&v.state==='ready');if(variants.some(v=>!['preview','thumb'].includes(v.variant)))relation();
 const rebuildVariants=selected.flatMap(a=>['preview','thumb'].filter(variant=>!variants.some(v=>v.asset_id===a.asset_id&&v.variant===variant)).map(variant=>({assetId:a.asset_id,variant})));
 return {assets:selected,variants,rebuildVariants,excluded:{unattached:assets.filter(a=>a.state==='verified'&&!ids.has(a.asset_id)).length,unfinished:assets.filter(a=>a.state!=='verified'&&!ids.has(a.asset_id)).length}};
}
