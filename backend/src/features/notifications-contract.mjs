import {fail,idValid} from '../auth/authorize.mjs';
export const notificationTypes=['entry_created','entry_comment_created','small_note_created','question_answered','question_unlocked','suggestion_created','suggestion_status_changed'];
const plain=x=>x!==null&&typeof x==='object'&&!Array.isArray(x),exact=(x,keys)=>plain(x)&&Object.keys(x).length===keys.length&&keys.every(k=>Object.hasOwn(x,k));
export const notificationId=x=>typeof x==='string'&&x.length>0&&x.length<=200&&!/[\u0000-\u001f/]/.test(x);
const positive=x=>Number.isSafeInteger(x)&&x>=1;
export function parseNotificationCommand(path,e){if(!exact(e,['operationId','deviceId','datasetEpoch','expectedRevision','payload'])||!['operationId','deviceId','datasetEpoch'].every(k=>idValid(e[k]))||e.expectedRevision!==null)fail(400,'INVALID_COMMAND');const p=e.payload;
 const notifications=x=>Array.isArray(x)&&x.length<=100&&x.every(i=>exact(i,['id','revision'])&&notificationId(i.id)&&positive(i.revision));
 if(path==='/api/v2/notifications/read'){if(!exact(p,['notifications'])||!notifications(p.notifications)||!p.notifications.length)fail(400,'INVALID_NOTIFICATION')}
 else if(path==='/api/v2/notifications/read-all'){if(!exact(p,['snapshot'])||typeof p.snapshot!=='string'||p.snapshot.length>2000000)fail(400,'INVALID_NOTIFICATION')}
 else if(path==='/api/v2/read-receipts'){if(!exact(p,['items','notifications'])||!notifications(p.notifications)||!Array.isArray(p.items)||p.items.length>100||!p.items.length&&!p.notifications.length||p.items.some(i=>!exact(i,['contentType','contentId','contentRevision'])||!['small_note','entry_comment'].includes(i.contentType)||!notificationId(i.contentId)||!positive(i.contentRevision)))fail(400,'INVALID_NOTIFICATION')}
 else fail(404,'NOT_FOUND');return e;
}
export function validNotificationRow(r){try{return notificationId(r.id)&&typeof r.event_key==='string'&&r.event_key.length>0&&['peng','ping'].includes(r.recipient_role)&&['peng','ping','admin'].includes(r.actor_role)&&typeof r.type==='string'&&typeof r.entity_type==='string'&&notificationId(r.entity_id)&&(r.parent_entity_id===null||notificationId(r.parent_entity_id))&&(r.preview===null||typeof r.preview==='string')&&Number.isSafeInteger(r.created_at)&&(r.read_at===null||Number.isSafeInteger(r.read_at))&&positive(r.revision)&&(r.group_started_at===null||Number.isSafeInteger(r.group_started_at))&&plain(JSON.parse(r.metadata??'{}'))}catch{return false}}
export function validReceiptRow(r){try{return notificationId(r.id)&&['small_note','entry_comment'].includes(r.content_type)&&notificationId(r.content_id)&&['peng','ping'].includes(r.reader_role)&&Number.isSafeInteger(r.read_at)&&(r.content_revision===null||positive(r.content_revision))&&plain(JSON.parse(r.source_json))}catch{return false}}
