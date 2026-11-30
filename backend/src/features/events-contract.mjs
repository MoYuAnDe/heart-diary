import {fail,idValid} from '../auth/authorize.mjs';
import {realDate} from './couple-contract.mjs';
const plain=v=>v!==null&&typeof v==='object'&&!Array.isArray(v)&&Object.getPrototypeOf(v)===Object.prototype;
const diff=(a,b)=>Math.round((Date.parse(a+'T00:00:00Z')-Date.parse(b+'T00:00:00Z'))/86400000);
export const isMeeting=e=>Object.hasOwn(e,'meeting')?e.meeting===true:(!e.annual&&typeof e.title==='string'&&e.title.includes('见面'));
export function validateEvent(e){return plain(e)&&idValid(e.id)&&typeof e.title==='string'&&e.title.trim().length>=1&&e.title.trim().length<=60&&typeof e.annual==='boolean'&&(!Object.hasOwn(e,'meeting')||typeof e.meeting==='boolean')&&(!Object.hasOwn(e,'sample')||typeof e.sample==='boolean')&&realDate(e.date)&&(!isMeeting(e)||!e.annual)&&(!e.endDate||(typeof e.endDate==='string'&&realDate(e.endDate)&&isMeeting(e)&&e.endDate>=e.date))&&(!Object.hasOwn(e,'endDate')||typeof e.endDate==='string')}
export function parseEventCommand(method,id,input){
 const keys=['operationId','deviceId','datasetEpoch','expectedRevision','payload'];if(!plain(input)||Object.keys(input).length!==5||!keys.every(k=>Object.hasOwn(input,k))||!['operationId','deviceId','datasetEpoch'].every(k=>idValid(input[k]))||input.expectedRevision!==null&&(!Number.isSafeInteger(input.expectedRevision)||input.expectedRevision<1))fail(400,'INVALID_COMMAND');
 const p=input.payload,allowed=method==='DELETE'?['eventId']:['eventId','title','date','annual','meeting','endDate'];
 if(!plain(p)||!idValid(id)||p.eventId!==id||Object.keys(p).some(k=>!allowed.includes(k))||(method==='PUT'&&!['title','date','annual'].every(k=>Object.hasOwn(p,k)))||!['PUT','DELETE'].includes(method))fail(400,'INVALID_EVENT');
 if(method==='PUT'&&(typeof p.title!=='string'||typeof p.annual!=='boolean'||!realDate(p.date)||Object.hasOwn(p,'meeting')&&typeof p.meeting!=='boolean'||Object.hasOwn(p,'endDate')&&typeof p.endDate!=='string'))fail(400,'INVALID_EVENT');
 return {...input,payload:method==='PUT'?{...p,title:p.title.trim()}:p};
}
export function mergeEvent(old,p){const {eventId,...fields}=p,e={...old,...fields,id:eventId,sample:false};if(!validateEvent(e))fail(400,'INVALID_EVENT');return e}
export function eventDisplay(e,today){
 if(!realDate(today))throw Error('INVALID_DATE');
 if(!validateEvent(e))return{phase:'invalid',label:'日期或资料需核对',days:null,targetDate:null,leapNote:''};
 let target=e.date,leapNote='';
 if(e.annual){let year=Number(today.slice(0,4));const annual=y=>{const raw=String(y).padStart(4,'0')+e.date.slice(4);return realDate(raw)?raw:String(y).padStart(4,'0')+'-03-01'};target=annual(year);if(target<today)target=annual(++year);if(e.date.endsWith('-02-29')&&target.endsWith('-03-01'))leapNote='非闰年于3月1日纪念'}
 const n=diff(target,today);let phase=n>0?'upcoming':n===0?'today':'past',days=Math.abs(n),label=n>0?'距离还有'+days+'天':n===0?'就是今天':'已经过去'+days+'天';
 if(isMeeting(e)){
  if(n>0)label=n===1?'明天见':n<=7?'本周见':n<=14?'期待见面':'距离见面还有'+n+'天';
  else if(n===0)label='今天见';
  else if(e.endDate){if(today<=e.endDate){phase='ongoing';days=0;label='正在一起'}else{days=diff(today,e.endDate);phase=days<=3?'review':'past';label='已结束'+days+'天'}}
 }
 return{phase,label,days,targetDate:target,leapNote};
}
export function projectEvent(e,today){return {...e,display:eventDisplay(e,today)}}
export function sortEvents(events){return events.slice().sort((a,b)=>{const ap=['past','invalid'].includes(a.display.phase),bp=['past','invalid'].includes(b.display.phase);return Number(ap)-Number(bp)||(a.display.days??Infinity)-(b.display.days??Infinity)||(a.legacyOrder??0)-(b.legacyOrder??0)||a.id.localeCompare(b.id)})}
export function selectSpecialDates(events,today){
 const active=events.filter(e=>e.deletedAt==null).map(e=>projectEvent(e,today)),meetings=active.filter(e=>isMeeting(e)&&e.display.phase!=='invalid').sort((a,b)=>a.date.localeCompare(b.date)||a.id.localeCompare(b.id));
 const ongoing=meetings.filter(e=>['today','ongoing'].includes(e.display.phase));
 const meeting=ongoing.at(-1)??meetings.filter(e=>e.display.phase==='review').sort((a,b)=>b.endDate.localeCompare(a.endDate))[0]??meetings.find(e=>e.display.phase==='upcoming')??null;
 const anniversaries=sortEvents(active.filter(e=>!isMeeting(e)&&['today','upcoming'].includes(e.display.phase))),anniversary=anniversaries[0]??null;
 const anniversaryExtraCount=anniversary?anniversaries.filter(e=>e.display.targetDate===anniversary.display.targetDate).length-1:0;
 return{today,meeting,anniversary,anniversaryExtraCount,empty:meeting===null&&anniversary===null};
}
export function validEventRow(row){
 try{const e=JSON.parse(row.payload_json);return plain(e)&&idValid(row.id)&&e.id===row.id&&(validateEvent(e)||plain(e.legacyMetadata))&&(!Object.hasOwn(e,'legacyMetadata')||plain(e.legacyMetadata))&&Number.isSafeInteger(e.legacyOrder)&&e.legacyOrder>=0&&Number.isSafeInteger(row.revision)&&row.revision>=1&&Number.isSafeInteger(row.updated_at)&&row.updated_at>=0&&(row.deleted_at===null||Number.isSafeInteger(row.deleted_at)&&row.deleted_at>=0)}catch{return false}
}
