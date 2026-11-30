import {fail,idValid} from '../auth/authorize.mjs';
export const suggestionStatuses=['idea','backlog','doing','done','wont_do'];
export const suggestionIdValid=id=>typeof id==='string'&&id.length>0&&id.length<=200&&!/[\u0000-\u001f]/.test(id);
const plain=v=>v!==null&&typeof v==='object'&&!Array.isArray(v),segments=new Intl.Segmenter('zh-CN',{granularity:'grapheme'});
const text=(v,max)=>typeof v==='string'&&Array.from(segments.segment(v)).length<=max;
export function parseSuggestionCommand(method,id,input){
 if(!plain(input)||Object.keys(input).sort().join(',')!=='datasetEpoch,deviceId,expectedRevision,operationId,payload'||!['operationId','deviceId','datasetEpoch'].every(k=>idValid(input[k]))||input.expectedRevision!==null&&(!Number.isSafeInteger(input.expectedRevision)||input.expectedRevision<1))fail(400,'INVALID_COMMAND');
 const p=input.payload,create=method==='PUT';if(!plain(p)||!suggestionIdValid(id)||p.suggestionId!==id||!['PUT','PATCH'].includes(method))fail(400,'INVALID_SUGGESTION');
 if(create){if(Object.keys(p).sort().join(',')!=='description,suggestionId,title'||!text(p.title,100)||!p.title.trim()||!text(p.description,5000)||input.expectedRevision!==null||!/^suggestion:(peng|ping):[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(id))fail(400,'INVALID_SUGGESTION')}
 else if(Object.keys(p).some(k=>!['suggestionId','description','status','processingNote'].includes(k))||
  !['description','status','processingNote'].some(k=>Object.hasOwn(p,k))||
  Object.hasOwn(p,'description')&&!text(p.description,5000)||
  Object.hasOwn(p,'status')&&!suggestionStatuses.includes(p.status)||
  Object.hasOwn(p,'processingNote')&&!text(p.processingNote,5000)||input.expectedRevision===null)fail(400,'INVALID_SUGGESTION');
 return {...input,payload:{...p,...(create?{title:p.title.trim()}:{})}};
}
export function validSuggestionRow(r){try{const p=JSON.parse(r.payload_json),s=JSON.parse(r.source_json);return suggestionIdValid(r.id)&&p.id===r.id&&[null,'peng','ping'].includes(p.authorRole)&&typeof p.title==='string'&&typeof p.description==='string'&&(!Object.hasOwn(p,'processingNote')||text(p.processingNote,5000))&&suggestionStatuses.includes(p.status)&&['createdAt','updatedAt','completedAt'].every(k=>p[k]===null||typeof p[k]==='string'&&Number.isFinite(Date.parse(p[k])))&&Number.isSafeInteger(p.legacyOrder)&&p.legacyOrder>=0&&Number.isSafeInteger(r.revision)&&r.revision>=1&&Number.isSafeInteger(r.updated_at)&&plain(s)}catch{return false}}
