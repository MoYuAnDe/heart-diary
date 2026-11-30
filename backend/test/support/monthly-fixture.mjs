import crypto from 'node:crypto';
export const monthlyStamp='2026-09-20T10:11:12+08:00';
export const monthlyEntry={id:'legacy-entry',date:'2026-09-09',text:'保留来源正文',why:'原始理由',author:0,owner_role:'peng'};
export const monthlyRevision=crypto.createHash('sha256').update(JSON.stringify({kind:'entry',id:monthlyEntry.id,date:monthlyEntry.date,text:monthlyEntry.text,why:monthlyEntry.why})).digest('hex');
export function monthlyFixture(){const ref={kind:'entry',id:monthlyEntry.id,revision:monthlyRevision};return {
 diary:{id:'couple',version:0,payload:{entries:[monthlyEntry]}},
 monthlyMemories:[{id:'month-original',coupleId:'couple',month:'2026-09',cutoffDate:'2026-09-30',revision:4,status:'draft',summary:'短回顾原文',reviewSummary:'',summarySources:JSON.stringify([ref]),reviewSummarySources:'[]',mutationToken:'business-concurrency-fence',createdAt:monthlyStamp,updatedAt:monthlyStamp,extension:{unknownAuthor:null,verbatim:['  原文\n']}}],
 monthlyMemoryEvents:[{id:'event-original',monthlyId:'month-original',dateStart:'2026-09-09',dateEnd:null,datePrecision:'day',title:'保留标题',body:'保留正文',reviewPayload:'{}',origin:'generated',status:'active',revision:2,sortOrder:7,createdAt:monthlyStamp,updatedAt:monthlyStamp},{id:'event-stale',monthlyId:'month-original',dateStart:null,dateEnd:null,datePrecision:'unknown',title:'',body:'',reviewPayload:JSON.stringify({title:'待核对旧标题',body:'旧正文',dateStart:null,dateEnd:null,datePrecision:'unknown'}),origin:'generated',status:'stale',revision:3,sortOrder:8,createdAt:monthlyStamp,updatedAt:monthlyStamp}],
 monthlyMemorySources:[{id:'source-original',eventId:'event-original',kind:'entry',sourceId:monthlyEntry.id,revision:monthlyRevision},{id:'source-stale',eventId:'event-stale',kind:'entry',sourceId:monthlyEntry.id,revision:'historical-revision'}],
 monthlyMemorySuggestions:[{id:'pending-original',monthlyId:'month-original',baseRevision:4,payload:JSON.stringify({summary:'待采纳短回顾',events:[],sourceRefs:[ref],generationBatch:'historical-completed-run',cutoffDate:'2026-09-30'}),status:'pending',createdAt:monthlyStamp},{id:'ignored-original',monthlyId:'month-original',baseRevision:2,payload:'{}',status:'ignored',createdAt:monthlyStamp}],
 monthlyMemorySuppressions:[{id:'suppression-original',month:'2026-09',eventId:'removed-event',sourceRefs:'[]',scope:'event',createdAt:monthlyStamp}],
 };}
