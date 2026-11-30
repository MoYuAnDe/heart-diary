import {fail,idValid} from '../auth/authorize.mjs';
import {albumIdValid} from './album-contract.mjs';

const plain=v=>v!==null&&typeof v==='object'&&!Array.isArray(v)&&Object.getPrototypeOf(v)===Object.prototype;
const exact=(v,keys)=>plain(v)&&Object.keys(v).length===keys.length&&keys.every(k=>Object.hasOwn(v,k));
export const albumCommentIdValid=v=>typeof v==='string'&&/^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(v);
export const albumCommentRole=v=>v==='peng'||v==='ping';
const validBody=v=>typeof v==='string'&&v===v.trim()&&!/[\u0000\uD800-\uDFFF]/u.test(v)&&[...v].length>=1&&[...v].length<=200;
const time=v=>Number.isSafeInteger(v)&&v>=0&&v<=8_640_000_000_000_000;
const revision=v=>Number.isSafeInteger(v)&&v>=1;

export function parseAlbumCommentCommand(method,photoId,id,input){
 if(!exact(input,['operationId','deviceId','datasetEpoch','expectedRevision','payload'])||
    !['operationId','deviceId','datasetEpoch'].every(k=>idValid(input[k])))fail(400,'INVALID_COMMAND');
 const p=input.payload,create=method==='POST',remove=method==='DELETE';
 if(!['POST','PATCH','DELETE'].includes(method)||!albumIdValid(photoId)||
    (create?(id!==null||input.expectedRevision!==null||!exact(p,['commentId','content'])||!albumCommentIdValid(p.commentId)):
     (!albumCommentIdValid(id)||!revision(input.expectedRevision)||!exact(p,[remove?'confirm':'content']))))fail(400,'INVALID_COMMENT');
 if(remove){if(p.confirm!=='这个操作无法撤销。')fail(400,'INVALID_COMMENT');return input}
 const content=typeof p.content==='string'?p.content.trim():null;
 if(!validBody(content))fail(400,'INVALID_COMMENT');
 return {...input,payload:{...p,content}};
}

export function validAlbumCommentRow(r){
 return r&&albumCommentIdValid(r.id)&&albumIdValid(r.photo_id)&&albumCommentRole(r.author_role)&&
  time(r.created_at)&&time(r.updated_at)&&r.updated_at>=r.created_at&&revision(r.revision)&&
  (r.deleted_at===null?validBody(r.content):
   r.deleted_at===r.updated_at&&r.content===null&&r.revision>=2);
}

export function validAlbumCommentDeletionRow(r){
 return r&&idValid(r.history_id)&&albumCommentIdValid(r.comment_id)&&idValid(r.operation_id)&&
  revision(r.from_revision)&&validBody(r.content)&&time(r.updated_at)&&time(r.deleted_at)&&r.updated_at<=r.deleted_at;
}
