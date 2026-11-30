import {fail,idValid} from '../auth/authorize.mjs';
const plain=v=>v!==null&&typeof v==='object'&&!Array.isArray(v);
const exact=(v,keys)=>plain(v)&&Object.keys(v).length===keys.length&&keys.every(k=>Object.hasOwn(v,k));
export const commentIdValid=v=>typeof v==='string'&&v.length>0&&v.length<=200&&!/[\u0000-\u001f/]/u.test(v);
export function parseCommentCommand(method,target,input){
 if(!exact(input,['operationId','deviceId','datasetEpoch','expectedRevision','payload'])||!['operationId','deviceId','datasetEpoch'].every(k=>idValid(input[k]))||input.expectedRevision!==null&&(!Number.isSafeInteger(input.expectedRevision)||input.expectedRevision<1))fail(400,'INVALID_COMMAND');
 const p=input.payload,create=method==='POST',remove=method==='DELETE',keys=remove?['entryId','confirm']:['entryId','content','stickerId','moodOptionId',...(create?['commentId']:[])];
 if(!['POST','PUT','DELETE'].includes(method)||!exact(p,keys)||!idValid(p.entryId)||create&&(p.entryId!==target||input.expectedRevision!==null||!new RegExp('^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$','i').test(p.commentId))||!create&&(input.expectedRevision===null||!commentIdValid(target)))fail(400,'INVALID_COMMENT');
 if(remove){if(p.confirm!=='这个操作无法撤销。')fail(400,'INVALID_COMMENT');return input}
 if(typeof p.content!=='string'||[...p.content.trim()].length>200||![p.stickerId,p.moodOptionId].every(v=>v===null||commentIdValid(v))||!p.content.trim()&&!p.stickerId)fail(400,'INVALID_COMMENT');return {...input,payload:{...p,content:p.content.trim()}};
}
export function validCommentRow(r){try{const p=JSON.parse(r.payload_json),s=JSON.parse(r.source_json);return commentIdValid(r.id)&&idValid(r.entry_id)&&p.id===r.id&&p.entryId===r.entry_id&&[null,'peng','ping'].includes(p.role)&&typeof p.content==='string'&&[p.stickerId,p.moodOptionId].every(v=>v===null||commentIdValid(v))&&[p.createdAt,p.updatedAt].every(v=>v===null||typeof v==='string'&&Number.isFinite(Date.parse(v)))&&typeof p.legacy==='boolean'&&Number.isSafeInteger(p.legacyOrder)&&p.legacyOrder>=0&&Number.isSafeInteger(r.revision)&&r.revision>=1&&(r.deleted_at===null||Number.isSafeInteger(r.deleted_at))&&Number.isSafeInteger(r.updated_at)&&plain(s)}catch{return false}}

// Native rows start at one; an explicit source revision is the known imported
// baseline. Legacy reply source entries have a different ID, so their parent
// revision must never become the comment baseline.
export function completeCommentHistory(comments,history){try{return comments.every(c=>{const source=JSON.parse(c.source_json),base=source.id===c.id?source.revision??1:1;if(!Number.isSafeInteger(base)||base<1||c.revision<base)return false;const changes=history.filter(h=>h.comment_id===c.id).sort((a,b)=>a.from_revision-b.from_revision);return changes.length===c.revision-base&&changes.every((h,i)=>h.from_revision===base+i&&h.to_revision===base+i+1)})}catch{return false}}
