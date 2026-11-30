import {fail,idValid} from '../auth/authorize.mjs';
const object=v=>v!==null&&typeof v==='object'&&!Array.isArray(v),exact=(v,keys)=>object(v)&&Object.keys(v).every(k=>keys.includes(k));
const uuid=v=>typeof v==='string'&&/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(v);
const segments=new Intl.Segmenter('zh-CN',{granularity:'grapheme'}),invalid=()=>fail(400,'INVALID_CATALOG');
export function cleanMoodLabel(value){
 if(typeof value!=='string'||/[\p{Cc}\u2028\u2029]/u.test(value))invalid();const label=value.trim().normalize('NFC');
 if(!label.replace(/[\p{White_Space}\p{Default_Ignorable_Code_Point}\p{Mark}]/gu,'')||label.length>512||Array.from(segments.segment(label)).length>5)invalid();return label;
}
function cleanStickerLabel(value){
 if(typeof value!=='string')invalid();
 const label=value.trim();
 if(!label||label.length>80||/[\r\n]/.test(label))invalid();
 return label;
}
export function parseMemberStickerCommand(input){
 if(!exact(input,['operationId','deviceId','datasetEpoch','id','assetId','label'])||
   !['operationId','deviceId','datasetEpoch','assetId'].every(k=>idValid(input[k]))||!uuid(input.id))invalid();
 return {operationId:input.operationId,payload:{kind:'sticker',action:'create',id:input.id,assetId:input.assetId,label:cleanStickerLabel(input.label)}};
}
export function parseCatalogCommand(input){
 if(!exact(input,['operationId','deviceId','datasetEpoch','expectedRevision','payload'])||!['operationId','deviceId','datasetEpoch'].every(k=>idValid(input[k]))||!Number.isSafeInteger(input.expectedRevision)||input.expectedRevision<1)invalid();
 const p=input.payload;if(!object(p)||!['mood','sticker'].includes(p.kind)||!['create','update','delete','reorder'].includes(p.action))invalid();
 const base=['kind','action'],fields=p.action==='create'?[...base,'id','label','enabled',...(p.kind==='sticker'?['assetId','beforeId']:[])]:p.action==='update'?[...base,'id','label','enabled']:p.action==='delete'?[...base,'id','confirm']:[...base,'ids'];
 if(!exact(p,fields)||Object.hasOwn(p,'enabled')&&typeof p.enabled!=='boolean')invalid();
 if(p.action==='reorder'){if(!Array.isArray(p.ids)||p.ids.length>10000||p.ids.some(id=>!idValid(id))||new Set(p.ids).size!==p.ids.length)invalid()}
 else{if(!idValid(p.id)||p.action==='create'&&!uuid(p.id))invalid();if(p.action==='delete'&&p.confirm!=='这个操作无法撤销。')invalid();if(p.action==='create'&&(!Object.hasOwn(p,'label')||p.kind==='sticker'&&!idValid(p.assetId)))invalid();if(p.action==='update'&&!Object.hasOwn(p,'label')&&!Object.hasOwn(p,'enabled'))invalid()}
 if(Object.hasOwn(p,'beforeId')&&!idValid(p.beforeId))invalid();
 const result=structuredClone(input);if(Object.hasOwn(p,'label'))result.payload.label=p.kind==='mood'?cleanMoodLabel(p.label):cleanStickerLabel(p.label);return result;
}
