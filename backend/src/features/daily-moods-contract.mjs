import crypto from 'node:crypto';
import {fail,idValid} from '../auth/authorize.mjs';
import {realDate,businessDate} from './couple-contract.mjs';
export const dailyMoodOptions=Object.freeze([
 ['sweet','🥰','甜甜的'],['happy','😊','开心'],['calm','😌','安心'],['okay','🙂','还不错'],['ordinary','😐','平平淡淡'],['tired','🥱','有点累'],['low','😔','低落'],['hurt','🥺','委屈'],['restless','😤','烦躁'],['angry','😡','生气'],['unwell','🤒','不舒服'],['missing','🥹','想你'],['nervous','😰','紧张'],['scared','😨','害怕'],['sleepy','😴','困']
].map(([moodKey,emoji,label])=>Object.freeze({moodKey,emoji,label})));
const plain=v=>v!==null&&typeof v==='object'&&!Array.isArray(v)&&Object.getPrototypeOf(v)===Object.prototype;
const fields=(v,keys)=>plain(v)&&Object.keys(v).length===keys.length&&keys.every(k=>Object.hasOwn(v,k));
export const dailyMoodOption=key=>dailyMoodOptions.find(o=>o.moodKey===key);
export function parseDailyMoodCommand(method,input){
 if(!fields(input,['operationId','deviceId','datasetEpoch','expectedRevision','payload'])||!['operationId','deviceId','datasetEpoch'].every(k=>idValid(input[k]))||input.expectedRevision!==null&&(!Number.isSafeInteger(input.expectedRevision)||input.expectedRevision<1))fail(400,'INVALID_COMMAND');
 const p=input.payload;if(!plain(p)||!realDate(p.date))fail(400,'INVALID_DAILY_MOOD');
 if(method==='PUT'){if(!(fields(p,['date','moodKey'])||fields(p,['date','moodKey','role']))||!dailyMoodOption(p.moodKey)||Object.hasOwn(p,'role')&&!['peng','ping'].includes(p.role))fail(400,'INVALID_DAILY_MOOD')}
 else if(method!=='DELETE'||!fields(p,['date','role','confirm'])||!['peng','ping'].includes(p.role)||p.confirm!=='这个操作无法撤销。')fail(400,'INVALID_DAILY_MOOD');return input;
}
export function dailyMoodTarget(method,p,ctx,now){
 if(!ctx||!['peng','ping','admin'].includes(ctx.role))fail(403,'FORBIDDEN');
 if(ctx.role!=='admin'&&(method==='DELETE'||Object.hasOwn(p,'role')))fail(403,'FORBIDDEN');
 if(ctx.role==='admin'&&!['peng','ping'].includes(p.role))fail(400,'INVALID_DAILY_MOOD');
 const today=businessDate(now);if(method==='PUT'&&p.date>today)fail(400,'FUTURE_DATE');if(ctx.role!=='admin'&&p.date!==today)fail(409,'DAY_CHANGED');return ctx.role==='admin'?p.role:ctx.role;
}
export function mergeDailyMood(old,p,role,now){const timestamp=new Date(now).toISOString();return {...(old??{id:crypto.randomUUID(),role,date:p.date,createdAt:timestamp,legacyMetadata:{}}),moodKey:p.moodKey,emoji:dailyMoodOption(p.moodKey).emoji,updatedAt:timestamp}}
const stamp=v=>typeof v==='string'&&Number.isFinite(Date.parse(v));
export function validDailyMoodRow(row){try{const n=JSON.parse(row.payload_json);return plain(n)&&idValid(row.id)&&n.id===row.id&&['peng','ping'].includes(row.role)&&n.role===row.role&&realDate(row.date)&&n.date===row.date&&!!dailyMoodOption(n.moodKey)&&n.emoji===dailyMoodOption(n.moodKey).emoji&&stamp(n.createdAt)&&stamp(n.updatedAt)&&plain(n.legacyMetadata)&&Number.isSafeInteger(row.revision)&&row.revision>=1&&Number.isSafeInteger(row.updated_at)&&row.updated_at>=0&&(row.deleted_at===null||Number.isSafeInteger(row.deleted_at)&&row.deleted_at>=0)}catch{return false}}
