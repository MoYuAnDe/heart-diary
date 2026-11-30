import {validateSchema} from '../protocol/contracts.mjs';import {fail} from '../auth/authorize.mjs';import {recordHistory} from '../history/record.mjs';
const id={type:'string',pattern:'^[A-Za-z0-9][A-Za-z0-9_-]{0,79}$'},schema={type:'object',additionalProperties:false,required:['apiVersion','operationId','deviceId','datasetEpoch','expectedRevision','payload'],properties:{apiVersion:{const:2},operationId:id,deviceId:id,datasetEpoch:id,expectedRevision:{type:'integer',minimum:1},payload:{type:'object',additionalProperties:false,required:['entryId','favorite','expectedOrderRevision'],properties:{entryId:id,favorite:{type:'boolean'},expectedOrderRevision:{type:'integer',minimum:1}}}}};
const plain=x=>x===null||typeof x!=='object'||(Array.isArray(x)||[Object.prototype,null].includes(Object.getPrototypeOf(x)))&&Object.values(x).every(plain);
export function parseFavoriteCommand(input){if(!plain(input)||!validateSchema(schema,input))fail(400,'INVALID_FAVORITE');return structuredClone(input)}
export function authorizeFavorite(ctx,owner){if(!['peng','ping','admin'].includes(ctx.role)||!['peng','ping'].includes(owner))fail(403,'FORBIDDEN')}
export function favoritePatch(ctx,before,envelope,current,order){
 if(!before)fail(404,'NOT_FOUND');authorizeFavorite(ctx,before.owner_role);if(before.apiVersion!==2)fail(409,'ENTRY_UPGRADE_REQUIRED');
 if(current!==envelope.expectedRevision||order!==envelope.payload.expectedOrderRevision)fail(409,'REVISION_CONFLICT');
 return{...structuredClone(before),favorite:envelope.payload.favorite,orderRevision:order+1};
}
export function saveFavorite(db,ctx,input,now){
 const envelope=parseFavoriteCommand(input),id=envelope.payload.entryId,root=JSON.parse(db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get().payload),index=root.entries.findIndex(e=>e.id===id),before=root.entries[index];
 const current=db.prepare('SELECT revision FROM entity_versions WHERE entity_id=?').get(id)?.revision,order=db.prepare('SELECT order_revision FROM entry_orders WHERE entry_id=?').get(id)?.order_revision,after=favoritePatch(ctx,before,envelope,current,order),revision=current+1;
 const links=db.prepare("SELECT * FROM media_links WHERE owner_type='entry' AND owner_id=? AND deleted_at IS NULL ORDER BY sort_order").all(id);recordHistory(db,ctx,before,links,current,revision,envelope.operationId,now);root.entries[index]=after;
 db.prepare("UPDATE diary SET payload=?,version=version+1 WHERE id='couple-lab'").run(JSON.stringify(root));db.prepare('UPDATE entity_versions SET revision=?,updated_at=? WHERE entity_id=?').run(revision,now,id);db.prepare('UPDATE entry_orders SET order_revision=? WHERE entry_id=?').run(after.orderRevision,id);db.prepare("UPDATE media_links SET revision=? WHERE owner_type='entry' AND owner_id=? AND deleted_at IS NULL").run(revision,id);
 if(db.prepare('SELECT schema_version FROM dataset_meta').get().schema_version>=3)db.prepare('UPDATE entry_photos SET revision=?,updated_at=? WHERE entry_id=? AND deleted_at IS NULL').run(revision,now,id);
 return{id,revision,orderRevision:after.orderRevision,deleted:false};
}
