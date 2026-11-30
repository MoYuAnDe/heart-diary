import {assertBusinessSource,provenanceHash} from './provenance.mjs';
const roots=new Set(['entries','profiles','start','wishes','events','answers','whispers','questionBank','notifications','seen','schemaVersion','entryMoodLabels','albumPhotos','classifiedExtension','entryMigration']);
const controlled=new Set(['id','date','time','text','why','mood','moodOptionId','stickerId','favorite','memorial','author','authorRole','owner_role','photos','photosManaged','photo','removed','legacyOrder','legacyMetadata','apiVersion','orderRevision','assetId']);
const safeId=x=>typeof x==='string'&&/^[A-Za-z0-9][A-Za-z0-9_-]{0,79}$/.test(x);
const markerVersion=2,rulesVersion=2;
export function convertEntrySubset({sourceSchema,payload,entryPhotos=[],catalogs={},tombstones=[]}){
 if(sourceSchema!==14)throw Error('UNSUPPORTED_SOURCE');assertBusinessSource(payload);assertBusinessSource(entryPhotos);assertBusinessSource(catalogs);assertBusinessSource(tombstones);
 if(!payload||!Array.isArray(payload.entries)||Object.keys(payload).some(k=>!roots.has(k))||!Array.isArray(entryPhotos)||!Array.isArray(tombstones))throw Error('UNCLASSIFIED_SOURCE');
 if(payload.classifiedExtension&&!['business'].includes(payload.classifiedExtension.classification??payload.classifiedExtension.kind))throw Error('UNCLASSIFIED_EXTENSION');
 if(Object.hasOwn(payload,'entryMigration')){
  const existing=payload.entryMigration;
  if(!existing||typeof existing!=='object'||Array.isArray(existing)||existing.version!==markerVersion||existing.rulesVersion!==rulesVersion||existing.sourceSchema!==sourceSchema||!existing.sourcePayload||typeof existing.sourcePayload!=='object'||Array.isArray(existing.sourcePayload)||Object.hasOwn(existing.sourcePayload,'entryMigration'))throw Error('CONVERSION_CHANGED_REVIEW_REQUIRED');
  // Recompute from the preserved source, with the CURRENT side inputs and rules.
  // A marker is provenance data, not authority to bypass classification or differences.
  const expected=convertEntrySubset({sourceSchema,payload:existing.sourcePayload,entryPhotos,catalogs,tombstones});
  if(provenanceHash(expected.business)!==provenanceHash(payload))throw Error('CONVERSION_CHANGED_REVIEW_REQUIRED');
  return{...expected,business:structuredClone(payload),alreadyConverted:true};
 }
 const business=structuredClone(payload),differences=[],provenance=[],removed=[];const note=(id,code)=>differences.push({entityId:id,code});
 const dead=new Set(tombstones.filter(t=>t.restored_revision===null||t.deleted===true).map(t=>t.entity_id??t.entry_id??t.id));
 if(new Set(payload.entries.map(e=>e?.id)).size!==payload.entries.length)throw Error('DUPLICATE_SOURCE_ID');
 business.entries=payload.entries.flatMap((source,ordinal)=>{const e=structuredClone(source);if(!e||typeof e.id!=='string'||!e.id)throw Error('UNCLASSIFIED_ENTRY');if(e.removed===true||dead.has(e.id)){removed.push(e);return[]}
  const owner=typeof e.author==='number'&&e.author===0?'peng':typeof e.author==='number'&&e.author===1?'ping':'unknown';if(owner==='unknown')note(e.id,'UNKNOWN_AUTHOR');if(!safeId(e.id))note(e.id,'ID_MAPPING_REQUIRES_SIGNOFF');if(typeof e.date!=='string'||typeof e.time!=='string')note(e.id,'UNKNOWN_TIME_PRESERVED');
  const metadata={...(e.legacyMetadata??{})};for(const [k,v] of Object.entries(e))if(!controlled.has(k)){metadata[k]=structuredClone(v);if(!catalogs.classifiedEntryFields?.includes(k))note(e.id,'ENTRY_EXTENSION_REQUIRES_CLASSIFICATION')}
  const related=entryPhotos.filter(p=>(p.entry_id??p.entryId)===e.id),sourcePhotos=e.photosManaged===true?e.photos??[]:related.length?related:Array.isArray(e.photos)?e.photos:[];
  if(!Array.isArray(sourcePhotos)||sourcePhotos.length>9)throw Error('MEDIA_REVIEW_REQUIRED');if(e.photosManaged!==true&&!sourcePhotos.length&&e.photo)throw Error('MEDIA_REVIEW_REQUIRED');
  const photos=sourcePhotos.map(p=>{const photo={attachmentId:p.attachmentId??p.id,assetId:p.assetId??p.asset_id},order=p.sortOrder??p.sort_order;if(order!==undefined)photo.sortOrder=order;else if(Object.hasOwn(p,'sortOrder'))photo.sortOrder=p.sortOrder;return photo});
  if(photos.some(p=>typeof p.attachmentId!=='string'||!safeId(p.assetId)||p.attachmentId===p.assetId)||new Set(photos.map(p=>p.attachmentId)).size!==photos.length)throw Error('MEDIA_REVIEW_REQUIRED');
  if(photos.some((p,i)=>p.sortOrder!==i))note(e.id,'UNKNOWN_OR_NONCONTIGUOUS_ORDER_PRESERVED');if(photos.some(p=>!safeId(p.attachmentId)))note(e.id,'ATTACHMENT_ID_MAPPING_REQUIRES_SIGNOFF');
  metadata.sourcePhotoFields={...(Object.hasOwn(e,'photo')?{photo:e.photo}:{}),...(Object.hasOwn(e,'photosManaged')?{photosManaged:e.photosManaged}:{}),...(sourcePhotos.length?{photos:structuredClone(sourcePhotos)}:{})};
  const orderPresent=Object.hasOwn(source,'legacyOrder');
  const legacyOrderSource=orderPresent?{present:true,type:source.legacyOrder===null?'null':Array.isArray(source.legacyOrder)?'array':typeof source.legacyOrder,value:structuredClone(source.legacyOrder)}:{present:false};
  if(orderPresent&&!Number.isSafeInteger(source.legacyOrder))note(e.id,'UNKNOWN_LEGACY_ORDER_REQUIRES_SIGNOFF');
  provenance.push({sourceId:e.id,targetId:e.id,sourceOrdinal:ordinal,sourceSchema,sourceEntrySha256:provenanceHash(source),legacyOrderSource});
  return[{...e,owner_role:owner,legacyOrder:orderPresent?e.legacyOrder:ordinal,photos,legacyMetadata:metadata}];
 });
 const marker={version:markerVersion,rulesVersion,sourceSchema,sourcePayload:structuredClone(payload),sourcePayloadSha256:provenanceHash(payload),sourceInputSha256:provenanceHash({kind:'entry-subset-source-input',markerVersion,rulesVersion,sourceSchema,payload,entryPhotos,catalogs,tombstones}),convertedPayloadSha256:provenanceHash(business),provenance,differences,removedEntries:removed};business.entryMigration=marker;
 return{business,provenance,differences,activationAllowed:differences.length===0,alreadyConverted:false};
}
