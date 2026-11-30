import {fail,requireBoundMember} from '../auth/authorize.mjs';import {requestHash} from '../commands/canonical.mjs';import {parseCatalogCommand,parseMemberStickerCommand,cleanMoodLabel} from './admin-contract.mjs';
const admin=ctx=>{if(ctx?.role!=='admin')fail(403,'FORBIDDEN')},tableFor=kind=>kind==='mood'?'entry_moods':'stickers';
function usage(db,kind,id){
 const diary=JSON.parse(db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get()?.payload??'{}'),entries=diary.entries??[],field=kind==='mood'?'moodOptionId':'stickerId';
 const assignments=kind==='mood'?new Map(db.prepare('SELECT entry_id,mood_id FROM entry_mood_assignments').all().map(a=>[a.entry_id,a.mood_id])):null;
 const entryUsageCount=entries.filter(e=>e[field]===id||assignments?.get(e.id)===id).length;
 const comments=db.prepare('SELECT payload_json,deleted_at FROM entry_comments').all(),notes=kind==='sticker'?db.prepare('SELECT payload_json,deleted_at FROM small_notes').all():[];
 const commentUsageCount=comments.filter(c=>c.deleted_at===null&&JSON.parse(c.payload_json)[field]===id).length,noteUsageCount=notes.filter(n=>n.deleted_at===null&&JSON.parse(n.payload_json)[field]===id).length;
 const histories=db.prepare('SELECT snapshot_json FROM entity_history UNION ALL SELECT snapshot_json FROM entry_comment_history').all();
 const hasReferences=entryUsageCount>0||kind==='mood'&&[...assignments.values()].includes(id)||[...comments,...notes].some(r=>JSON.parse(r.payload_json)[field]===id)||histories.some(r=>{const p=JSON.parse(r.snapshot_json);return p[field]===id||p.entry?.[field]===id});
 return {entryUsageCount,commentUsageCount,...(kind==='sticker'?{noteUsageCount}:{}),usageCount:entryUsageCount+commentUsageCount+noteUsageCount,hasReferences};
}
export function readAdminCatalogs(db,ctx){admin(ctx);const read=kind=>db.prepare('SELECT * FROM '+tableFor(kind)+' ORDER BY sort_order,id').all().map(row=>{
 const meta=db.prepare('SELECT * FROM catalog_item_meta WHERE kind=? AND id=?').get(kind,row.id),{hasReferences,...counts}=usage(db,kind,row.id),used=hasReferences?true:meta?.used==null?null:meta.used===1;
 return {...row,...counts,hasBeenUsed:used,canDelete:used===false&&!hasReferences,legacyLabel:meta?.legacy_label??null,createdAt:meta?.created_at??null,updatedAt:meta?.updated_at??null};
 });return {revision:db.prepare("SELECT revision FROM catalog_meta WHERE id='global'").get().revision,moods:read('mood'),stickers:read('sticker')};}
export function executeCatalogCommand(db,ctx,input,now,abort=()=>false){
 return executeCatalogMutation(db,ctx,input,now,abort,false);
}
export function addMemberSticker(db,ctx,input,now,abort=()=>false){
 return executeCatalogMutation(db,ctx,input,now,abort,true);
}
function executeCatalogMutation(db,ctx,input,now,abort,member){return db.transaction(()=>{
 if(member)requireBoundMember(db,ctx);else admin(ctx);
 if(input?.deviceId!==ctx.deviceId)fail(403,'DEVICE_MISMATCH');if(input?.datasetEpoch!==ctx.datasetEpoch)fail(409,'DATASET_CHANGED');
 const e=member?parseMemberStickerCommand(input):parseCatalogCommand(input),p=e.payload;
 const key=[ctx.role,ctx.deviceId,ctx.datasetEpoch,e.operationId],digest=member?requestHash('POST','/api/v2/stickers',input):requestHash('PUT','/api/v2/admin/catalogs',input),prior=db.prepare('SELECT * FROM operation_receipts WHERE role=? AND device_id=? AND dataset_epoch=? AND operation_id=?').get(...key);
 if(prior){if(prior.request_hash!==digest)fail(409,'IDEMPOTENCY_MISMATCH');return {status:prior.status_code,result:JSON.parse(prior.result_json),replayed:true}}
 const revision=db.prepare("SELECT revision FROM catalog_meta WHERE id='global'").get().revision;if(!member&&e.expectedRevision!==revision)fail(409,'REVISION_CONFLICT');
 const table=tableFor(p.kind),old=p.id?db.prepare('SELECT * FROM '+table+' WHERE id=?').get(p.id):null,stamp=new Date(now).toISOString();
 if(p.action==='create'&&old)fail(409,'CATALOG_ID_EXISTS');if(['update','delete'].includes(p.action)&&!old)fail(404,'NOT_FOUND');
 if(p.kind==='mood'&&p.label!==undefined&&db.prepare('SELECT id,label FROM entry_moods WHERE id<>?').all(p.id??'').some(r=>{try{return cleanMoodLabel(r.label)===p.label}catch{return r.label===p.label}}))fail(409,'CATALOG_LABEL_EXISTS');
 if(p.action==='create'){
  let position=db.prepare('SELECT COALESCE(MAX(sort_order),-1)+1 n FROM '+table).get().n;
  if(p.kind==='sticker'){
   const asset=db.prepare('SELECT * FROM media_assets WHERE asset_id=?').get(p.assetId),variants=db.prepare("SELECT * FROM media_variants WHERE asset_id=? AND state='ready'").all(p.assetId);
   if(!asset||asset.origin_kind!=='sticker-upload'||asset.owner_role!=='admin'||asset.state!=='verified'||asset.source_verified!==1||asset.source_sha256!==asset.sha256||!['preview','thumb'].every(v=>variants.some(r=>r.variant===v&&r.generator_version.startsWith('sticker-')&&Math.max(r.width,r.height)<=(v==='preview'?512:160)&&r.bytes<=(v==='preview'?524288:131072))))fail(409,'STICKER_MEDIA_NOT_READY');
   if(member){
    const uploaded=db.prepare(`SELECT 1 FROM upload_intents WHERE asset_id=? AND owner_role=? AND device_id=?
     AND dataset_epoch=? AND state='verified' AND expected_sha256=? AND expected_bytes=?`)
     .get(p.assetId,ctx.role,ctx.deviceId,ctx.datasetEpoch,asset.sha256,asset.bytes);
    if(!uploaded)fail(409,'STICKER_MEDIA_NOT_READY');
    if(db.prepare('SELECT 1 FROM stickers WHERE asset_id=?').get(p.assetId))fail(409,'CATALOG_ASSET_EXISTS');
   }
   if(p.beforeId!==undefined){
    const ordered=db.prepare('SELECT id,sort_order FROM stickers ORDER BY sort_order,id').all();
    position=ordered.findIndex(row=>row.id===p.beforeId);
    if(position<0)fail(409,'CATALOG_ORDER_CONFLICT');
    const update=db.prepare('UPDATE stickers SET sort_order=? WHERE id=?');
    for(const [index,row]of ordered.entries()){
     const order=index<position?index:index+1;
     if(row.sort_order!==order)update.run(order,row.id);
    }
   }
   db.prepare("INSERT INTO stickers VALUES (?,?,?,?,'ready',?)").run(p.id,p.label,p.assetId,p.enabled===false?0:1,position);
  }else db.prepare('INSERT INTO entry_moods VALUES (?,?,?,?)').run(p.id,p.label,p.enabled===false?0:1,position);
  db.prepare('INSERT INTO catalog_item_meta VALUES (?,?,0,NULL,?,?,?)').run(p.kind,p.id,stamp,stamp,'{}');
 }else if(p.action==='update'){
  db.prepare('UPDATE '+table+' SET label=?,enabled=? WHERE id=?').run(p.label??old.label,p.enabled===undefined?old.enabled:p.enabled?1:0,p.id);db.prepare('UPDATE catalog_item_meta SET updated_at=? WHERE kind=? AND id=?').run(stamp,p.kind,p.id);
 }else if(p.action==='delete'){
  const meta=db.prepare('SELECT used FROM catalog_item_meta WHERE kind=? AND id=?').get(p.kind,p.id);if(meta?.used!==0||usage(db,p.kind,p.id).hasReferences)fail(409,'CATALOG_IN_USE');
  db.prepare('DELETE FROM '+table+' WHERE id=?').run(p.id);db.prepare('DELETE FROM catalog_item_meta WHERE kind=? AND id=?').run(p.kind,p.id);
 }else{
  const ids=db.prepare('SELECT id FROM '+table).all().map(r=>r.id);if(ids.length!==p.ids.length||ids.some(id=>!p.ids.includes(id)))fail(409,'CATALOG_ORDER_CONFLICT');
  for(const [i,id]of p.ids.entries()){db.prepare('UPDATE '+table+' SET sort_order=? WHERE id=?').run(i,id);db.prepare('UPDATE catalog_item_meta SET updated_at=? WHERE kind=? AND id=?').run(stamp,p.kind,id)}
 }
 const next=revision+1;db.prepare("UPDATE catalog_meta SET revision=? WHERE id='global'").run(next);if(abort())fail(503,'TRANSACTION_ABORTED');const result={kind:'catalog',revision:next,...(p.id?{id:p.id}:{})};
 db.prepare('INSERT INTO change_log(entity_type,entity_id,revision,operation_id,event_type,at) VALUES (?,?,?,?,?,?)').run('catalog',p.id??p.kind,next,e.operationId,p.action,now);db.prepare('INSERT INTO operation_receipts VALUES (?,?,?,?,?,?,?,?,?,?,?)').run(...key,digest,200,JSON.stringify(result),'catalog',p.id??p.kind,next,now);return {status:200,result,replayed:false};
 }).immediate()}
