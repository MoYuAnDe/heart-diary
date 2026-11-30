import {fail,idValid} from '../auth/authorize.mjs';
import {realDate,businessDate} from './couple-contract.mjs';
const plain=v=>v!==null&&typeof v==='object'&&!Array.isArray(v)&&Object.getPrototypeOf(v)===Object.prototype;
export const noteIdValid=v=>typeof v==='string'&&v.length>0&&v.length<=160&&!/[\\/\u0000-\u0020\u007f]/u.test(v)&&v!=='.'&&v!=='..';
const segments=new Intl.Segmenter('zh-CN',{granularity:'grapheme'});
export function withinNoteLimit(s){let count=0;for(const _ of segments.segment(s))if(++count>5000)return false;return true}
export function validateNote(n){return plain(n)&&noteIdValid(n.id)&&['peng','ping'].includes(n.role)&&typeof n.content==='string'&&!!n.content.trim()&&withinNoteLimit(n.content)&&realDate(n.date)&&Number.isSafeInteger(n.sequence)&&n.sequence>0&&(n.createdAt===null||typeof n.createdAt==='string'&&Number.isFinite(Date.parse(n.createdAt)))}
export function parseNoteCommand(method,id,input){
 const keys=['operationId','deviceId','datasetEpoch','expectedRevision','payload'];if(!plain(input)||Object.keys(input).length!==5||!keys.every(k=>Object.hasOwn(input,k))||!['operationId','deviceId','datasetEpoch'].every(k=>idValid(input[k]))||input.expectedRevision!==null&&(!Number.isSafeInteger(input.expectedRevision)||input.expectedRevision<1))fail(400,'INVALID_COMMAND');
 const p=input.payload,allowed=method==='DELETE'?['noteId']:['noteId','content','stickerId','businessDate'];if(!['PUT','DELETE'].includes(method)||!noteIdValid(id)||!plain(p)||p.noteId!==id||Object.keys(p).length!==allowed.length||!allowed.every(k=>Object.hasOwn(p,k)))fail(400,'INVALID_NOTE');
 if(method==='PUT'&&(typeof p.content!=='string'||!p.content.trim()||!withinNoteLimit(p.content)||p.stickerId!==null&&!idValid(p.stickerId)||typeof p.businessDate!=='string'||p.businessDate.length>160))fail(400,'INVALID_NOTE');return input;
}
export function mergeNote(old,p,ctx,now,sequence){return old?{...old,content:p.content,stickerId:p.stickerId,updatedAt:new Date(now).toISOString()}:{id:p.noteId,sequence,role:ctx.role,content:p.content,date:businessDate(now),createdAt:new Date(now).toISOString(),updatedAt:new Date(now).toISOString(),legacy:false,stickerId:p.stickerId,legacyMetadata:{}}}
export function validNoteRow(row){try{const n=JSON.parse(row.payload_json);return plain(n)&&noteIdValid(row.id)&&n.id===row.id&&plain(n.legacyMetadata)&&Number.isSafeInteger(row.revision)&&row.revision>=1&&Number.isSafeInteger(row.updated_at)&&row.updated_at>=0&&(row.deleted_at===null||Number.isSafeInteger(row.deleted_at)&&row.deleted_at>=0)}catch{return false}}
