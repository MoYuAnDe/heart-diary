import {provenanceHash} from './provenance.mjs';
import {convertNotes} from '../db/migrations/006-small-notes.mjs';
import {convertDailyMoods} from '../db/migrations/007-daily-moods.mjs';
import {convertQuestions} from '../db/migrations/008-questions.mjs';
import {convertNotifications} from '../db/migrations/010-notifications.mjs';
import {convertSuggestions} from '../db/migrations/011-suggestions.mjs';
import {convertAlbumPhotos} from '../db/migrations/012-album.mjs';
import {validProfile,validRelationship,realDate} from '../features/couple-contract.mjs';
import {validEventRow,validateEvent} from '../features/events-contract.mjs';
import {validWishRow,validateWish} from '../features/wishes-contract.mjs';
import {validNoteRow,validateNote} from '../features/notes-contract.mjs';
import {defaultQuestions} from '../features/questions-contract.mjs';

const descriptors={profile:['profiles','role'],relationship:['relationship_settings','id'],event:['events','id'],wish:['wishes','id'],
 'small-note':['small_notes','id'],'daily-mood':['daily_moods','id'],suggestion:['suggestions','id'],'album-photo':['album_photos','id'],
 'question-catalog':['couple_questions','id'],'question-cycle':['question_cycles','id'],'question-assignment':['daily_question_assignments','id'],
 'question-answer':['question_answers','id'],'question-batch':['question_batches','id'],notification:['notifications','id'],'read-receipt':['read_receipts','id']};
const object=v=>v!==null&&typeof v==='object'&&!Array.isArray(v);
const knownRole=v=>v==='peng'||v==='ping';
const fail=code=>{throw Error(code)};
const idValid=v=>typeof v==='string'&&v.length>0&&v.length<=200&&!/[\u0000-\u001f]/.test(v);
const idFor=(source,kind,id)=>'sites-'+provenanceHash([source,kind,id]).slice(0,48);
const stamp=v=>v==null?null:Number.isSafeInteger(v)&&v>=0?v:typeof v==='string'&&Number.isFinite(Date.parse(v))&&Date.parse(v)>=0?Date.parse(v):fail('SITES_TIME_UNSUPPORTED');
const version=row=>row?.revision??row?.answers_revision??(row?parseInt(provenanceHash(row).slice(0,12),16):0);
const comparable=row=>Object.fromEntries(Object.entries(row).filter(([k])=>!['revision','answers_revision'].includes(k)));
const read=(db,table,key,value)=>db.prepare(`SELECT * FROM ${table} WHERE ${key}=?`).get(value);
const setId=(row,key,id)=>{const r={...row,[key]:id};if(key==='id'&&r.payload_json){const p=JSON.parse(r.payload_json);p.id=id;r.payload_json=JSON.stringify(p)}return r};
const rows=v=>{if(v===undefined)return [];if(!Array.isArray(v)||v.length>25000)fail('SITES_DATA_INVALID');return v};
const identityOf=(kind,row)=>{
 const p=row.payload_json?JSON.parse(row.payload_json):{};
 switch(kind){
  case 'small-note':return [p.role,p.date];
  case 'wish':return [p.addedBy??null];
  case 'suggestion':return [p.authorRole??null];
  case 'daily-mood':return [row.role,row.date];
  case 'question-assignment':return [row.date,row.question_id,row.question_snapshot];
  case 'question-answer':return [row.assignment_id,row.answer_index];
  case 'notification':return [row.event_key,row.recipient_role,row.actor_role,row.type,row.entity_type,row.entity_id,row.parent_entity_id];
  case 'read-receipt':return [row.content_type,row.content_id,row.reader_role];
  default:return [];
 }
};
const naturalKey=(kind,row)=>{
 switch(kind){
  case 'daily-mood':return [row.role,row.date];
  case 'question-assignment':return [row.date];
  case 'question-answer':return [row.assignment_id,row.answer_index];
  case 'notification':return [row.event_key];
  case 'read-receipt':return [row.content_type,row.content_id,row.reader_role];
  default:return null;
 }
};

/** Complete rows, including payloads and historical album/media relations, protect preview/commit concurrency. */
export function sitesBusinessState(db){
 const state={};for(const [table,key] of Object.values(descriptors))state[table]=db.prepare(`SELECT * FROM ${table} ORDER BY ${key}`).all();
 state.question_catalog_meta=db.prepare('SELECT * FROM question_catalog_meta ORDER BY id').all();
 state.album_photo_history=db.prepare('SELECT * FROM album_photo_history ORDER BY history_id').all();
 state.media_links=db.prepare("SELECT * FROM media_links WHERE owner_type IN ('profile','album-photo') ORDER BY link_id").all();
 return state;
}

/** Pure planner: callbacks register resources, but no database mutations or messages are issued here. */
export function planSitesBusiness(db,{source,data,files=[],conflictPolicy='preserve',entryTargets=new Map(),commentTargets=new Map(),addMedia,resolveMaterial}){
 if(!object(data?.diary?.payload)||!['preserve','prefer-backup'].includes(conflictPolicy))fail('SITES_DATA_INVALID');
 const payload=data.diary.payload, operations=[],items=[],counts={add:0,replace:0,skip:0,conflict:0,tombstone:0,unsupported:0},
  handledKeys=[],handledCounts={},archived={},profilePreview=[],warnings=[],targets=new Map(),claims=new Set(),fileMap=new Map(files.map(f=>[f.fileKey,f])),
  allMaps=db.prepare('SELECT * FROM sites_import_map ORDER BY source,kind,source_id').all(),mappings=new Map(allMaps.filter(m=>m.source===source).map(m=>[m.kind+':'+m.source_id,m]));
 const put=(kind,id,action,reason,target)=>{counts[action]++;items.push({kind,id,action,reason,...(target!==undefined?{target}:{})})};
 const handle=(key,value)=>{handledKeys.push(key);handledCounts[key]=Array.isArray(value)?value.length:object(value)?Object.keys(value).length:value==null?0:1};
 const targetMap=kind=>{if(!targets.has(kind))targets.set(kind,new Map());return targets.get(kind)};
 const targetOf=(kind,id)=>kind==='entry'?entryTargets.get(id):kind==='comment'?commentTargets.get(id):targetMap(kind).get(String(id));
 const dependency=(kind,id)=>{const target=targetOf(kind,id);if(target===undefined)fail('SITES_REFERENCE_NOT_IMPORTED');return target};
 const mediaDigest=raw=>[raw,...[raw.fileKey??raw.file_key,raw.thumbnailKey??raw.thumbnail_key,raw.avatar?.fileKey,raw.avatar?.thumbnailKey].filter(Boolean).map(k=>[k,fileMap.get(k)?.sha256??null])];
 let nextCycle=Number(db.prepare('SELECT COALESCE(MAX(id),0) n FROM question_cycles').get().n)+1;
 const schedule=(kind,sourceId,raw,build,options={})=>{
  sourceId=String(sourceId);try{
   if(!idValid(sourceId)||!object(raw))fail('SITES_DATA_INVALID');
   const [table,key]=descriptors[kind],mapping=mappings.get(kind+':'+sourceId),
    computed=options.fixed??(kind==='question-cycle'?nextCycle++:idFor(source,kind,sourceId));
   let target=mapping?.target_id??computed;if(kind==='question-cycle')target=Number(target);
   let old=read(db,table,key,target),natural=options.natural?.();
   if(!mapping&&natural){old=natural;target=old[key]}
   const built=build(target),row=built.row??built,assetIds=built.assetIds??[],materialIds=built.materialIds??[];
   const unique=naturalKey(kind,row),idClaim=kind+':id:'+target,naturalClaim=unique?kind+':natural:'+JSON.stringify(unique):null;
   if(claims.has(idClaim)||naturalClaim&&claims.has(naturalClaim))fail('SITES_DUPLICATE_NATURAL_KEY');
   claims.add(idClaim);if(naturalClaim)claims.add(naturalClaim);
   const digest=provenanceHash(options.digest??raw);
   if(mapping&&old&&mapping.source_sha256===digest&&mapping.target_revision===version(old)&&provenanceHash(comparable(old))===provenanceHash(comparable(row))){put(kind,sourceId,'skip','ALREADY_IMPORTED',target);targetMap(kind).set(sourceId,target);return}
   const naturalMatchesTarget=!!natural&&String(natural[key])===String(target);
   if(old&&JSON.stringify(identityOf(kind,old))!==JSON.stringify(identityOf(kind,row))){
    if(naturalMatchesTarget&&options.preserveNaturalOnIdentityConflict?.({old,natural,row,target})===true){
     put(kind,sourceId,'skip',options.preserveNaturalReason??'NATURAL_TARGET_PRESERVED',target);
     targetMap(kind).set(sourceId,target);
     return;
    }
    put(kind,sourceId,'conflict','SOURCE_IDENTITY_CHANGED',target);return;
   }
   if(naturalMatchesTarget&&options.skipNatural?.({old,natural,row,target})===true){
    put(kind,sourceId,'skip',options.skipNaturalReason??'NATURAL_KEY_ALREADY_PRESENT',target);
    targetMap(kind).set(sourceId,target);
    return;
   }
   const owners=allMaps.filter(m=>m.kind===kind&&String(m.target_id)===String(target)&&!(m.source===source&&m.source_id===sourceId));
   const reuseExistingMap=owners.length>0&&naturalMatchesTarget&&owners.every(m=>m.source===source)&&
    options.allowNaturalOwner?.({owners,natural,row,target})===true;
   if(owners.length&&!reuseExistingMap){
    put(kind,sourceId,'conflict','TARGET_HAS_OTHER_SOURCE',target);return;
   }
   // Catalog IDs from the built-in bank are intentionally reusable by legacy exports.
   // A distinct namespaced row preserves both banks without assigning ownership to the native row.
   if(!mapping&&!options.fixed&&!natural){const collision=read(db,table,key,kind==='question-cycle'?Number(sourceId):sourceId);if(collision&&!['question-cycle','question-catalog'].includes(kind)){put(kind,sourceId,'conflict','ID_ALREADY_PRESENT',sourceId);return}}
   if(mapping&&!old){put(kind,sourceId,'conflict','MAPPED_TARGET_MISSING',target);return}
   const proved=!!mapping||!!natural&&options.naturalAllowed===true||options.fixed!==undefined;
   if(old?.deleted_at!=null&&(!proved||conflictPolicy!=='prefer-backup')){put(kind,sourceId,'tombstone','TARGET_DELETED',target);return}
   if(old&&(!proved||conflictPolicy!=='prefer-backup')){put(kind,sourceId,'conflict',proved?'TARGET_OR_SOURCE_CHANGED':'ID_ALREADY_PRESENT',target);return}
   if(kind==='album-photo'&&old){const a=JSON.parse(old.payload_json),b=JSON.parse(row.payload_json),immutable=['id','assetId','uploaderRole','sortOrder','originalFilename','originalTakenAt','createdAt','hasOriginal','mediaProvenance'];if(old.asset_id!==row.asset_id||immutable.some(k=>JSON.stringify(a[k])!==JSON.stringify(b[k]))){put(kind,sourceId,'conflict','ALBUM_HISTORY_IMMUTABLE_CHANGE',target);return}}
   let next=setId(row,key,target);
   if(Object.hasOwn(next,'revision'))next.revision=old?Math.max(version(old)+1,next.revision):next.revision;
   if(Object.hasOwn(next,'answers_revision'))next.answers_revision=old?Math.max(old.answers_revision+1,next.answers_revision):next.answers_revision;
   operations.push({kind,sourceId,targetId:target,table,key,row:next,source:raw,digest,before:old??null,assetIds,materialIds,reuseExistingMap});
   put(kind,sourceId,old?'replace':'add',old?'BACKUP_PREFERRED':'NEW',target);targetMap(kind).set(sourceId,target);
  }catch(e){put(kind,sourceId,'unsupported',/^SITES_|^UNSAFE_|^UNASSIGNED_|^ALBUM_/.test(e.message)?e.message:'SITES_BUSINESS_UNSUPPORTED')}
 };
 const each=(key,kind,values,build,options=()=>({}))=>{handle(key,values);const seen=new Set();for(const [i,raw] of rows(values).entries()){const id=raw?.id;if(!idValid(id)||seen.has(id)){put(kind,String(id??i),'unsupported','SITES_DUPLICATE_OR_INVALID_ID');continue}seen.add(id);schedule(kind,id,raw,target=>build(raw,target,i),options(raw,i))}};
 if(Object.hasOwn(payload,'profiles')){
  handle('diary.payload.profiles',payload.profiles);if(!Array.isArray(payload.profiles)||payload.profiles.length!==2)put('profile','profiles','unsupported','SITES_PROFILES_UNSUPPORTED');
  else for(const [i,raw]of payload.profiles.entries()){const role=i===0?'peng':'ping';schedule('profile',role,raw,target=>{
   if(raw.role!=null&&raw.role!==role||raw.avatar!=null&&!object(raw.avatar))fail('SITES_PROFILE_UNSUPPORTED');
   let asset=null;if(raw.avatar){if(typeof raw.avatar.fileKey!=='string'||!raw.avatar.fileKey)fail('SITES_PROFILE_AVATAR_UNSUPPORTED');asset=addMedia(raw.avatar.fileKey,raw.avatar.thumbnailKey??null,role,'profile')}
   const row={role,name:raw.name,avatar_asset_id:asset,revision:1,updated_at:stamp(raw.updatedAt??raw.updated_at)??0};if(!validProfile(row))fail('SITES_PROFILE_UNSUPPORTED');
   profilePreview.push({role,name:row.name,avatarKey:raw.avatar?.fileKey??null,avatarSha256:fileMap.get(raw.avatar?.fileKey)?.sha256??null});return {row,assetIds:asset?[asset]:[]};
  },{fixed:role,digest:mediaDigest(raw)})}
 }
 if(Object.hasOwn(payload,'start')){handle('diary.payload.start',payload.start);schedule('relationship','couple-lab',{start:payload.start},()=>{const row={id:'couple-lab',start_date:payload.start,revision:1,updated_at:0};if(!validRelationship(row))fail('SITES_RELATIONSHIP_UNSUPPORTED');return row},{fixed:'couple-lab'})}
 for(const [key,kind,validate,valid] of [['events','event',validateEvent,validEventRow],['wishes','wish',validateWish,validWishRow]])if(Object.hasOwn(payload,key))each('diary.payload.'+key,kind,payload[key],(raw,id,i)=>{
  const p={...raw,id,legacyOrder:i,legacyMetadata:{...raw,sitesSourceId:raw.id}};
  if(kind==='wish'&&raw.entry!=null)p.entry=dependency('entry',raw.entry);
  if(!validate(p))fail('SITES_'+kind.toUpperCase()+'_UNSUPPORTED');
  const row={id,payload_json:JSON.stringify(p),revision:raw.revision??1,deleted_at:stamp(raw.deletedAt??raw.deleted_at),updated_at:stamp(raw.updatedAt??raw.updated_at)??0};if(!valid(row))fail('SITES_BUSINESS_UNSUPPORTED');return row;
 });
 if(Object.hasOwn(data,'smallNotes')||Object.hasOwn(payload,'whispers')){
  let converted;try{converted=convertNotes({originalV57:rows(data.smallNotes),whispers:payload.whispers??{}})}catch{converted=[];put('small-note','smallNotes','unsupported','SITES_NOTES_UNSUPPORTED')}
  if(Object.hasOwn(data,'smallNotes'))handle('smallNotes',data.smallNotes);if(Object.hasOwn(payload,'whispers'))handle('diary.payload.whispers',payload.whispers);
  for(const original of converted){const raw=JSON.parse(original.payload_json);schedule('small-note',raw.id,raw,id=>{
   if(!knownRole(raw.role)||typeof raw.content!=='string'||!realDate(raw.date))fail('SITES_NOTE_UNSUPPORTED');
   const sticker=resolveMaterial('sticker',raw.stickerId??raw.sticker_id),p={...raw,id,stickerId:sticker,legacyMetadata:{...raw.legacyMetadata,sitesSourceId:raw.id}};
   const row={...original,id,payload_json:JSON.stringify(p)};if(!validNoteRow(row)||!validateNote(p))fail('SITES_NOTE_UNSUPPORTED');return {row,materialIds:sticker?[sticker]:[]};
  })}
 }
 if(Object.hasOwn(data,'dailyMoods'))each('dailyMoods','daily-mood',data.dailyMoods,(raw,id)=>convertDailyMoods({originalV57:[{...raw,id}]})[0],raw=>({naturalAllowed:true,natural:()=>db.prepare('SELECT * FROM daily_moods WHERE role=? AND date=?').get(raw.role,raw.date)}));
 if(Object.hasOwn(data,'suggestions'))each('suggestions','suggestion',data.suggestions,(raw,id,i)=>convertSuggestions({suggestions:[{...raw,id,legacyOrder:raw.legacyOrder??raw.legacy_order??data.suggestions.length-i}]})[0]);
 if(Object.hasOwn(data,'albumPhotos'))each('albumPhotos','album-photo',data.albumPhotos,(raw,id)=>{
  const role=raw.uploaderRole??raw.uploader_role;if(!knownRole(role)&&role!=='admin')fail('SITES_ALBUM_OWNER_UNSUPPORTED');const key=raw.fileKey??raw.file_key,thumb=raw.thumbnailKey??raw.thumbnail_key,asset=addMedia(key,thumb,role,'album');
  const row=convertAlbumPhotos({albumPhotos:[{...raw,id}]},{keyMap:{[key]:{assetId:asset,hasOriginal:fileMap.has(key)}}})[0];row.source_json=JSON.stringify(raw);return {row,assetIds:[asset]};
 },raw=>({digest:mediaDigest(raw)}));
 const questionKeys=['coupleQuestions','questionCycles','dailyQuestionAssignments','questionAnswers','questionBatches'];
 if(questionKeys.some(k=>Object.hasOwn(data,k))||Object.hasOwn(payload,'answers')||Object.hasOwn(payload,'questionBank')){
  for(const key of questionKeys)if(Object.hasOwn(data,key))handle(key,data[key]);for(const key of ['answers','questionBank'])if(Object.hasOwn(payload,key))handle('diary.payload.'+key,payload[key]);
  try{
   const input={diary:payload,...Object.fromEntries(questionKeys.filter(k=>Object.hasOwn(data,k)).map(k=>[k,data[k]]))},b=convertQuestions(input);
   for(const row of b.catalog)schedule('question-catalog',row.id,JSON.parse(row.metadata_json),id=>({...row,id}),{naturalAllowed:true,natural:()=>{
    if(conflictPolicy!=='prefer-backup'||!/^legacy-bank:(0|[1-9]\d*)$/.test(row.id)||allMaps.some(m=>m.kind==='question-catalog'&&m.target_id===row.id))return null;
    const index=Number(row.id.slice('legacy-bank:'.length)),seed=read(db,'couple_questions','id',row.id);
    if(!seed||seed.text!==defaultQuestions[index]||seed.enabled!==1||seed.sort_order!==index||seed.created_at!==null||seed.updated_at!==null)return null;
    const metadata=JSON.parse(seed.metadata_json);return object(metadata)&&Object.keys(metadata).length===1&&metadata.text===defaultQuestions[index]?seed:null;
   }});
   for(const row of b.cycles)schedule('question-cycle',row.id,JSON.parse(row.metadata_json),id=>({...row,id}));
   for(const row of b.assignments)schedule('question-assignment',row.id,JSON.parse(row.metadata_json),id=>({...row,id,question_id:dependency('question-catalog',row.question_id),cycle_id:dependency('question-cycle',String(row.cycle_id))}),{
    naturalAllowed:true,
    natural:()=>db.prepare('SELECT * FROM daily_question_assignments WHERE date=?').get(row.date),
    preserveNaturalReason:'TARGET_ANSWERED_ASSIGNMENT_PRESERVED',
    preserveNaturalOnIdentityConflict:({natural,target})=>{
     if(!natural||String(natural.id)!==String(target)||b.answers.some(answer=>answer.assignment_id===row.id))return false;
     const answered=!!db.prepare('SELECT 1 FROM question_answers WHERE assignment_id=? LIMIT 1').get(target);
     if(answered)warnings.push({code:'SITES_QUESTION_ASSIGNMENT_TARGET_PRESERVED',date:row.date,
       sourceQuestionId:row.question_id,targetQuestionId:natural.question_id});
     return answered;
    }
   });
   for(const row of b.answers)schedule('question-answer',row.id,{...JSON.parse(row.metadata_json),sourceAnswerId:row.id,text:row.text,answerIndex:row.answer_index},id=>({...row,id,assignment_id:dependency('question-assignment',row.assignment_id)}),{naturalAllowed:true,natural:()=>{const assignment=targetOf('question-assignment',row.assignment_id);return assignment?db.prepare('SELECT * FROM question_answers WHERE assignment_id=? AND answer_index=?').get(assignment,row.answer_index):null}});
   for(const row of b.batches){const raw=JSON.parse(row.payload_json);schedule('question-batch',row.id,raw,id=>({id,payload_json:JSON.stringify({id,historyOnly:true,legacyMetadata:raw})}))}
  }catch(e){put('questions','questions','unsupported',/^UNSAFE_|^UNASSIGNED_/.test(e.message)?e.message:'SITES_QUESTIONS_UNSUPPORTED')}
 }
 const entityKind={entry:'entry',entry_comment:'comment',small_note:'small-note',suggestion:'suggestion',question:'question-assignment',daily_question:'question-assignment',daily_question_assignment:'question-assignment',album_photo:'album-photo',wish:'wish',event:'event'};
 const entityRef=(type,id)=>{const kind=entityKind[type];if(!kind)fail('SITES_ENTITY_TYPE_UNSUPPORTED');const target=targetOf(kind,id);if(target!==undefined)return target;
  if(kind==='question-assignment'&&realDate(id)){const row=operations.find(o=>o.kind===kind&&o.row.date===id);if(row)return row.targetId;const existing=db.prepare('SELECT id FROM daily_question_assignments WHERE date=?').get(id);if(existing&&allMaps.some(m=>m.source===source&&m.kind===kind&&m.target_id===existing.id))return existing.id}
  fail('SITES_REFERENCE_NOT_IMPORTED');
 };
 if(Object.hasOwn(data,'readReceipts'))each('readReceipts','read-receipt',data.readReceipts,(raw,id)=>{
  const type=raw.contentType??raw.content_type,contentId=entityRef(type,raw.contentId??raw.content_id),[row]=convertNotifications({readReceipts:[{...raw,id,contentType:type,contentId}]}).readReceipts;row.source_json=JSON.stringify(raw);return row;
 },raw=>({
  natural:()=>{const type=raw.contentType??raw.content_type,kind=entityKind[type],target=kind&&targetOf(kind,raw.contentId??raw.content_id);return target?db.prepare('SELECT * FROM read_receipts WHERE content_type=? AND content_id=? AND reader_role=?').get(type,target,raw.readerRole??raw.reader_role):null},
  naturalAllowed:true,
  skipNaturalReason:'TARGET_READ_RECEIPT_AT_LEAST_AS_NEW',
  skipNatural:({natural,row})=>natural.read_at>=row.read_at,
  allowNaturalOwner:({owners})=>owners.every(owner=>owner.source===source)
 }));
 if(Object.hasOwn(data,'notifications'))each('notifications','notification',data.notifications,(raw,id)=>{
  const type=raw.entityType??raw.entity_type,sourceEntity=raw.entityId??raw.entity_id,parent=raw.parentEntityId??raw.parent_entity_id,
   metadata=typeof raw.metadata==='string'?JSON.parse(raw.metadata):{...(raw.metadata??{})};if(!object(metadata))fail('SITES_NOTIFICATION_METADATA_UNSUPPORTED');
  let entityId;
  if(raw.type==='entry_created'&&type==='entry'&&idValid(sourceEntity)&&!entryTargets.has(sourceEntity)&&!rows(payload.entries).some(e=>e.id===sourceEntity)){
   entityId=idFor(source,'entry',sourceEntity);metadata.historicalMissingEntity=true;
   if(db.prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name='tombstones'").get()&&db.prepare("SELECT 1 FROM tombstones WHERE entity_id IN (?,?) AND entity_type='entry_purge'").get(entityId,sourceEntity))fail('SITES_TARGET_PURGED');
   warnings.push({code:'SITES_HISTORICAL_MISSING_ENTRY',id:raw.id,sourceId:sourceEntity,targetId:entityId});
  }else entityId=entityRef(type,sourceEntity);
  for(const [key,kind]of Object.entries({commentIds:'comment',entryIds:'entry',noteIds:'small-note',suggestionIds:'suggestion',assignmentIds:'question-assignment',albumPhotoIds:'album-photo'}))if(Object.hasOwn(metadata,key)){if(!Array.isArray(metadata[key]))fail('SITES_NOTIFICATION_METADATA_UNSUPPORTED');metadata[key]=metadata[key].map(v=>dependency(kind,v))}
  for(const [key,kind]of Object.entries({commentId:'comment',entryId:'entry',noteId:'small-note',suggestionId:'suggestion',assignmentId:'question-assignment',albumPhotoId:'album-photo'}))if(metadata[key]!=null)metadata[key]=dependency(kind,metadata[key]);
  const parentId=parent==null?null:type==='entry_comment'?dependency('entry',parent):entityRef(type,parent);
  return convertNotifications({notifications:[{...raw,id,entityType:type,entityId,parentEntityId:parentId,eventKey:idFor(source,'notification-event',raw.eventKey??raw.event_key),metadata}]}).notifications[0];
 });
 for(const key of ['notifications','seen'])if(Object.hasOwn(payload,key))handle('diary.payload.'+key,payload[key]);
 for(const [key,value]of Object.entries(data))if(/^monthly/.test(key)){handle(key,value);archived[key]=Array.isArray(value)?value.length:1}
 return {operations,items,counts,assetIds:[...new Set(operations.flatMap(o=>o.assetIds))],materialIds:[...new Set(operations.flatMap(o=>o.materialIds))],handledKeys,handledCounts,archived,profilePreview,warnings};
}

/** Called only inside the parent's SQLite transaction. Original source and before-images stay in audit storage. */
export function commitSitesBusiness(db,plan,{source,jobId,at}){
 const changes=[],map=db.prepare('INSERT INTO sites_import_map(source,kind,source_id,target_id,source_sha256,target_revision) VALUES (?,?,?,?,?,?) ON CONFLICT(source,kind,source_id) DO UPDATE SET target_id=excluded.target_id,source_sha256=excluded.source_sha256,target_revision=excluded.target_revision');
 for(const op of plan.operations){
  const {table,key,row,kind,sourceId,targetId}=op;if(!descriptors[kind]||descriptors[kind][0]!==table||descriptors[kind][1]!==key)fail('SITES_PLAN_INVALID');
  const current=read(db,table,key,targetId);if(provenanceHash(current??null)!==provenanceHash(op.before))fail('BACKUP_TARGET_CHANGED');
  if(kind==='album-photo'&&current)db.prepare('INSERT INTO album_photo_history VALUES (?,?,?,?,?,?,?,?)').run(idFor(source,'album-history',[jobId,targetId,row.revision]),targetId,current.revision,row.revision,'admin',jobId,at,current.payload_json);
  // An unread INSERT or revision update normally enters the real-time delivery stream.
  // Historical rows use a non-null read time during that statement, then restore the
  // source value without updating revision. The transaction never exposes the staging value.
  const silentNotification=kind==='notification'&&row.read_at===null;
  const stored=silentNotification?{...row,read_at:row.created_at}:row;
  const cols=Object.keys(stored),updates=cols.filter(k=>k!==key);db.prepare(`INSERT INTO ${table} (${cols.join(',')}) VALUES (${cols.map(()=>'?').join(',')}) ON CONFLICT(${key}) DO UPDATE SET ${updates.map(k=>`${k}=excluded.${k}`).join(',')}`).run(...cols.map(k=>stored[k]));
  if(silentNotification)db.prepare('UPDATE notifications SET read_at=NULL WHERE id=?').run(targetId);
  if(kind==='profile'||kind==='album-photo'){
   const ownerType=kind==='profile'?'profile':'album-photo',ownerId=kind==='profile'?'profile:'+targetId:targetId,asset=kind==='profile'?row.avatar_asset_id:row.asset_id,sort=kind==='profile'?0:JSON.parse(row.payload_json).sortOrder;
   if(kind==='profile')db.prepare('UPDATE media_links SET deleted_at=?,revision=? WHERE owner_type=? AND owner_id=? AND deleted_at IS NULL').run(at,row.revision,ownerType,ownerId);
   if(asset){const verified=db.prepare("SELECT * FROM media_assets WHERE asset_id=? AND state='verified' AND source_verified=1 AND source_sha256=sha256").get(asset);if(!verified)fail('SITES_MEDIA_NOT_VERIFIED');
    if(kind==='album-photo'&&current){const links=db.prepare("SELECT * FROM media_links WHERE owner_type='album-photo' AND owner_id=?").all(ownerId);if(links.length!==1)fail('SITES_ALBUM_LINK_CONFLICT');db.prepare('UPDATE media_links SET revision=?,deleted_at=? WHERE link_id=?').run(row.revision,row.deleted_at,links[0].link_id)}
    else if(row.deleted_at==null)db.prepare('INSERT INTO media_links VALUES (?,?,?,?,?,?,?,NULL)').run(idFor(source,'business-media-link',[jobId,kind,targetId,row.revision,asset]),'couple-lab',ownerType,ownerId,asset,sort,row.revision);
   }
  }
  if(!op.reuseExistingMap)map.run(source,kind,sourceId,String(targetId),op.digest,version(row));
  changes.push({kind,sourceId,targetId,before:op.before,afterHash:provenanceHash(row),source:op.source,after:row});
 }
 if(plan.operations.some(o=>o.kind==='question-catalog'))db.prepare("INSERT INTO question_catalog_meta VALUES ('catalog',1) ON CONFLICT(id) DO UPDATE SET revision=revision+1").run();
 return {changes};
}
