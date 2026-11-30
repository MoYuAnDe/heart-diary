// Known live import/source locations only. Unknown extensions are not searched
// or rewritten: an unrelated string matching an ID is not an entry reference.
export function removeEntrySourceCopies(root,id,commentIds,now){
 const migration=root.entryMigration,source=migration?.sourcePayload;
 const copies=[root,...(source&&typeof source==='object'&&!Array.isArray(source)?[source]:[])];
 for(const copy of copies)for(const key of ['entryComments','entry_comments'])if(Array.isArray(copy[key]))for(const c of copy[key])if((c.entryId??c.entry_id)===id)commentIds.add(c.id);
 const clean=copy=>{
  for(const key of ['entries','removedEntries'])if(Array.isArray(copy[key]))copy[key]=copy[key].filter(e=>e?.id!==id);
  for(const key of ['entryComments','entry_comments'])if(Array.isArray(copy[key]))copy[key]=copy[key].filter(c=>(c.entryId??c.entry_id)!==id);
  if(Array.isArray(copy.notifications))copy.notifications=copy.notifications.filter(n=>{
   const type=n.entityType??n.entity_type,target=n.entityId??n.entity_id,parent=n.parentEntityId??n.parent_entity_id;
   return parent!==id&&!(type==='entry'&&target===id)&&!(type==='entry_comment'&&commentIds.has(target));
  });
  for(const key of ['readReceipts','read_receipts'])if(Array.isArray(copy[key]))copy[key]=copy[key].filter(r=>!((r.contentType??r.content_type)==='entry_comment'&&commentIds.has(r.contentId??r.content_id)));
  if(Array.isArray(copy.wishes))for(const w of copy.wishes)if(w.entry===id)delete w.entry;
 };
 const before=migration?JSON.stringify(migration):null;
 for(const copy of copies)clean(copy);
 if(migration&&typeof migration==='object'){
  clean(migration);if(Array.isArray(migration.provenance))migration.provenance=migration.provenance.filter(p=>p.sourceId!==id&&p.targetId!==id);
  if(Array.isArray(migration.differences))migration.differences=migration.differences.filter(d=>d.entityId!==id);
  if(JSON.stringify(migration)!==before){
   // Preserve original digests as historical evidence with honest names. The
   // redacted source is no longer presented as an unchanged conversion input.
   for(const [key,old]of [['sourcePayloadSha256','prePurgeSourcePayloadSha256'],['sourceInputSha256','prePurgeSourceInputSha256'],['convertedPayloadSha256','prePurgeConvertedPayloadSha256']])if(Object.hasOwn(migration,key)){migration[old]=migration[key];delete migration[key]}
   migration.purgedEntryIds=[...new Set([...(migration.purgedEntryIds??[]),id])];migration.lastPurgedAt=now;
  }
 }
 return root;
}
