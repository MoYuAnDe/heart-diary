import crypto from 'node:crypto';
import {assertBusinessSource,provenanceHash} from './provenance.mjs';

// V57's admin JSON export omits monthly memories. The portable archive data and
// the SQLite business tables are the two real sources supported here.
export const monthlyTables=Object.freeze({memories:'monthly_memories',events:'monthly_memory_events',sources:'monthly_memory_sources',suggestions:'monthly_memory_suggestions',suppressions:'monthly_memory_suppressions'});
const legacyKeys={memories:'monthlyMemories',events:'monthlyMemoryEvents',sources:'monthlyMemorySources',suggestions:'monthlyMemorySuggestions',suppressions:'monthlyMemorySuppressions'};
export const monthlyColumns=Object.freeze({
 memories:'id couple_id month cutoff_date revision status summary review_summary summary_sources review_summary_sources mutation_token created_at updated_at source_json',
 events:'id monthly_id date_start date_end date_precision title body review_payload origin status revision sort_order created_at updated_at source_json',
 sources:'id event_id kind source_id revision source_json',
 suggestions:'id monthly_id base_revision payload status created_at source_json',
 suppressions:'id month event_id source_refs scope created_at source_json',
});
const object=x=>x!==null&&typeof x==='object'&&!Array.isArray(x),id=x=>typeof x==='string'&&x.length>0&&x.length<=1024,positive=x=>Number.isSafeInteger(x)&&x>0;
const kinds=['entry','album_photo','question'],precisions=['day','range','month','unknown'];
const date=x=>typeof x==='string'&&/^\d{4}-\d{2}-\d{2}$/.test(x)&&Number.isFinite(Date.parse(x+'T00:00:00Z'))&&new Date(x+'T00:00:00Z').toISOString().slice(0,10)===x;
const month=x=>typeof x==='string'&&/^\d{4}-(0[1-9]|1[0-2])$/.test(x)&&date(x+'-01');
const json=x=>{if(typeof x!=='string')throw Error('INVALID_MONTHLY_JSON');return JSON.parse(x)};
const empty=()=>({memories:[],events:[],sources:[],suggestions:[],suppressions:[]});
const camel=x=>x.replace(/_([a-z])/g,(_,c)=>c.toUpperCase());
function safeRaw(row){if(!object(row))throw Error('INVALID_MONTHLY_ROW');const checked={...row};delete checked.mutationToken;delete checked.mutation_token;assertBusinessSource(checked);return row}
function refs(value,{revision=true,max=2000}={}){const result=json(value);if(!Array.isArray(result)||result.length>max)throw Error('INVALID_MONTHLY_REFS');const keys=new Set();for(const r of result){if(!object(r)||Object.keys(r).some(k=>!['kind','id','revision'].includes(k))||!kinds.includes(r.kind)||!id(r.id)||revision&&!id(r.revision)||!revision&&r.revision!==undefined&&typeof r.revision!=='string')throw Error('INVALID_MONTHLY_REFS');const key=r.kind+':'+r.id;if(keys.has(key))throw Error('INVALID_MONTHLY_REFS');keys.add(key)}return result}
function eventDate(e,m){if(!precisions.includes(e.date_precision))return false;if(['month','unknown'].includes(e.date_precision))return e.date_start===null&&e.date_end===null;return date(e.date_start)&&(!m||e.date_start.slice(0,7)===m.month&&e.date_start<=m.cutoff_date)&&(e.date_precision==='day'?(e.date_end===null||e.date_end===e.date_start):date(e.date_end)&&e.date_end>=e.date_start)}
function reviewValid(e,m){const p=json(e.review_payload);if(!object(p))return false;if(!Object.keys(p).length)return true;return e.status==='stale'&&m.status!=='deleted'&&Object.keys(p).every(k=>['title','body','dateStart','dateEnd','datePrecision'].includes(k))&&typeof p.title==='string'&&p.title.trim().length>0&&p.title.length<=80&&typeof p.body==='string'&&p.body.length<=1000&&eventDate({date_precision:p.datePrecision,date_start:p.dateStart,date_end:p.dateEnd})}
export function validMonthlyBundle(b){try{
 if(!object(b)||Object.keys(monthlyTables).some(k=>!Array.isArray(b[k])||new Set(b[k].map(r=>r?.id)).size!==b[k].length||b[k].some(r=>!object(r)||!id(r.id)||!object(json(r.source_json)))))return false;
 const memories=new Map(),months=new Set(),events=new Map(),sourceKeys=new Set();
 for(const m of b.memories){if(!id(m.couple_id)||!month(m.month)||months.has(m.month)||!date(m.cutoff_date)||m.cutoff_date.slice(0,7)!==m.month||!positive(m.revision)||!['draft','stale','deleted','empty'].includes(m.status)||typeof m.summary!=='string'||m.summary.length>500||typeof m.review_summary!=='string'||m.review_summary.length>500||typeof m.mutation_token!=='string'||typeof m.created_at!=='string'||typeof m.updated_at!=='string'||['stale','deleted','empty'].includes(m.status)&&m.summary!==''||m.review_summary&&m.status!=='stale')return false;const a=refs(m.summary_sources),r=refs(m.review_summary_sources);if(!m.summary&&a.length||!m.review_summary&&r.length)return false;months.add(m.month);memories.set(m.id,m)}
 for(const e of b.events){const m=memories.get(e.monthly_id);if(!m||!positive(e.revision)||!['generated','manual'].includes(e.origin)||!['active','stale','deleted'].includes(e.status)||typeof e.title!=='string'||e.title.length>80||typeof e.body!=='string'||e.body.length>1000||!Number.isSafeInteger(e.sort_order)||e.sort_order<0||typeof e.created_at!=='string'||typeof e.updated_at!=='string'||!reviewValid(e,m))return false;if(e.status==='active'?(m.status==='deleted'||!e.title.trim()||!eventDate(e,m)):(e.title!==''||e.body!==''||e.date_start!==null||e.date_end!==null||!precisions.includes(e.date_precision)))return false;events.set(e.id,e)}
 for(const s of b.sources){const key=JSON.stringify([s.event_id,s.kind,s.source_id]);if(!events.has(s.event_id)||!kinds.includes(s.kind)||!id(s.source_id)||!id(s.revision)||sourceKeys.has(key))return false;sourceKeys.add(key)}
 for(const e of b.events){const count=b.sources.filter(s=>s.event_id===e.id).length;if(count>20||e.status==='active'&&e.origin==='generated'&&!count||Object.keys(json(e.review_payload)).length&&!count)return false}
 for(const s of b.suggestions){const m=memories.get(s.monthly_id),p=json(s.payload);if(!m||!positive(s.base_revision)||!['pending','adopted','ignored','invalid'].includes(s.status)||typeof s.created_at!=='string'||!object(p))return false;if(s.status!=='pending'){if(Object.keys(p).length)return false;continue}if(m.status==='deleted'||Object.keys(p).some(k=>!['summary','events','sourceRefs','generationBatch','cutoffDate'].includes(k))||p.summary!==undefined&&(typeof p.summary!=='string'||p.summary.length>500)||!Array.isArray(p.events)||p.events.length>100||p.generationBatch!==undefined&&!id(p.generationBatch)||p.cutoffDate!==undefined&&(!date(p.cutoffDate)||p.cutoffDate.slice(0,7)!==m.month))return false;
  const ids=new Set();for(const e of p.events){if(!object(e)||!id(e.id)||ids.has(e.id)||Object.keys(e).some(k=>!['id','dateStart','dateEnd','datePrecision','title','body','sourceRefs'].includes(k))||typeof e.title!=='string'||!e.title.trim()||e.title.length>80||typeof e.body!=='string'||e.body.length>1000||!eventDate({date_precision:e.datePrecision,date_start:e.dateStart,date_end:e.dateEnd},{...m,cutoff_date:p.cutoffDate??m.cutoff_date})||!refs(JSON.stringify(e.sourceRefs),{max:20}).length)return false;ids.add(e.id)}if(p.sourceRefs!==undefined)refs(JSON.stringify(p.sourceRefs));if(p.summary&&!p.sourceRefs?.length)return false;
 }
 const suppressions=new Set();for(const s of b.suppressions){if(!month(s.month)||!['month','event'].includes(s.scope)||s.scope==='month'&&s.event_id!==null||s.scope==='event'&&!id(s.event_id)||typeof s.created_at!=='string')return false;refs(s.source_refs,{revision:false});const key=JSON.stringify([s.month,s.scope,s.event_id]);if(suppressions.has(key))return false;suppressions.add(key)}return true;
 }catch{return false}}
export function convertMonthlyMemories(source={}, {sourceMap={}}={}){
 let data=source?.data??source;if(data?.entryMigration?.sourcePayload)data=data.entryMigration.sourcePayload;
 if(!object(data))throw Error('INVALID_MONTHLY_SOURCE');const present=Object.keys(monthlyTables).filter(k=>Object.hasOwn(data,legacyKeys[k])||Object.hasOwn(data,monthlyTables[k]));if(!present.length)return empty();if(present.length!==5)throw Error('INCOMPLETE_MONTHLY_SOURCE');
 const b=empty(),mapped=(kind,sourceId)=>{const target=sourceMap[kind]?.[sourceId];if(target===undefined)return sourceId;if(!id(target))throw Error('MONTHLY_SOURCE_MAPPING_REQUIRED');return target};
 const mapRefs=(value,options)=>{const v=refs(value,options),changed=v.some(r=>mapped(r.kind,r.id)!==r.id);return changed?JSON.stringify(v.map(r=>({...r,id:mapped(r.kind,r.id)}))):value};
 for(const [k,table]of Object.entries(monthlyTables)){const sourceRows=data[legacyKeys[k]]??data[table];if(!Array.isArray(sourceRows))throw Error('INCOMPLETE_MONTHLY_SOURCE');b[k]=sourceRows.map(raw=>{safeRaw(raw);const r={};for(const c of monthlyColumns[k].split(' ').filter(c=>c!=='source_json')){if(Object.hasOwn(raw,c))r[c]=structuredClone(raw[c]);else if(Object.hasOwn(raw,camel(c)))r[c]=structuredClone(raw[camel(c)]);else throw Error('INVALID_MONTHLY_ROW')}r.source_json=JSON.stringify(raw);if(k==='memories'){r.summary_sources=mapRefs(r.summary_sources);r.review_summary_sources=mapRefs(r.review_summary_sources)}if(k==='sources')r.source_id=mapped(r.kind,r.source_id);if(k==='suppressions')r.source_refs=mapRefs(r.source_refs,{revision:false});if(k==='suggestions'){const p=json(r.payload);let changed=false;for(const e of p.events??[]){const next=mapRefs(JSON.stringify(e.sourceRefs));changed||=next!==JSON.stringify(e.sourceRefs);e.sourceRefs=JSON.parse(next)}if(p.sourceRefs){const next=mapRefs(JSON.stringify(p.sourceRefs));changed||=next!==JSON.stringify(p.sourceRefs);p.sourceRefs=JSON.parse(next)}if(changed)r.payload=JSON.stringify(p)}return r})}
 if(!validMonthlyBundle(b))throw Error('INVALID_MONTHLY_BUNDLE');return b;
}
export function monthlyBundleFromDatabase(db){return Object.fromEntries(Object.entries(monthlyTables).map(([k,t])=>[k,db.prepare('SELECT '+monthlyColumns[k].split(' ').join(',')+' FROM '+t).all()]))}
// These are V57's exact text-only source projections. Photos remain album
// identities; no source is guessed from a media file key or byte hash.
export function monthlySourceProjection(db,kind,sourceId){
 if(kind==='entry'){const row=db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get(),e=row?json(row.payload).entries?.find(e=>e.id===sourceId):null;if(!e||e.sample||!['peng','ping'].includes(e.owner_role??e.authorRole??(e.author===0?'peng':e.author===1?'ping':null))||!date(e.date))return null;return {kind:'entry',id:sourceId,date:e.date,text:e.text||'',why:e.why||''}}
 if(kind==='album_photo'){const r=db.prepare("SELECT p.* FROM album_photos p JOIN media_assets a ON a.asset_id=p.asset_id WHERE p.id=? AND p.deleted_at IS NULL AND a.state='verified' AND a.source_verified=1 AND a.source_sha256=a.sha256 AND EXISTS(SELECT 1 FROM media_links l WHERE l.owner_type='album-photo' AND l.owner_id=p.id AND l.asset_id=p.asset_id AND l.deleted_at IS NULL)").get(sourceId);if(!r)return null;const p=json(r.payload_json);if(p.datePrecision!=='day'||!date(p.photoDate))return null;return {kind:'album_photo',id:sourceId,date:p.photoDate,caption:p.caption||''}}
 if(kind==='question'){const q=db.prepare('SELECT * FROM daily_question_assignments WHERE id=?').get(sourceId);if(!q||!date(q.date))return null;const a=db.prepare('SELECT answer_index,text FROM question_answers WHERE assignment_id=? ORDER BY answer_index').all(sourceId);if(a.length!==2||a[0].answer_index!==0||a[1].answer_index!==1||a.some(a=>!a.text.trim()))return null;return {kind:'question',id:sourceId,date:q.date,question:q.question_snapshot||'',answers:{peng:a[0].text,ping:a[1].text}}}return null;
}
export function validateMonthlySources(db,b){
 const memories=new Map(b.memories.map(m=>[m.id,m])),events=new Map(b.events.map(e=>[e.id,e]));
 const check=(r,m,current)=>{const p=monthlySourceProjection(db,r.kind,r.id);if(!p||m&&(p.date.slice(0,7)!==m.month||p.date>m.cutoff_date))throw Error('MONTHLY_SOURCE_UNAVAILABLE');if(current&&crypto.createHash('sha256').update(JSON.stringify(p)).digest('hex')!==r.revision)throw Error('MONTHLY_SOURCE_REVISION_MISMATCH')};
 for(const m of b.memories){for(const r of refs(m.summary_sources))check(r,m,true);for(const r of refs(m.review_summary_sources))check(r,null,false)}
 for(const s of b.sources){const e=events.get(s.event_id);if(e.status==='active')check({kind:s.kind,id:s.source_id,revision:s.revision},memories.get(e.monthly_id),true);else if(Object.keys(json(e.review_payload)).length)check({kind:s.kind,id:s.source_id},null,false)}
 for(const s of b.suggestions)if(s.status==='pending'){const p=json(s.payload),m={...memories.get(s.monthly_id),cutoff_date:p.cutoffDate??memories.get(s.monthly_id).cutoff_date};for(const r of [...p.sourceRefs??[],...(p.events??[]).flatMap(e=>e.sourceRefs??[])])check(r,m,true)}return true;
}
function sameRaw(a,b){const original=x=>{const p=json(x);delete p.mutationToken;delete p.mutation_token;return p};return provenanceHash(original(a))===provenanceHash(original(b))}
function existingSuppressionBlocks(db,m,b){
 const events=b.events.filter(e=>e.monthly_id===m.id),ids=new Set(events.map(e=>e.id)),sourceKeys=new Set([...b.sources.filter(s=>ids.has(s.event_id)).map(s=>s.kind+':'+s.source_id),...refs(m.summary_sources).map(r=>r.kind+':'+r.id)]);
 for(const s of b.suggestions.filter(s=>s.monthly_id===m.id&&s.status==='pending')){const p=json(s.payload);for(const r of [...p.sourceRefs??[],...(p.events??[]).flatMap(e=>e.sourceRefs??[])])sourceKeys.add(r.kind+':'+r.id);for(const e of p.events??[])ids.add(e.id)}
 return db.prepare('SELECT * FROM monthly_memory_suppressions WHERE month=?').all(m.month).some(s=>s.scope==='month'||ids.has(s.event_id)||refs(s.source_refs,{revision:false}).some(r=>sourceKeys.has(r.kind+':'+r.id)));
}
function rebaseMappedRevisions(db,b,sourceMap={}){
 const hashes=new Map(),digest=p=>crypto.createHash('sha256').update(JSON.stringify(p)).digest('hex');
 for(const [kind,mapping]of Object.entries(sourceMap))for(const [originalId,targetId]of Object.entries(mapping)){if(originalId===targetId)continue;const key=kind+':'+targetId;if(hashes.has(key))throw Error('MONTHLY_SOURCE_MAPPING_REQUIRED');const p=monthlySourceProjection(db,kind,targetId);if(p)hashes.set(key,{original:digest({...p,id:originalId}),target:digest(p)})}
 const rebase=r=>{const h=hashes.get(r.kind+':'+r.id);return h&&r.revision===h.original?{...r,revision:h.target}:r};
 const update=value=>{const before=json(value),after=before.map(rebase);return before.some((r,i)=>r!==after[i])?JSON.stringify(after):value};
 for(const m of b.memories)m.summary_sources=update(m.summary_sources);
 const active=new Set(b.events.filter(e=>e.status==='active').map(e=>e.id));for(const s of b.sources)if(active.has(s.event_id))s.revision=rebase({kind:s.kind,id:s.source_id,revision:s.revision}).revision;
 for(const s of b.suggestions)if(s.status==='pending'){const p=json(s.payload);let changed=false;for(const e of p.events??[]){const before=JSON.stringify(e.sourceRefs),after=update(before);if(before!==after){e.sourceRefs=json(after);changed=true}}if(p.sourceRefs){const before=JSON.stringify(p.sourceRefs),after=update(before);if(before!==after){p.sourceRefs=json(after);changed=true}}if(changed)s.payload=JSON.stringify(p)}
}
export function importMonthlyMemories(db,source,options={}){return db.transaction(()=>{
 const b=convertMonthlyMemories(source,options),newMonths=new Set(),blockedMonths=new Set();let imported=0;
 for(const m of b.memories){const old=db.prepare('SELECT * FROM monthly_memories WHERE id=? OR month=?').all(m.id,m.month);if(old.length){if(old.length!==1||old[0].id!==m.id||!sameRaw(old[0].source_json,m.source_json))throw Error('MONTHLY_IMPORT_COLLISION');blockedMonths.add(m.month);continue}if(existingSuppressionBlocks(db,m,b)){blockedMonths.add(m.month);continue}newMonths.add(m.id)}
 const selected={memories:b.memories.filter(m=>newMonths.has(m.id)),events:b.events.filter(e=>newMonths.has(e.monthly_id)),sources:[],suggestions:b.suggestions.filter(s=>newMonths.has(s.monthly_id)),suppressions:b.suppressions.filter(s=>!blockedMonths.has(s.month))};selected.sources=b.sources.filter(s=>selected.events.some(e=>e.id===s.event_id));
 rebaseMappedRevisions(db,selected,options.sourceMap);
 validateMonthlySources(db,selected);
 for(const [k,table]of Object.entries(monthlyTables)){const cols=monthlyColumns[k].split(' ');for(const r of selected[k]){const old=db.prepare('SELECT * FROM '+table+' WHERE id=?').get(r.id);if(old){if(!sameRaw(old.source_json,r.source_json))throw Error('MONTHLY_IMPORT_COLLISION');continue}db.prepare('INSERT INTO '+table+' ('+cols.join(',')+') VALUES ('+cols.map(()=>'?').join(',')+')').run(...cols.map(c=>r[c]));imported++}}
 return {imported,total:Object.values(b).reduce((n,r)=>n+r.length,0),skippedMonths:blockedMonths.size};
 }).immediate()}
