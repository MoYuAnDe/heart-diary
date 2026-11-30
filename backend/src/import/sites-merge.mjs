import fs from 'node:fs';
import path from 'node:path';
import {randomUUID} from 'node:crypto';
import {provenanceHash} from './provenance.mjs';
import {convertEntrySubset} from './entries.mjs';
import {convertComments} from '../db/migrations/009-comments.mjs';
import {footprintsSchemaVersion,footprintTables} from '../db/migrations/026-footprints.mjs';
import {albumInferenceSchemaVersion,albumInferenceTable} from '../db/migrations/027-album-location-inference.mjs';
import {entryLocationSchemaVersion,diaryEntryCityTable} from '../db/migrations/028-entry-locations.mjs';
import {validCommentRow} from '../features/comments-contract.mjs';
import {realDate} from '../features/couple-contract.mjs';
import {backupModule} from '../backup/modules.mjs';
import {closure} from '../backup/closure.mjs';
import {generateVariants} from '../media/variants.mjs';
import {identity} from '../backup/verify.mjs';
import {ensureDir,syncDir} from '../media/publish.mjs';
import {recordHistory} from '../history/record.mjs';
import {policy,excludedTables,privateDraftTables,checkSchema,rows as backupRows} from '../backup/policy.mjs';
import {planSitesBusiness,commitSitesBusiness,sitesBusinessState} from './sites-business.mjs';
import {hasDiaryEntryLocations,syncEntryCity} from '../entries/location.mjs';

export const sitesSource='sites-heart-diary-legacy';
const roleOf=e=>e.author===0?'peng':e.author===1?'ping':null;
const knownRole=r=>r==='peng'||r==='ping';
const text=v=>typeof v==='string'?v:null;
const stamp=v=>typeof v==='string'&&/^\d{4}-\d{2}-\d{2}T/.test(v)&&Number.isFinite(Date.parse(v))?Date.parse(v):
  Number.isSafeInteger(v)&&v>=0?v:null;
const idFor=(source,kind,id)=>'sites-'+provenanceHash([source,kind,id]).slice(0,48);
const fail=code=>{throw Error(code);};
const byId=(rows=[])=>{
  if(!Array.isArray(rows)||rows.length>25000)fail('SITES_DATA_INVALID');
  const map=new Map();
  for(const row of rows){
    if(!row||typeof row.id!=='string'||!row.id||row.id.length>200||/[\u0000-\u001f]/.test(row.id)||map.has(row.id))fail('SITES_DATA_INVALID');
    map.set(row.id,row);
  }
  return map;
};
const mapEntryFields=['id','date','time','text','why','mood','moodOptionId','stickerId','favorite','memorial','author','authorRole','photo','reply','replyRole','replyCreatedAt','replyUpdatedAt','sample','createdAt','updatedAt','removed','deletedAt','photosManaged','history','revision'];
const commentFields=new Set(['id','entryId','entry_id','role','content','stickerId','sticker_id','moodOptionId','mood_option_id',
  'createdAt','created_at','updatedAt','updated_at','legacy','deletedAt','deleted_at','legacyOrder','legacy_order','revision','history']);
function noRows(db,sql){return db.prepare(sql).all();}
function targetState(db){
  const diary=db.prepare("SELECT payload,version FROM diary WHERE id='couple-lab'").get();
  // A restored business snapshot can lack an instance marker until adoption.
  const schemaVersion=db.prepare('SELECT schema_version FROM dataset_meta').pluck().get()??checkSchema(db);
  const omitted=new Set([...excludedTables,...privateDraftTables,'admin_audit_events',
    ...(schemaVersion<footprintsSchemaVersion?footprintTables:[]),
    ...(schemaVersion<albumInferenceSchemaVersion?[albumInferenceTable]:[]),
    ...(schemaVersion<entryLocationSchemaVersion?[diaryEntryCityTable]:[])]);
  const businessDigests=Object.fromEntries(Object.keys(policy).filter(table=>!omitted.has(table))
    .map(table=>[table,provenanceHash(backupRows(db,table))]));
  return {diary,entries:noRows(db,"SELECT * FROM entity_versions ORDER BY entity_id,entity_type"),
    tombs:noRows(db,"SELECT * FROM tombstones ORDER BY entity_id"),
    comments:noRows(db,'SELECT * FROM entry_comments ORDER BY id'),
    maps:noRows(db,'SELECT * FROM sites_import_map ORDER BY source,kind,source_id'),
    catalog:{meta:noRows(db,'SELECT * FROM catalog_meta ORDER BY id'),moods:noRows(db,'SELECT * FROM entry_moods ORDER BY id'),
      stickers:noRows(db,'SELECT * FROM stickers ORDER BY id'),items:noRows(db,'SELECT * FROM catalog_item_meta ORDER BY kind,id')},
    history:noRows(db,'SELECT * FROM entity_history ORDER BY history_id'),
    commentHistory:noRows(db,'SELECT * FROM entry_comment_history ORDER BY history_id'),
    links:noRows(db,'SELECT * FROM media_links ORDER BY link_id'),photos:noRows(db,'SELECT * FROM entry_photos ORDER BY attachment_id'),
    assets:noRows(db,'SELECT * FROM media_assets ORDER BY asset_id'),business:sitesBusinessState(db),businessDigests};
}

export function planSitesMerge(db,{source,data,files,counts={},conflictPolicy='preserve',snapshotAt=null}) {
  if(source!==sitesSource||!data?.diary?.payload||!Array.isArray(files))fail('SITES_DATA_INVALID');
  if(!['preserve','prefer-backup'].includes(conflictPolicy))fail('SITES_POLICY_INVALID');
  const preferBackup=conflictPolicy==='prefer-backup';
  const state=targetState(db), root=JSON.parse(state.diary.payload), newEntries=[], comments=[], materials=new Map(), assets=new Map();
  const entries=byId(data.diary.payload.entries), moods=byId(data.entryMoodOptions), stickers=byId(data.stickers), photos=byId(data.entryPhotos);
  const current=new Map(root.entries.map(e=>[e.id,e]));
  const versions=new Map(state.entries.map(r=>[r.entity_id,r]));
  const tombs=new Set(state.tombs.filter(r=>r.restored_revision===null).map(r=>r.entity_id));
  const existingComments=new Map(state.comments.map(r=>[r.id,r]));
  const mappings=new Map(state.maps.filter(row=>row.source===source).map(row=>[row.kind+':'+row.source_id,row]));
  const filesByKey=new Map(files.map(file=>[file.fileKey,file]));
  const missing=new Set(), display=new Set(), derivatives=new Set(), items=[], parent=new Map(), assignments=new Map();
  const count={add:0,replace:0,skip:0,conflict:0,tombstone:0,unsupported:0};
  const put=(kind,id,action,reason,target)=>{count[action]++;items.push({kind,id,action,reason,...(target?{target}:{})});};
  if(!Array.isArray(data.entryMoodAssignments??[]))fail('SITES_DATA_INVALID');
  for(const row of data.entryMoodAssignments??[]){
    if(!entries.has(row.entryId)||assignments.has(row.entryId))fail('SITES_DATA_INVALID');
    assignments.set(row.entryId,row.moodOptionId);
  }
  const groups=new Map(),removedParents=new Set();
  let removedPhotos=0;
  for(const photo of photos.values()){
    if(photo.state==='removed'){removedPhotos++;removedParents.add(photo.entryId);continue;}
    if(!entries.has(photo.entryId)){put('entry-photo',photo.id,'unsupported','PARENT_NOT_IMPORTED');continue;}
    if(!groups.has(photo.entryId))groups.set(photo.entryId,[]);
    groups.get(photo.entryId).push(photo);
  }
  const addMedia=(key,thumbnail,owner,kind,onlyDisplay=false)=>{
    const original=filesByKey.get(key), derived=filesByKey.get(thumbnail), f=original??derived;
    if(!original){missing.add(text(key)??text(thumbnail)??'unidentified-media');if(!derived)fail('SITES_MEDIA_MISSING');}
    if(thumbnail&&!derived)derivatives.add(thumbnail);
    if(!original||onlyDisplay)display.add(f.fileKey);
    if(!['image/jpeg','image/png','image/webp'].includes(f.contentType))fail('SITES_MEDIA_UNSUPPORTED');
    const assetId=idFor(source,kind+'-'+owner,f.fileKey+'-'+f.sha256);
    const asset={assetId,file:f,owner,kind,displayOnly:!original||onlyDisplay};
    assets.set(assetId,asset);
    return assetId;
  };
  const resolveMaterial=(kind,id)=>{
    if(id==null||id==='')return null;
    const k=kind+':'+id;
    if(materials.has(k))return materials.get(k).id;
    const value=(kind==='mood'?moods:stickers).get(id);
    if(!value)fail('SITES_MATERIAL_MISSING');
    const label=kind==='mood'?value.label:value.name;
    if(typeof label!=='string'||!label.trim()||label.length>300||kind==='sticker'&&value.state&&value.state!=='ready')fail('SITES_MATERIAL_UNSUPPORTED');
    const mapped=mappings.get(k), target=mapped?.target_id??idFor(source,kind,id);
    const enabled=value.enabled===false||value.enabled===0?0:1, order=Number.isSafeInteger(value.sortOrder)?value.sortOrder:0;
    const prior=db.prepare('SELECT * FROM '+(kind==='mood'?'entry_moods':'stickers')+' WHERE id=?').get(target);
    const material={kind,id:target,sourceId:id,source:value,label,enabled,order,before:prior??null};
    const digest=provenanceHash([value,filesByKey.get(value.fileKey)?.sha256??null,filesByKey.get(value.thumbnailKey)?.sha256??null]);
    const sourceMedia=filesByKey.get(value.fileKey)??filesByKey.get(value.thumbnailKey);
    // Historical entry/comment snapshots resolve a sticker by its catalog ID.
    // Replacing that ID's image would rewrite history and lose its old media closure.
    if(kind==='sticker'&&prior&&db.prepare('SELECT sha256 FROM media_assets WHERE asset_id=?').get(prior.asset_id)?.sha256!==sourceMedia?.sha256)
      fail('SITES_STICKER_IMAGE_CHANGED');
    const same=!!mapped&&!!prior&&mapped.source_sha256===digest&&prior.label===label&&prior.enabled===enabled&&prior.sort_order===order&&
      (kind==='mood'||db.prepare('SELECT sha256 FROM media_assets WHERE asset_id=?').get(prior.asset_id)?.sha256===sourceMedia?.sha256);
    if(mapped&&!prior||prior&&!mapped||mapped&&!same&&!preferBackup)fail('SITES_MATERIAL_CONFLICT');
    if(kind==='sticker')material.assetId=same?prior.asset_id:addMedia(value.fileKey,value.thumbnailKey,'admin','sticker');
    material.digest=digest;material.existing=same;material.action=same?'skip':prior?'replace':'add';
    materials.set(k,material);
    return target;
  };
  const dependency=(catalog,id)=>{
    const value=catalog.get(id);
    return value?[value,filesByKey.get(value.fileKey)?.sha256??null,filesByKey.get(value.thumbnailKey)?.sha256??null]:null;
  };
  const facts=e=>[e.date,e.time??null,e.text,e.why??'',e.mood??null,e.favorite===true,e.memorial===true];
  const entryInput=(raw,owner,id)=>{
    if(!knownRole(owner)||raw.authorRole!=null&&raw.authorRole!==owner)fail('SITES_AUTHOR_UNKNOWN');
    if(!realDate(raw.date))fail('SITES_DATE_UNSUPPORTED');
    if(typeof raw.text!=='string'||(raw.why!=null&&typeof raw.why!=='string')||
        (raw.time!=null&&!/^(?:[01]\d|2[0-3]):[0-5]\d$/.test(raw.time)))fail('SITES_ENTRY_UNSUPPORTED');
    if(Object.keys(raw).some(k=>!mapEntryFields.includes(k)))fail('SITES_ENTRY_UNKNOWN_FIELDS');
    if(raw.history?.length||raw.revision>1)fail('SITES_HISTORY_UNSUPPORTED');
    const related=(groups.get(raw.id)??[]).sort((a,b)=>a.sortOrder-b.sortOrder||a.id.localeCompare(b.id));
    if(related.length>9||related.some(p=>p.state!=='ready'||!knownRole(p.uploaderRole)||!Number.isSafeInteger(p.sortOrder)))fail('SITES_MEDIA_UNSUPPORTED');
    const sourcePhotos=related.length?related:raw.photo&&raw.photosManaged!==true&&!removedParents.has(raw.id)?
      [{id:'legacy-'+raw.id,fileKey:raw.photo.fileKey,thumbnailKey:raw.photo.thumbnailKey,uploaderRole:owner}]:[];
    const ordered=sourcePhotos.map((p,i)=>{
      const assetId=addMedia(p.fileKey,p.thumbnailKey,p.uploaderRole,'entry');
      return {id:idFor(source,'attachment',raw.id+':'+p.id+':'+assetId),assetId,sortOrder:i};
    });
    const {business}=convertEntrySubset({sourceSchema:14,payload:{entries:[{...raw,id,photo:undefined,photosManaged:true,photos:ordered}]
      .map(({photo,...value})=>value)},catalogs:{classifiedEntryFields:['sample','createdAt','updatedAt','deletedAt','history','revision','reply','replyRole','replyCreatedAt','replyUpdatedAt']}});
    const moodOptionId=resolveMaterial('mood',assignments.get(raw.id)??raw.moodOptionId), stickerId=resolveMaterial('sticker',raw.stickerId);
    const e={id,apiVersion:2,author:raw.author,owner_role:owner,authorRole:owner,date:raw.date,time:raw.time??null,text:raw.text,
      why:raw.why??'',mood:text(raw.mood),moodOptionId,stickerId,favorite:raw.favorite===true,memorial:raw.memorial===true,
      photos:business.entries[0].photos,orderRevision:1,legacyOrder:0,
      legacyMetadata:{sitesSourceId:raw.id,...(raw.createdAt!=null?{createdAt:raw.createdAt}:{}),...(raw.updatedAt!=null?{updatedAt:raw.updatedAt}:{})}};
    if(e.photos.length===1)e.assetId=e.photos[0].assetId;
    if(!backupModule('entries',2).validate([e]))fail('SITES_ENTRY_UNSUPPORTED');
    return e;
  };
  for(const [id,raw] of entries) {
    const owner=roleOf(raw), mapped=mappings.get('entry:'+id);
    let target=mapped?.target_id??idFor(source,'entry',id), before=null, beforeRevision=0, wasDeleted=false;
    const related=groups.get(id)??[];
    const digest=provenanceHash([raw,related,dependency(moods,assignments.get(id)??raw.moodOptionId),dependency(stickers,raw.stickerId),
      [...related.flatMap(p=>[p.fileKey,p.thumbnailKey]),raw.photo?.fileKey,raw.photo?.thumbnailKey]
        .filter(Boolean).map(k=>filesByKey.get(k)?.sha256??null)]);
    const oldMarker=root.entryMigration?.provenance?.find(p=>p.sourceId===id);
    const oldSource=root.entryMigration?.sourcePayload?.entries?.find(p=>p.id===id);
    const priorId=oldMarker?.targetId??id;
    const deletedTarget=[target,priorId,id].find(x=>tombs.has(x));
    if(deletedTarget&&(!preferBackup||(!mapped&&!oldMarker)||versions.get(deletedTarget)?.entity_type==='entry_purge')){
      put('entry',id,'tombstone','TARGET_DELETED',deletedTarget);continue;
    }
    if(mapped){
      const version=versions.get(target);
      if(!version||version.entity_type!=='entry'){put('entry',id,'conflict','MAPPED_TARGET_MISSING',target);continue;}
      before=current.get(target)??null;
      wasDeleted=!before&&tombs.has(target);
      if(wasDeleted){
        const h=db.prepare('SELECT snapshot_json FROM entity_history WHERE entity_id=? AND to_revision=?').get(target,version.revision);
        before=h?JSON.parse(h.snapshot_json).entry:null;
      }
      if(!before||before.owner_role!==owner){put('entry',id,'conflict','SOURCE_IDENTITY_CHANGED',target);continue;}
      if(mapped.source_sha256===digest&&version.revision===mapped.target_revision){
        const sourceDeleted=raw.removed===true||raw.deletedAt!=null;
        put('entry',id,wasDeleted&&!sourceDeleted?'tombstone':'skip',wasDeleted&&!sourceDeleted?'TARGET_DELETED':'ALREADY_IMPORTED',target);
        parent.set(id,target);continue;
      }
      if(!preferBackup){put('entry',id,'conflict','TARGET_OR_SOURCE_CHANGED',target);continue;}
      beforeRevision=version.revision;
    }else if(oldMarker||versions.has(id)||current.has(id)||versions.has(target)||current.has(target)){
      const prior=current.get(priorId), otherSource=prior?.legacyMetadata?.sitesSourceId;
      if(preferBackup&&(oldMarker||otherSource===id)&&prior?.owner_role===owner&&versions.get(priorId)?.entity_type==='entry'){
        target=priorId;before=prior;beforeRevision=versions.get(target).revision;
      }else if(oldMarker&&oldSource&&prior&&prior.owner_role===owner&&JSON.stringify(facts(prior))===JSON.stringify(facts(raw))&&
          JSON.stringify(facts(oldSource))===JSON.stringify(facts(raw))&&prior.stickerId===raw.stickerId&&!raw.removed&&!raw.deletedAt&&
          versions.get(priorId)?.revision===1){
        put('entry',id,'skip','PREVIOUS_MIGRATION',priorId);parent.set(id,priorId);continue;
      }else if(oldMarker||!otherSource||otherSource===id||versions.has(target)||current.has(target)){
        put('entry',id,'conflict','ID_ALREADY_PRESENT',priorId);continue;
      }
    }
    try {
      const deleted=raw.removed===true||raw.deletedAt!=null, when=stamp(raw.deletedAt);
      if(deleted&&when===null)fail('SITES_DELETE_TIME_UNKNOWN');
      const safe={...raw};delete safe.removed;
      const entry=entryInput(safe,owner,target), at=stamp(raw.updatedAt)??stamp(raw.createdAt)??0;
      if(before){entry.legacyOrder=before.legacyOrder??0;entry.orderRevision=(before.orderRevision??1)+1;}
      newEntries.push({entry,sourceId:id,digest,at,deleted:deleted?when:null,before,beforeRevision,wasDeleted,source:raw});
      parent.set(id,target);
      put('entry',id,before?'replace':'add',before?'BACKUP_PREFERRED':deleted?'SOURCE_DELETED':'NEW',target);
    }catch(e){put('entry',id,'unsupported',e.message.startsWith('SITES_')?e.message:'SITES_ENTRY_UNSUPPORTED');}
  }
  const sourceComments=byId(data.entryComments);
  for(const [id,e] of entries)if(typeof e.reply==='string'&&e.reply.trim()&&!sourceComments.has('legacy:'+id))
    sourceComments.set('legacy:'+id,{id:'legacy:'+id,entryId:id,role:e.replyRole,content:e.reply,
      createdAt:e.replyCreatedAt??null,updatedAt:e.replyUpdatedAt??null,legacy:true});
  let sourceCommentOrder=0;
  for(const [id,raw] of sourceComments){
    const fallbackOrder=sourceCommentOrder++, legacyOrder=raw.legacyOrder??raw.legacy_order??fallbackOrder;
    const parentId=raw.entryId??raw.entry_id, entryId=parent.get(parentId)??newEntries.find(e=>e.sourceId===parentId&&e.deleted!==null)?.entry.id;
    if(!entryId){put('comment',id,'unsupported','PARENT_NOT_IMPORTED');continue;}
    const mapped=mappings.get('comment:'+id), target=mapped?.target_id??idFor(source,'comment',id),
      digest=provenanceHash([raw,dependency(stickers,raw.stickerId??raw.sticker_id),dependency(moods,raw.moodOptionId??raw.mood_option_id)]);
    let before=null;
    if(mapped){
      before=existingComments.get(target)??null;
      const unchanged=before?.revision===mapped.target_revision&&mapped.source_sha256===digest;
      if(unchanged){put('comment',id,'skip','ALREADY_IMPORTED',target);continue;}
      if(!before||before.entry_id!==entryId||JSON.parse(before.payload_json).role!==raw.role){
        put('comment',id,'conflict','SOURCE_IDENTITY_CHANGED',target);continue;
      }
      if(!preferBackup){put('comment',id,'conflict','TARGET_OR_SOURCE_CHANGED',target);continue;}
    }else if(existingComments.has(id)||existingComments.has(target)){
      const c=existingComments.get(id),prior=c?JSON.parse(c.payload_json):null;
      const same=c?.entry_id===entryId&&c.revision===1&&prior?.role===raw.role&&prior?.content===raw.content&&
        (c.deleted_at===null)===(raw.deletedAt==null);
      put('comment',id,same?'skip':'conflict',same?'PREVIOUS_MIGRATION':'ID_ALREADY_PRESENT',id);continue;
    }
    try{
      if(!knownRole(raw.role)||typeof raw.content!=='string')fail('SITES_COMMENT_UNSUPPORTED');
      if(raw.history?.length||raw.revision>1)fail('SITES_HISTORY_UNSUPPORTED');
      if(Object.keys(raw).some(key=>!commentFields.has(key)))fail('SITES_COMMENT_UNKNOWN_FIELDS');
      const stickerId=resolveMaterial('sticker',raw.stickerId??raw.sticker_id), moodOptionId=resolveMaterial('mood',raw.moodOptionId??raw.mood_option_id);
      const [row]=convertComments({entryComments:[{...raw,id:target,entryId,stickerId,moodOptionId,legacyOrder}]});
      if(!validCommentRow(row))fail('SITES_COMMENT_UNSUPPORTED');
      if(before)row.revision=before.revision+1;
      comments.push({row,sourceId:id,digest,before,source:raw});
      put('comment',id,before?'replace':'add',before?'BACKUP_PREFERRED':'NEW',target);
    }catch(e){put('comment',id,'unsupported',e.message.startsWith('SITES_')?e.message:'SITES_COMMENT_UNSUPPORTED');}
  }
  const accepted=kind=>new Map(items.filter(i=>i.kind===kind&&['add','replace','skip'].includes(i.action)).map(i=>[i.id,i.target]));
  const entryTargets=accepted('entry');
  for(const [id,target]of parent)entryTargets.set(id,target);
  const business=planSitesBusiness(db,{source,data,files,conflictPolicy,entryTargets,commentTargets:accepted('comment'),addMedia,resolveMaterial});
  items.push(...business.items);for(const key of Object.keys(count))count[key]+=business.counts[key]??0;
  // Catalogs are a source module in their own right, including currently unused items.
  for(const [kind,catalog]of [['mood',moods],['sticker',stickers]])for(const id of catalog.keys()){
    try{resolveMaterial(kind,id);}catch(e){put(kind,id,'unsupported',e.message.startsWith('SITES_')?e.message:'SITES_MATERIAL_UNSUPPORTED');}
  }
  const includedMaterials=[...materials.values()];
  for(const m of includedMaterials)put(m.kind,m.sourceId,m.action,m.existing?'ALREADY_IMPORTED':m.before?'BACKUP_PREFERRED':'NEW',m.id);
  const usedMaterials=new Set([...newEntries.map(x=>x.entry),...comments.map(x=>JSON.parse(x.row.payload_json))]
    .flatMap(e=>[e.moodOptionId,e.stickerId]).filter(Boolean).concat(business.materialIds));
  const usedAssets=new Set(newEntries.flatMap(e=>e.entry.photos.map(p=>p.assetId)).concat(business.assetIds));
  for(const m of includedMaterials)if(m.assetId)usedAssets.add(m.assetId);
  const chosenAssets=[...assets.values()].filter(a=>usedAssets.has(a.assetId));
  const topModules=['dailyMoods','entryComments','entryMoodOptions','entryMoodAssignments','smallNotes','suggestions','readReceipts',
    'notifications','albumPhotos','stickers','entryPhotos','coupleQuestions','questionCycles','dailyQuestionAssignments','questionAnswers',
    'questionBatches','monthlyMemories','monthlyMemoryEvents','monthlyMemorySources','monthlyMemorySuggestions','monthlyMemorySuppressions'];
  const payloadKeys=['profiles','start','entries','wishes','events','answers','schemaVersion','whispers','questionBank','notifications','seen','mutationToken'];
  const payload=data.diary.payload,size=value=>Array.isArray(value)?value.length:value&&typeof value==='object'?Object.keys(value).length:value==null?0:1;
  const declared={diary:[data.diary],entries:payload.entries,profiles:payload.profiles,wishes:payload.wishes,anniversaries:payload.events,
    questions:payload.questionBank,questionDays:payload.answers,...Object.fromEntries(topModules.map(k=>[k,data[k]]))};
  const other={};
  for(const [scope,value,allowed]of [['',data,['diary',...topModules]],['diary.',data.diary,['id','version','payload']],['diary.payload.',payload,payloadKeys]])
    for(const key of Object.keys(value))if(!allowed.includes(key)){other[scope+key]=size(value[key]);put('source',scope+key,'unsupported','SITES_MODULE_UNSUPPORTED');}
  if(!counts||typeof counts!=='object'||Array.isArray(counts))fail('SITES_DATA_INVALID');
  for(const [key,expected]of Object.entries(counts)){
    if(!Object.hasOwn(declared,key)){other['counts.'+key]=expected;put('source','counts.'+key,'unsupported','SITES_COUNT_UNSUPPORTED');}
    else if(!Number.isSafeInteger(expected)||expected<0||size(declared[key])!==expected)
      put('source','counts.'+key,'unsupported','SITES_COUNT_MISMATCH');
  }
  const modules={};for(const item of items){modules[item.kind]??={add:0,replace:0,skip:0,conflict:0,tombstone:0,unsupported:0};modules[item.kind][item.action]++;}
  const preview={source,conflictPolicy,snapshotAt,authors:{peng:[...entries.values()].filter(e=>roleOf(e)==='peng'&&(e.authorRole??'peng')==='peng').length,
    ping:[...entries.values()].filter(e=>roleOf(e)==='ping'&&(e.authorRole??'ping')==='ping').length},
    counts:count,modules,items,missingMedia:[...missing],displayOnly:[...display],missingDerivatives:[...derivatives],
    removedPhotos,other,unusedMoods:includedMaterials.filter(m=>m.kind==='mood'&&!usedMaterials.has(m.id)).length,
    unusedStickers:includedMaterials.filter(m=>m.kind==='sticker'&&!usedMaterials.has(m.id)).length,verifiedAssets:chosenAssets.length,
    profiles:business.profilePreview,archived:business.archived,warnings:business.warnings??[],
    blocked:count.conflict>0||count.unsupported>0||count.tombstone>0};
  return {stateHash:provenanceHash(state),preview,conflictPolicy,snapshotAt,entries:newEntries,comments,materials:includedMaterials,assets:chosenAssets,business};

}

export function stageSitesMedia(plan,bundle,stageRoot) {
  const staged=[];
  for(const asset of plan.assets){
    const {file,assetId,owner,kind}=asset, relative='originals/'+assetId+'/'+file.sha256;
    const source=path.join(bundle,file.backupPath), target=path.join(stageRoot,relative);
    const actual=identity(source);
    if(actual.sha256!==file.sha256||actual.bytes!==file.size)fail('SITES_FILE_INTEGRITY_FAILURE');
    ensureDir(path.dirname(target));
    if(!fs.existsSync(target))fs.copyFileSync(source,target,fs.constants.COPYFILE_EXCL);
    const origin=kind==='sticker'?'sticker-upload':asset.displayOnly?'legacy-sites-display':'legacy-sites';
    const info=generateVariants(stageRoot,{asset_id:assetId,relative_key:relative,mime:file.contentType,origin_kind:origin});
    staged.push({...asset,relative,origin,info});
  }
  return staged;
}
export function publishSitesMedia(staged,stageRoot,mediaRoot){
  for(const asset of staged)for(const relative of [asset.relative,...asset.info.variants.map(v=>v.relative_key)]){
    const src=path.join(stageRoot,relative), dest=path.join(mediaRoot,relative);
    const expected=identity(src);
    ensureDir(path.dirname(dest));
    if(!fs.existsSync(dest)){
      const temp=dest+'.sites-'+randomUUID();
      try{fs.copyFileSync(src,temp,fs.constants.COPYFILE_EXCL);
        const fd=fs.openSync(temp,'r');try{fs.fsyncSync(fd);}finally{fs.closeSync(fd);}
        try{fs.linkSync(temp,dest);}catch(e){if(e.code!=='EEXIST')throw e;}
      }finally{fs.rmSync(temp,{force:true});}
      syncDir(path.dirname(dest));
    }
    const actual=identity(dest);
    if(expected.sha256!==actual.sha256||expected.bytes!==actual.bytes)fail('IMMUTABLE_IDENTITY_CONFLICT');
  }
}

export function commitSitesMerge(db,plan,staged,{jobId,source,fingerprint,at}) {
  return db.transaction(()=>{
    const receipt=db.prepare('SELECT * FROM sites_import_runs WHERE id=?').get(jobId);
    if(receipt){
      if(receipt.source!==source||receipt.fingerprint!==fingerprint)fail('IDEMPOTENCY_MISMATCH');
      const {audit,...result}=JSON.parse(receipt.result_json);return result;
    }
    if(provenanceHash(targetState(db))!==plan.stateHash)fail('BACKUP_TARGET_CHANGED');
    if(plan.preview.blocked)fail('SITES_REVIEW_BLOCKED');
    if(staged.length!==plan.assets.length||staged.some((a,i)=>a.assetId!==plan.assets[i].assetId))fail('SITES_MEDIA_MISSING');
    const root=JSON.parse(db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get().payload);
    const locationSupported=hasDiaryEntryLocations(db);
    const audit=[];
    const map=db.prepare('INSERT INTO sites_import_map VALUES (?,?,?,?,?,?) ON CONFLICT(source,kind,source_id) DO UPDATE SET target_id=excluded.target_id,source_sha256=excluded.source_sha256,target_revision=excluded.target_revision');
    for(const a of staged){
      const {file,assetId,owner,relative,origin,info}=a;
      const existing=db.prepare('SELECT * FROM media_assets WHERE asset_id=?').get(assetId);
      if(existing&&(existing.sha256!==file.sha256||existing.owner_role!==owner||existing.relative_key!==relative||
          existing.state!=='verified'))fail('IMMUTABLE_IDENTITY_CONFLICT');
      if(!existing)db.prepare("INSERT INTO media_assets VALUES (?,?,?,?,?,?,?,?,?,?,1,'verified',?)")
        .run(assetId,owner,relative,file.size,file.sha256,file.contentType,info.width,info.height,origin,file.sha256,stamp(file.uploadedAt)??0);
      for(const v of info.variants)db.prepare("INSERT OR IGNORE INTO media_variants VALUES (?,?,?,?,?,?,?,?,'ready')")
        .run(assetId,v.variant,origin==='sticker-upload'?'sticker-Pillow-13.0.0':'Pillow-13.0.0',v.relative_key,v.bytes,v.sha256,v.width,v.height);
    }
    for(const m of plan.materials.filter(m=>!m.existing)){
      if(m.kind==='mood')db.prepare('INSERT INTO entry_moods VALUES (?,?,?,?) ON CONFLICT(id) DO UPDATE SET label=excluded.label,enabled=excluded.enabled,sort_order=excluded.sort_order').run(m.id,m.label,m.enabled,m.order);
      else db.prepare("INSERT INTO stickers VALUES (?,?,?,?,'ready',?) ON CONFLICT(id) DO UPDATE SET label=excluded.label,asset_id=excluded.asset_id,enabled=excluded.enabled,sort_order=excluded.sort_order").run(m.id,m.label,m.assetId,m.enabled,m.order);
      const used=m.source.hasBeenUsed===true||m.source.used===true?1:m.source.hasBeenUsed===false||m.source.used===false?0:null;
      db.prepare('INSERT INTO catalog_item_meta VALUES (?,?,?,?,?,?,?) ON CONFLICT(kind,id) DO UPDATE SET used=CASE WHEN catalog_item_meta.used=1 THEN 1 ELSE excluded.used END,legacy_label=excluded.legacy_label,created_at=excluded.created_at,updated_at=excluded.updated_at,source_json=excluded.source_json')
        .run(m.kind,m.id,used,text(m.source.legacyLabel),text(m.source.createdAt),text(m.source.updatedAt),JSON.stringify(m.source));
      map.run(source,m.kind,m.sourceId,m.id,m.digest,1);
      audit.push({kind:m.kind,sourceId:m.sourceId,targetId:m.id,before:m.before,source:m.source});
    }
    if(plan.materials.some(m=>!m.existing))db.prepare("UPDATE catalog_meta SET revision=revision+1 WHERE id='global'").run();
    let order=root.entries.reduce((n,e)=>Math.max(n,e.legacyOrder??-1),-1)+1;
    for(const item of plan.entries){
      const {entry:e,sourceId,digest,deleted,before,beforeRevision,wasDeleted}=item;
      const revision=before?beforeRevision+(deleted===null?1:2):deleted===null?1:2, when=before?at:deleted??item.at;
      if(before){
        const snapshot=wasDeleted?db.prepare('SELECT snapshot_json FROM entity_history WHERE entity_id=? AND to_revision=?').get(e.id,beforeRevision):null;
        const links=snapshot?JSON.parse(snapshot.snapshot_json).links:db.prepare("SELECT * FROM media_links WHERE owner_type='entry' AND owner_id=? AND deleted_at IS NULL").all(e.id);
        recordHistory(db,{role:'admin'},before,links,beforeRevision,beforeRevision+1,jobId,at,wasDeleted);
        db.prepare("UPDATE media_links SET deleted_at=?,revision=? WHERE owner_type='entry' AND owner_id=? AND deleted_at IS NULL").run(at,revision,e.id);
        db.prepare("UPDATE entry_photos SET state='detached',deleted_at=?,updated_at=?,revision=? WHERE entry_id=? AND deleted_at IS NULL").run(at,at,revision,e.id);
        root.entries=root.entries.filter(old=>old.id!==e.id);
      }else e.legacyOrder=order++;
      db.prepare("INSERT INTO entity_versions VALUES ('couple-lab','entry',?,?,?) ON CONFLICT(couple_id,entity_type,entity_id) DO UPDATE SET revision=excluded.revision,updated_at=excluded.updated_at").run(e.id,revision,when);
      db.prepare('INSERT INTO entry_orders VALUES (?,?) ON CONFLICT(entry_id) DO UPDATE SET order_revision=excluded.order_revision').run(e.id,e.orderRevision);
      db.prepare('DELETE FROM entry_mood_assignments WHERE entry_id=?').run(e.id);
      if(e.moodOptionId)db.prepare('INSERT INTO entry_mood_assignments VALUES (?,?)').run(e.id,e.moodOptionId);
      const links=[];
      for(const photo of e.photos){
        const a=db.prepare('SELECT * FROM media_assets WHERE asset_id=?').get(photo.assetId),linkId=randomUUID();
        db.prepare('INSERT INTO entry_photos VALUES (?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(attachment_id) DO UPDATE SET sort_order=excluded.sort_order,revision=excluded.revision,state=excluded.state,updated_at=excluded.updated_at,deleted_at=excluded.deleted_at').run(photo.attachmentId,e.id,photo.assetId,
          a.owner_role,a.origin_kind,photo.sortOrder,revision,deleted===null?'attached':'detached',item.at,when,deleted);
        db.prepare("INSERT INTO media_links VALUES (?,'couple-lab','entry',?,?,?,?,?)")
          .run(linkId,e.id,photo.assetId,photo.sortOrder,revision,deleted);
        links.push({link_id:linkId,couple_id:'couple-lab',owner_type:'entry',owner_id:e.id,asset_id:photo.assetId,sort_order:photo.sortOrder,revision:deleted===null?revision:revision-1,deleted_at:null});
      }
      if(deleted===null){
        if(locationSupported&&!wasDeleted&&before?.location)e.location=before.location;
        root.entries.push(e);
        if(wasDeleted)db.prepare('UPDATE tombstones SET restored_revision=? WHERE entity_id=?').run(revision,e.id);
      }else{
        recordHistory(db,{role:before?'admin':e.owner_role},e,links,revision-1,revision,jobId,when);
        db.prepare("INSERT INTO tombstones VALUES ('couple-lab','entry',?,?,?,?,?,NULL) ON CONFLICT(couple_id,entity_type,entity_id) DO UPDATE SET deleted_revision=excluded.deleted_revision,deleted_at=excluded.deleted_at,actor_role=excluded.actor_role,restored_revision=NULL").run(e.id,e.owner_role,revision,when,'admin');
      }
      if(locationSupported)syncEntryCity(db,e.id,deleted===null?e.location:null);
      map.run(source,'entry',sourceId,e.id,digest,revision);
      const beforeAudit=before?{...before}:null;
      if(beforeAudit)delete beforeAudit.location;
      audit.push({kind:'entry',sourceId,targetId:e.id,before:beforeAudit,source:item.source,afterHash:provenanceHash(e)});
    }
    if(plan.entries.length)db.prepare("UPDATE diary SET payload=?,version=version+1 WHERE id='couple-lab'").run(JSON.stringify(root));
    for(const {row,sourceId,digest,before,source:raw} of plan.comments){
      if(before)db.prepare('INSERT INTO entry_comment_history VALUES (?,?,?,?,?,?,?,?)').run(randomUUID(),row.id,before.revision,row.revision,'admin',jobId,at,before.payload_json);
      db.prepare('INSERT INTO entry_comments VALUES (?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET payload_json=excluded.payload_json,source_json=excluded.source_json,revision=excluded.revision,deleted_at=excluded.deleted_at,updated_at=excluded.updated_at').run(row.id,row.entry_id,row.payload_json,row.source_json,row.revision,row.deleted_at,row.updated_at);
      map.run(source,'comment',sourceId,row.id,digest,row.revision);
      audit.push({kind:'comment',sourceId,targetId:row.id,before:before??null,source:raw,afterHash:provenanceHash(row)});
    }
    if(plan.business)audit.push(...commitSitesBusiness(db,plan.business,{source,jobId,at}).changes);
    closure(db);
    const {counts}=plan.preview;
    const result={added:counts.add,replaced:counts.replace??0,skipped:counts.skip,conflicts:counts.conflict,tombstones:counts.tombstone,
      notImported:counts.unsupported,media:staged.length,modules:plan.preview.modules??{},archived:plan.preview.archived??{},warnings:plan.preview.warnings??[],
      conflictPolicy:plan.conflictPolicy??'preserve',snapshotAt:plan.snapshotAt??null};
    db.prepare('INSERT INTO sites_import_runs VALUES (?,?,?,?,?)').run(jobId,source,fingerprint,at,JSON.stringify({...result,audit}));
    return result;
  }).immediate();
}
