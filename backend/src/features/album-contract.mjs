import {fail,idValid} from '../auth/authorize.mjs';
const plain=v=>v!==null&&typeof v==='object'&&!Array.isArray(v)&&Object.getPrototypeOf(v)===Object.prototype;
export const albumIdValid=v=>typeof v==='string'&&v.length>0&&v.length<=200&&!/[\\/\u0000-\u0020\u007f-\u009f]/u.test(v)&&v!=='.'&&v!=='..';
const segments=new Intl.Segmenter('zh-CN',{granularity:'grapheme'});
export function albumCaptionValid(v){if(typeof v!=='string'||v.length>10000)return false;let count=0;for(const _ of segments.segment(v))if(++count>200)return false;return true}
export function albumDateValid(value,precision){
 if(precision==='unknown')return value===null;
 if(typeof value!=='string'||!['year','month','day'].includes(precision))return false;
 if(!/^\d{4}$/.test(value.slice(0,4))||value.slice(0,4)==='0000')return false;
 if(precision==='year')return /^\d{4}$/.test(value);
 if(precision==='month')return /^\d{4}-(0[1-9]|1[0-2])$/.test(value);
 if(!/^\d{4}-\d{2}-\d{2}$/.test(value))return false;
 const parsed=new Date(value+'T00:00:00Z');return Number.isFinite(parsed.getTime())&&parsed.toISOString().slice(0,10)===value;
}
export function parseAlbumCommand(method,id,input){
 const keys=['operationId','deviceId','datasetEpoch','expectedRevision','payload'];
 if(!plain(input)||Object.keys(input).length!==5||!keys.every(k=>Object.hasOwn(input,k))||!['operationId','deviceId','datasetEpoch'].every(k=>idValid(input[k]))||input.expectedRevision!==null&&(!Number.isSafeInteger(input.expectedRevision)||input.expectedRevision<1))fail(400,'INVALID_COMMAND');
 const p=input.payload,create=method==='PUT',remove=method==='DELETE',required=remove?['albumId','confirm']:['albumId','photoDate','datePrecision','caption',...(create?['assetId','originalFilename']:[])],allowed=[...required,...(create?['originalTakenAt']:[])];
 if(!['PUT','PATCH','DELETE'].includes(method)||!albumIdValid(id)||!plain(p)||p.albumId!==id||required.some(k=>!Object.hasOwn(p,k))||Object.keys(p).some(k=>!allowed.includes(k)))fail(400,'INVALID_ALBUM');
 if(remove){if(p.confirm!==true||input.expectedRevision===null)fail(400,'INVALID_ALBUM')}
 else if(!albumDateValid(p.photoDate,p.datePrecision)||!albumCaptionValid(p.caption)||create&&(!idValid(p.assetId)||p.originalFilename!==null&&(typeof p.originalFilename!=='string'||!p.originalFilename.length||p.originalFilename.length>255)||Object.hasOwn(p,'originalTakenAt')&&p.originalTakenAt!==null&&(typeof p.originalTakenAt!=='string'||p.originalTakenAt.length>80))||!create&&input.expectedRevision===null)fail(400,'INVALID_ALBUM');
 return input;
}
const stamp=v=>v===null||typeof v==='string'&&Number.isFinite(Date.parse(v));
export function validAlbumRow(r){try{const p=JSON.parse(r.payload_json),s=JSON.parse(r.source_json),proof=p.mediaProvenance;return plain(p)&&plain(s)&&albumIdValid(r.id)&&p.id===r.id&&idValid(r.asset_id)&&p.assetId===r.asset_id&&[null,'peng','ping','admin'].includes(p.uploaderRole)&&albumDateValid(p.photoDate,p.datePrecision)&&typeof p.caption==='string'&&Number.isSafeInteger(p.sortOrder)&&[null,'string'].includes(p.originalFilename===null?null:typeof p.originalFilename)&&(p.originalTakenAt===null||typeof p.originalTakenAt==='string')&&stamp(p.createdAt)&&stamp(p.updatedAt)&&typeof p.hasOriginal==='boolean'&&plain(proof)&&proof.assetId===r.asset_id&&proof.hasOriginal===p.hasOriginal&&['upload','legacy-mapping'].includes(proof.kind)&&(proof.kind==='upload'?p.hasOriginal&&Object.keys(s).length===0:typeof proof.sourceKey==='string'&&proof.sourceKey===(s.fileKey??s.file_key))&&Number.isSafeInteger(r.revision)&&r.revision>=1&&Number.isSafeInteger(r.updated_at)&&r.updated_at>=0&&(r.deleted_at===null||Number.isSafeInteger(r.deleted_at)&&r.deleted_at>=0)}catch{return false}}
