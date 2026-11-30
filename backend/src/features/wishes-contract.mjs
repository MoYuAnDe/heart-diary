import {fail,idValid} from '../auth/authorize.mjs';
import {realDate,businessDate} from './couple-contract.mjs';
const plain=v=>v!==null&&typeof v==='object'&&!Array.isArray(v)&&Object.getPrototypeOf(v)===Object.prototype;
export function validateWish(w){return plain(w)&&idValid(w.id)&&typeof w.text==='string'&&w.text.trim().length>=1&&w.text.trim().length<=100&&(!Object.hasOwn(w,'done')||realDate(w.done))&&(!Object.hasOwn(w,'entry')||idValid(w.entry))&&(!Object.hasOwn(w,'addedBy')||['peng','ping'].includes(w.addedBy))&&(!Object.hasOwn(w,'completedByRole')||['peng','ping','admin'].includes(w.completedByRole))&&(!Object.hasOwn(w,'completedAt')||typeof w.completedAt==='string'&&Number.isFinite(Date.parse(w.completedAt)))&&(!Object.hasOwn(w,'sample')||typeof w.sample==='boolean')}
export function parseWishCommand(method,id,input){
 const keys=['operationId','deviceId','datasetEpoch','expectedRevision','payload'];if(!plain(input)||Object.keys(input).length!==5||!keys.every(k=>Object.hasOwn(input,k))||!['operationId','deviceId','datasetEpoch'].every(k=>idValid(input[k]))||input.expectedRevision!==null&&(!Number.isSafeInteger(input.expectedRevision)||input.expectedRevision<1))fail(400,'INVALID_COMMAND');
 const p=input.payload,allowed=method==='DELETE'?['wishId']:['wishId','text','done','entryId','doneDate'];
 if(!['PUT','DELETE'].includes(method)||!idValid(id)||!plain(p)||p.wishId!==id||Object.keys(p).some(k=>!allowed.includes(k)))fail(400,'INVALID_WISH');
 if(method==='PUT'&&(!['text','done','entryId'].every(k=>Object.hasOwn(p,k))||typeof p.text!=='string'||p.text.trim().length<1||p.text.trim().length>100||typeof p.done!=='boolean'||p.entryId!==null&&!idValid(p.entryId)||Object.hasOwn(p,'doneDate')&&(!p.done||!realDate(p.doneDate))))fail(400,'INVALID_WISH');
 return {...input,payload:method==='PUT'?{...p,text:p.text.trim()}:p};
}
export function mergeWish(old,p,ctx,now,legacyOrder){
 if(Object.hasOwn(p,'doneDate')&&ctx.role!=='admin')fail(403,'FORBIDDEN');
 const w={...(old??{}),id:p.wishId,text:p.text.trim(),sample:false,legacyOrder,legacyMetadata:old?.legacyMetadata??{}};
 if(!old&&ctx.role!=='admin')w.addedBy=ctx.role;
 if(p.entryId===null)delete w.entry;else w.entry=p.entryId;
 if(p.done){w.done=ctx.role==='admin'?(p.doneDate??old?.done??businessDate(now)):(old?.done??businessDate(now));if(!old?.done){w.completedByRole=ctx.role;w.completedAt=new Date(now).toISOString()}}
 else for(const k of ['done','completedByRole','completedAt'])delete w[k];
 return w;
}
export function validWishRow(row){try{const w=JSON.parse(row.payload_json);return plain(w)&&idValid(row.id)&&w.id===row.id&&(validateWish(w)||plain(w.legacyMetadata))&&plain(w.legacyMetadata)&&Number.isSafeInteger(w.legacyOrder)&&w.legacyOrder>=0&&Number.isSafeInteger(row.revision)&&row.revision>=1&&Number.isSafeInteger(row.updated_at)&&row.updated_at>=0&&(row.deleted_at===null||Number.isSafeInteger(row.deleted_at)&&row.deleted_at>=0)}catch{return false}}
