import {fail,idValid} from '../auth/authorize.mjs';
const plain=v=>v!==null&&typeof v==='object'&&!Array.isArray(v)&&Object.getPrototypeOf(v)===Object.prototype;
const fields=(v,keys)=>plain(v)&&Object.keys(v).length===keys.length&&keys.every(k=>Object.hasOwn(v,k));
export const realDate=s=>typeof s==='string'&&/^\d{4}-\d{2}-\d{2}$/.test(s)&&Number.isFinite(Date.parse(s+'T00:00:00Z'))&&new Date(s+'T00:00:00Z').toISOString().slice(0,10)===s;
const nameValid=n=>typeof n==='string'&&n===n.trim()&&n.length>=1&&n.length<=12;
export function parseCoupleCommand(path,input){
 if(!fields(input,['operationId','deviceId','datasetEpoch','expectedRevision','payload'])||!['operationId','deviceId','datasetEpoch'].every(k=>idValid(input[k]))||input.expectedRevision!==null&&(!Number.isSafeInteger(input.expectedRevision)||input.expectedRevision<1))fail(400,'INVALID_COMMAND');
 if(/^\/api\/v2\/profiles\/(peng|ping)$/.test(path)){
  const p=input.payload;if(!fields(p,['name','avatarAssetId'])||typeof p.name!=='string'||!nameValid(p.name.trim())||p.avatarAssetId!==null&&!idValid(p.avatarAssetId))fail(400,'INVALID_PROFILE');
  return {...input,payload:{name:p.name.trim(),avatarAssetId:p.avatarAssetId}};
 }
 if(path==='/api/v2/start'&&fields(input.payload,['date'])&&realDate(input.payload.date))return input;
 fail(400,'INVALID_COMMAND');
}
export function validProfile(p){return fields(p,['role','name','avatar_asset_id','revision','updated_at'])&&['peng','ping'].includes(p.role)&&nameValid(p.name)&&(p.avatar_asset_id===null||idValid(p.avatar_asset_id))&&Number.isSafeInteger(p.revision)&&p.revision>=1&&Number.isSafeInteger(p.updated_at)&&p.updated_at>=0}
export function validRelationship(p){return fields(p,['id','start_date','revision','updated_at'])&&p.id==='couple-lab'&&realDate(p.start_date)&&Number.isSafeInteger(p.revision)&&p.revision>=1&&Number.isSafeInteger(p.updated_at)&&p.updated_at>=0}
export function businessDate(at=Date.now()){const parts=new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'}).formatToParts(at);return ['year','month','day'].map(k=>parts.find(x=>x.type===k).value).join('-')}
const days=(a,b)=>Math.round((Date.parse(a+'T00:00:00Z')-Date.parse(b+'T00:00:00Z'))/86400000);
export function daysTogether(start,today){if(start===null)return null;if(!realDate(start)||!realDate(today))throw Error('INVALID_DATE');return Math.max(0,days(today,start)+1)}
export function selectHomeEntries(entries,today){
 if(!realDate(today))throw Error('INVALID_DATE');
 const sorted=entries.filter(e=>e.date<=today).slice().sort((a,b)=>b.date.localeCompare(a.date)||(b.time??'').localeCompare(a.time??'')||(a.legacyOrder??0)-(b.legacyOrder??0)||a.id.localeCompare(b.id));
 const current=sorted.filter(e=>e.date===today);if(current.length)return{mode:'today',entries:current};
 const recent=sorted.filter(e=>days(today,e.date)>=1&&days(today,e.date)<=2);if(recent.length)return{mode:'recent-days',entries:recent};
 return sorted.length?{mode:'history',entries:sorted.slice(0,1)}:{mode:'empty',entries:[]};
}
