import {fail, idValid} from '../auth/authorize.mjs';
import {albumDateValid} from '../features/album-contract.mjs';
import {realDate} from '../features/couple-contract.mjs';
import {decodeSnapshot} from '../history/snapshot.mjs';
import {openMedia} from '../media/read.mjs';
import {recordAdminEvent} from './audit.mjs';
import {cursorBinding,cursorFor,cursorValues,recordedMillis} from './paging.mjs';

const historyPath = '/api/admin/v1/history';
const mediaVariants = ['original', 'preview', 'thumb'];
const couples = ['peng', 'ping'];
const recordStates = ['active', 'deleted', 'purged'];
const recordIdValid = id => typeof id === 'string' && id.length > 0 && id.length <= 200 &&
  !/[\\/\u0000-\u0020\u007f]/u.test(id) && !['.', '..'].includes(id);
const versionIdValid = id => id === 'current' || idValid(id);

const currentEntry = `SELECT j.value AS payload, json_extract(j.value,'$.id') AS id
  FROM diary d, json_each(d.payload,'$.entries') j WHERE d.id='couple-lab'`;
const deletedEntry = `SELECT t.entity_id AS id,t.owner_role,t.deleted_at,t.deleted_revision,t.entity_type,
    (SELECT COALESCE(json_extract(h.snapshot_json,'$.entry.date'),json_extract(h.snapshot_json,'$.date'))
     FROM entity_history h WHERE h.couple_id=t.couple_id AND h.entity_type='entry' AND h.entity_id=t.entity_id
       AND h.to_revision=t.deleted_revision LIMIT 1) AS record_date,
    (SELECT COALESCE(json_extract(h.snapshot_json,'$.entry.time'),json_extract(h.snapshot_json,'$.time'))
     FROM entity_history h WHERE h.couple_id=t.couple_id AND h.entity_type='entry' AND h.entity_id=t.entity_id
       AND h.to_revision=t.deleted_revision LIMIT 1) AS record_time
  FROM tombstones t WHERE t.couple_id='couple-lab' AND t.entity_type IN ('entry','entry_purge')
    AND t.restored_revision IS NULL`;
const payload = key => `json_extract(payload_json,'$.${key}')`;
const zonedStamp = stamp => `${stamp} GLOB '????-??-??T??:??*' AND
  (substr(${stamp},-1)='Z' OR substr(${stamp},-6,1) IN ('+','-'))`;
const dayOfStamp = stamp => `CASE WHEN ${zonedStamp(stamp)} THEN date(${stamp},'+8 hours')
  WHEN length(${stamp})=10 AND date(${stamp})=${stamp} THEN ${stamp} END`;
const timeOfStamp = stamp => `CASE WHEN ${zonedStamp(stamp)} THEN strftime('%H:%M:%f',${stamp},'+8 hours') END`;
const timeOnBusinessDay = (stamp,day) => `CASE WHEN ${dayOfStamp(stamp)}=${day} THEN ${timeOfStamp(stamp)} END`;
const millisStamp = millis => `NULLIF(${recordedMillis(millis)},0)/1000.0,'unixepoch','+8 hours'`;
const jsonRows = (type,table,owner,date,time='NULL',state=`CASE WHEN deleted_at IS NULL THEN 'active' ELSE 'deleted' END`) =>
  `SELECT '${type}',id,${owner},${date},${time},updated_at,revision,${state} FROM ${table}`;
const metadataQueries = Object.freeze({
  entry: `SELECT 'entry',e.id,json_extract(e.payload,'$.owner_role'),json_extract(e.payload,'$.date'),
      json_extract(e.payload,'$.time'),v.updated_at,v.revision,'active'
    FROM (${currentEntry}) e JOIN entity_versions v ON v.couple_id='couple-lab' AND v.entity_type='entry' AND v.entity_id=e.id
    UNION ALL SELECT 'entry',t.id,t.owner_role,t.record_date,t.record_time,v.updated_at,v.revision,
      CASE WHEN t.entity_type='entry_purge' THEN 'purged' ELSE 'deleted' END
    FROM (${deletedEntry}) t JOIN entity_versions v ON v.couple_id='couple-lab' AND v.entity_type=t.entity_type AND v.entity_id=t.id`,
  entry_comment: jsonRows('entry_comment','entry_comments',payload('role'),dayOfStamp(payload('createdAt')),timeOfStamp(payload('createdAt'))),
  small_note: jsonRows('small_note','small_notes',payload('role'),payload('date'),timeOnBusinessDay(payload('createdAt'),payload('date'))),
  daily_mood: jsonRows('daily_mood','daily_moods','role','date',timeOnBusinessDay(payload('createdAt'),'date')),
  question: `SELECT 'question',d.id,NULL,d.date,${timeOnBusinessDay('d.created_at','d.date')},MAX(COALESCE(unixepoch(d.created_at)*1000,0),
    COALESCE((SELECT MAX(unixepoch(updated_at)*1000) FROM question_answers WHERE assignment_id=d.id),0)),d.answers_revision,'active'
    FROM daily_question_assignments d`,
  album_photo: jsonRows('album_photo','album_photos',payload('uploaderRole'),payload('photoDate'),
    timeOnBusinessDay(payload('originalTakenAt'),payload('photoDate'))),
  album_comment: jsonRows('album_comment','album_comments','author_role',`date(${millisStamp('created_at')})`,
    `strftime('%H:%M:%f',${millisStamp('created_at')})`),
  wish: jsonRows('wish','wishes',payload('addedBy'),payload('done'),timeOnBusinessDay(payload('completedAt'),payload('done'))),
  suggestion: jsonRows('suggestion','suggestions',payload('authorRole'),dayOfStamp(payload('createdAt')),timeOfStamp(payload('createdAt')),`'active'`),
  event: jsonRows('event','events','NULL',payload('date')),
  monthly_memory: `SELECT 'monthly_memory',id,NULL,month,NULL,unixepoch(updated_at)*1000,revision,
    CASE WHEN status='deleted' THEN 'deleted' ELSE 'active' END FROM monthly_memories`,
});
const contentFields = Object.freeze({
  entry:['date','time','text','why','mood','moodOptionId','stickerId','favorite','memorial','orderRevision'],
  entry_comment:['entryId','role','content','stickerId','moodOptionId','createdAt','updatedAt'],
  small_note:['role','content','date','stickerId','createdAt','updatedAt','sequence'],
  daily_mood:['role','date','moodKey','emoji','createdAt','updatedAt','note'],
  album_photo:['uploaderRole','photoDate','datePrecision','caption','sortOrder','originalFilename','originalTakenAt','createdAt','updatedAt','hasOriginal'],
  wish:['text','addedBy','entry','done','completedByRole','completedAt'],
  suggestion:['authorRole','title','description','status','createdAt','updatedAt','completedAt','processingNote'],
  event:['title','date','endDate','annual','meeting'],
});
const businessTables = Object.freeze({entry_comment:'entry_comments',small_note:'small_notes',daily_mood:'daily_moods',
  album_photo:'album_photos',album_comment:'album_comments',wish:'wishes',suggestion:'suggestions',event:'events'});
const versionTables = Object.freeze({entry:['entity_history','entity_id'],entry_comment:['entry_comment_history','comment_id'],
  album_photo:['album_photo_history','album_id']});

const validType = type => typeof type === 'string' && Object.hasOwn(metadataQueries,type);
const knownAuthor = role => [...couples,'admin'].includes(role) ? role : null;
const timestamp = value => Number.isSafeInteger(value) && value > 0 ? value : null;
const scalar = value => value === null || ['number','string','boolean'].includes(typeof value);
function pick(content,fields) {
  return Object.fromEntries(fields.filter(field=>Object.hasOwn(content,field)&&scalar(content[field])).map(field=>[field,content[field]]));
}
function projectContent(type,source) {
  const content=pick(source,contentFields[type]);
  if(type==='album_photo'&&typeof content.originalFilename==='string') {
    content.originalFilename=content.originalFilename.split(/[\\/]/u).at(-1)||null;
  }
  if(type==='entry'&&Array.isArray(source.photos)) {
    content.photos=source.photos.filter(photo=>idValid(photo?.attachmentId)&&idValid(photo.assetId)&&Number.isSafeInteger(photo.sortOrder))
      .map(photo=>pick(photo,['attachmentId','assetId','sortOrder']));
  }
  return content;
}
function shapeRecord(row) {
  const {type,id,owner,record_date,record_time,updated_at,revision,state} = row;
  const author = knownAuthor(owner);
  return {type,id,owner:couples.includes(owner)?owner:null,author,recordDate:record_date,recordTime:record_time,
    updatedAt:timestamp(updated_at),revision,state};
}
function metadataSql(type) {
  return `WITH records(type,id,owner,raw_date,raw_time,updated_at,revision,state) AS (
    ${type ? metadataQueries[type] : Object.values(metadataQueries).join(' UNION ALL ')}
  ), normalized AS (
    SELECT *,CASE
      WHEN raw_date GLOB '[0-9][0-9][0-9][0-9]' AND raw_date<>'0000' THEN raw_date
      WHEN raw_date GLOB '[0-9][0-9][0-9][0-9]-[0-9][0-9]' AND substr(raw_date,1,4)<>'0000' AND date(raw_date||'-01')=raw_date||'-01' THEN raw_date
      WHEN raw_date GLOB '[0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]' AND date(raw_date)=raw_date THEN raw_date
      END AS record_date
    FROM records
  ), timed AS (
    SELECT *,CASE WHEN length(record_date)=10 AND raw_time<'24' AND (
      raw_time GLOB '[0-2][0-9]:[0-5][0-9]' OR
      raw_time GLOB '[0-2][0-9]:[0-5][0-9]:[0-5][0-9].[0-9][0-9][0-9]') THEN raw_time END AS record_time
    FROM normalized
  ), ordered AS (
    SELECT *,COALESCE(record_date,'') AS sort_date,
      COALESCE(CASE WHEN length(record_time)=5 THEN record_time||':00.000' ELSE record_time END,'') AS sort_time FROM timed
  ) SELECT * FROM ordered`;
}
function queryValues(params,allowed) {
  for(const key of params.keys())if(!allowed.includes(key)||params.getAll(key).length!==1)fail(400,'INVALID_QUERY');
  return Object.fromEntries(params);
}
function pageSize(value, fallback = 25) {
  if(value===undefined)return fallback;
  if(!/^[1-9]\d?$/.test(value)||Number(value)>50)fail(400,'INVALID_QUERY');
  return Number(value);
}
function listRecords(db,params) {
  const {type,role,from,to,id,state,limit,cursor} = queryValues(params,['type','role','from','to','id','state','limit','cursor']);
  if(type!==undefined&&!validType(type)||role!==undefined&&!couples.includes(role)||
    from!==undefined&&!realDate(from)||to!==undefined&&!realDate(to)||from&&to&&from>to||
    id!==undefined&&!recordIdValid(id)||state!==undefined&&!recordStates.includes(state))fail(400,'INVALID_QUERY');
  const size=pageSize(limit), binding=cursorBinding(['business-time',type,role,from,to,id,state,size]);
  const boundary=cursorValues(cursor,binding,([date,time,revision,kind,key,...extra])=>!extra.length&&
    (date===''||realDate(date)||albumDateValid(date,'month')||albumDateValid(date,'year'))&&
    (time===''||typeof time==='string'&&/^([01]\d|2[0-3]):[0-5]\d:[0-5]\d\.\d{3}$/.test(time))&&
    Number.isSafeInteger(revision)&&revision>=0&&validType(kind)&&recordIdValid(key));
  const conditions=[], args=[];
  const add=(value,sql)=>{if(value!==undefined){conditions.push(sql);args.push(value);}};
  add(role,`(owner=? OR type='question')`);
  add(from,"record_date IS NOT NULL AND record_date>=substr(?,1,length(record_date))");
  add(to,"record_date IS NOT NULL AND record_date<=substr(?,1,length(record_date))");
  add(id,'id=?');
  add(state,'state=?');
  if(boundary){conditions.push('(sort_date,sort_time,revision,type,id)<(?,?,?,?,?)');args.push(...boundary);}
  const sql=metadataSql(type)+(conditions.length?' WHERE '+conditions.join(' AND '):'')+
    ' ORDER BY sort_date DESC,sort_time DESC,revision DESC,type DESC,id DESC LIMIT ?';
  const rows=db.prepare(sql).all(...args,size+1), page=rows.slice(0,size), last=page.at(-1);
  return {items:page.map(shapeRecord),nextCursor:rows.length>size?cursorFor(binding,[last.sort_date,last.sort_time,last.revision,last.type,last.id]):null};
}

export function readAdminRecord(db,type,id) {
  if(!validType(type)||!recordIdValid(id))fail(404,'NOT_FOUND');
  const row=db.prepare(metadataSql(type)+' WHERE id=?').get(id);
  if(!row)fail(404,'NOT_FOUND');
  return shapeRecord(row);
}

function versionConfig(type) {
  if(!Object.hasOwn(versionTables,type))return null;
  const [table, idColumn]=versionTables[type];
  return {table,where:`${idColumn}=?${type==='entry'?" AND couple_id='couple-lab' AND entity_type='entry'":''}`};
}
function activeEntryApiVersion(db,record) {
  if(record.type!=='entry'||record.state!=='active')return null;
  return db.prepare(`SELECT json_extract(payload,'$.apiVersion') AS version FROM (${currentEntry}) WHERE id=?`).get(record.id)?.version??null;
}
function snapshotDeleted(record,row) {
  if(record.type!=='entry')return false;
  return row.snapshot_deleted===1 || (row.snapshot_json!==undefined&&decodeSnapshot(row.snapshot_json).deleted===true);
}
function versionMetadata(record,row,activeApiVersion,snapshotApiVersion) {
  const deleted=snapshotDeleted(record,row);
  const formatConflict=record.type==='entry'&&activeApiVersion===2&&snapshotApiVersion!==2&&!deleted;
  return {versionId:row.history_id,revision:row.from_revision,nextRevision:row.to_revision,actor:knownAuthor(row.actor_role),
    changedAt:timestamp(row.changed_at),operationId:row.operation_id,deleted,
    restorable:record.type==='entry'&&!!record.owner&&idValid(record.id)&&record.state==='active'&&!deleted&&!formatConflict,
    ...(formatConflict?{restoreBlockedReason:'HISTORY_FORMAT_CONFLICT'}:{})};
}
function listVersions(db,record,params,activeApiVersion) {
  const {versionLimit,versionCursor}=queryValues(params,['versionLimit','versionCursor']), size=pageSize(versionLimit);
  const binding=cursorBinding(['version-time',record.type,record.id,size]);
  const boundary=cursorValues(versionCursor,binding,values=>values.length===3&&Number.isSafeInteger(values[0])&&
    values[0]>=0&&Number.isSafeInteger(values[1])&&idValid(values[2]));
  const config=versionConfig(record.type);
  if(!config||record.state==='purged')return {versions:[],nextVersionCursor:null,historyAvailable:false};
  const {table,where}=config;
  const args=boundary?[record.id,...boundary,size+1]:[record.id,size+1];
  const entryFields=record.type==='entry'?`,COALESCE(json_type(snapshot_json,'$.deleted')='true',0) AS snapshot_deleted,
    COALESCE(json_extract(snapshot_json,'$.entry.apiVersion'),json_extract(snapshot_json,'$.apiVersion')) AS snapshot_api_version`:'';
  const rows=db.prepare(`SELECT history_id,from_revision,to_revision,actor_role,changed_at,operation_id,
    ${recordedMillis('changed_at')} AS sort_at${entryFields}
    FROM ${table} WHERE ${where}${boundary?' AND (sort_at,to_revision,history_id)<(?,?,?)':''}
    ORDER BY sort_at DESC,to_revision DESC,history_id DESC LIMIT ?`).all(...args);
  const page=rows.slice(0,size),last=page.at(-1);
  return {versions:page.map(row=>versionMetadata(record,row,activeApiVersion,row.snapshot_api_version)),
    nextVersionCursor:rows.length>size?cursorFor(binding,[last.sort_at,last.to_revision,last.history_id]):null,
    historyAvailable:rows.length>0||!!boundary&&!!db.prepare(`SELECT 1 FROM ${table} WHERE ${where} LIMIT 1`).get(record.id)};
}

function entryRestoreModes(db,record,activeApiVersion,historyAvailable) {
  if(record.type!=='entry'||!record.owner||!idValid(record.id)||!historyAvailable||record.state==='purged')return [];
  const query=`SELECT 1 FROM entity_history WHERE couple_id='couple-lab' AND entity_type='entry' AND entity_id=?
    AND json_type(snapshot_json,'$.deleted') IS NOT 'true'`;
  if(record.state==='deleted')return db.prepare(`${query} AND to_revision=?`).get(record.id,record.revision)?['trash']:[];
  const compatible=activeApiVersion===2?` AND COALESCE(json_extract(snapshot_json,'$.entry.apiVersion'),json_extract(snapshot_json,'$.apiVersion'))=2`:'';
  return db.prepare(query+compatible+' LIMIT 1').get(record.id)?['version']:[];
}

function historyRow(db,record,versionId) {
  const config=versionConfig(record.type);
  if(!config||record.state==='purged')fail(404,'NOT_FOUND');
  const row=db.prepare(`SELECT * FROM ${config.table} WHERE ${config.where} AND history_id=?`).get(record.id,versionId);
  if(!row)fail(404,'NOT_FOUND');
  return row;
}
function attachmentUrls(record,versionId,assetId) {
  const prefix=`${historyPath}/${record.type}/${encodeURIComponent(record.id)}/media/${assetId}`;
  const suffix=versionId==='current'?'':`?versionId=${encodeURIComponent(versionId)}`;
  return {assetId,variantUrls:Object.fromEntries(mediaVariants.map(variant=>[variant,`${prefix}/${variant}${suffix}`]))};
}
function attachmentList(db,record,versionId,content,assetIds) {
  if(idValid(content?.stickerId)) {
    const sticker=db.prepare("SELECT asset_id FROM stickers WHERE id=? AND state='ready'").get(content.stickerId);
    if(sticker)assetIds.push(sticker.asset_id);
  }
  return [...new Set(assetIds.filter(idValid))].map(assetId=>attachmentUrls(record,versionId,assetId));
}
function currentEntryLinks(db,id) {
  return db.prepare("SELECT asset_id FROM media_links WHERE couple_id='couple-lab' AND owner_type='entry' AND owner_id=? AND deleted_at IS NULL ORDER BY sort_order").all(id).map(row=>row.asset_id);
}
function readQuestion(db,id) {
  const day=db.prepare('SELECT id,date,question_snapshot,source,created_at FROM daily_question_assignments WHERE id=?').get(id);
  const rows=db.prepare('SELECT id,answer_index,text,revision,created_at,updated_at FROM question_answers WHERE assignment_id=? ORDER BY answer_index').all(id);
  return {date:day.date,question:day.question_snapshot,source:day.source,createdAt:day.created_at,answers:rows.map(row=>({
    id:row.id,role:couples[row.answer_index],text:row.text,revision:row.revision,createdAt:row.created_at,updatedAt:row.updated_at}))};
}
function readMonthly(db,id) {
  const month=db.prepare('SELECT month,cutoff_date,summary,review_summary,status,created_at,updated_at FROM monthly_memories WHERE id=?').get(id);
  const events=db.prepare('SELECT id,date_start AS dateStart,date_end AS dateEnd,date_precision AS datePrecision,title,body,origin,status,revision FROM monthly_memory_events WHERE monthly_id=? ORDER BY sort_order,id').all(id);
  return {month:month.month,cutoffDate:month.cutoff_date,summary:month.summary,reviewSummary:month.review_summary,
    status:month.status,createdAt:month.created_at,updatedAt:month.updated_at,events};
}
function currentVersion(db,record) {
  const {type,id,state,revision}=record;
  if(state==='purged'||type==='entry'&&state==='deleted')return null;
  let content,assetIds=[];
  if(type==='entry') {
    const entry=db.prepare(`SELECT payload FROM (${currentEntry}) WHERE id=?`).get(id);
    content=projectContent(type,JSON.parse(entry.payload));
    assetIds=currentEntryLinks(db,id);
  }else if(type==='question')content=readQuestion(db,id);
  else if(type==='monthly_memory')content=readMonthly(db,id);
  else {
    const row=db.prepare(`SELECT * FROM ${businessTables[type]} WHERE id=?`).get(id);
    if(type==='album_comment')content={photoId:row.photo_id,role:row.author_role,content:row.content,
      createdAt:timestamp(row.created_at),updatedAt:timestamp(row.updated_at)};
    else {
      content=projectContent(type,JSON.parse(row.payload_json));
      if(type==='album_photo')assetIds=[row.asset_id];
    }
  }
  return {versionId:'current',revision,content,attachments:attachmentList(db,record,'current',content,assetIds)};
}

export function readAdminVersion(db,record,versionId) {
  if(!versionIdValid(versionId))fail(400,'INVALID_VERSION');
  if(versionId==='current')return currentVersion(db,record);
  const row=historyRow(db,record,versionId);
  let content,assetIds=[],snapshotApiVersion;
  if(record.type==='entry') {
    const snapshot=decodeSnapshot(row.snapshot_json);
    snapshotApiVersion=snapshot.entry.apiVersion;
    content=projectContent(record.type,snapshot.entry);
    const indexed=new Set(db.prepare('SELECT asset_id FROM history_media WHERE history_id=?').all(versionId).map(item=>item.asset_id));
    assetIds=[...snapshot.links].sort((a,b)=>a.sort_order-b.sort_order).map(link=>link.asset_id).filter(assetId=>indexed.has(assetId));
  }else {
    const data=JSON.parse(row.snapshot_json);
    content=projectContent(record.type,data);
    if(record.type==='album_photo'&&idValid(data.assetId)&&db.prepare('SELECT 1 FROM album_photos WHERE id=? AND asset_id=?').get(record.id,data.assetId))assetIds=[data.assetId];
  }
  return {...versionMetadata(record,row,activeEntryApiVersion(db,record),snapshotApiVersion),content,
    attachments:attachmentList(db,record,versionId,content,assetIds)};
}

function diffVersions(from,to) {
  const left=from?.content??{},right=to?.content??{};
  const diffs=[...new Set([...Object.keys(left),...Object.keys(right)])].filter(key=>JSON.stringify(left[key])!==JSON.stringify(right[key]))
    .map(field=>({field,before:left[field]??null,after:right[field]??null}));
  const attachmentIds=version=>version?.attachments.map(({assetId})=>assetId)??[];
  const before=attachmentIds(from),after=attachmentIds(to);
  if(JSON.stringify(before)!==JSON.stringify(after))diffs.push({field:'attachments',before,after});
  return diffs;
}

function auditRead(context,admin,eventType,record,versionId) {
  recordAdminEvent(context.db,context.publication,context.meta,{eventType,actor:admin.adminId,owner:record.owner,
    targetType:record.type,targetId:record.id,versionId,result:'success'},context.now());
}

export function serveAdminHistory(context,admin) {
  const {db,req,res,url,mediaRoot,send}=context;
  if(url.pathname!==historyPath&&!url.pathname.startsWith(historyPath+'/'))return false;
  if(admin?.role!=='admin'||!admin.adminId)fail(403,'FORBIDDEN');
  if(req.method!=='GET')fail(405,'METHOD_NOT_ALLOWED');
  if(url.pathname===historyPath){send(res,200,listRecords(db,url.searchParams));return true;}
  let segments;
  try{segments=url.pathname.slice(historyPath.length+1).split('/').map(decodeURIComponent);}catch{fail(400,'INVALID_QUERY');}
  const [type,id,action,value,variant]=segments,record=readAdminRecord(db,type,id);
  if(segments.length===2) {
    const activeApiVersion=activeEntryApiVersion(db,record);
    const page=listVersions(db,record,url.searchParams,activeApiVersion),current=currentVersion(db,record);
    const restoreModes=entryRestoreModes(db,record,activeApiVersion,page.historyAvailable);
    auditRead(context,admin,'history.detail',record,'current');
    send(res,200,{record,current,...page,historyMessage:page.historyAvailable?null:'没有可用历史版本',restoreModes});
  }else if(action==='versions'&&segments.length===4) {
    queryValues(url.searchParams,[]);
    const version=readAdminVersion(db,record,value);
    if(!version)fail(404,'NOT_FOUND');
    auditRead(context,admin,'history.version',record,value);
    send(res,200,{record,version});
  }else if(action==='compare'&&segments.length===3) {
    const {from,to}=queryValues(url.searchParams,['from','to']);
    if(!versionIdValid(from)||!versionIdValid(to))fail(400,'INVALID_VERSION');
    const before=readAdminVersion(db,record,from),after=readAdminVersion(db,record,to);
    auditRead(context,admin,'history.version',record,from);
    if(to!==from)auditRead(context,admin,'history.version',record,to);
    send(res,200,{record,from:before,to:after,differences:diffVersions(before,after)});
  }else if(action==='media'&&segments.length===5&&idValid(value)&&mediaVariants.includes(variant)) {
    const {versionId='current'}=queryValues(url.searchParams,['versionId']);
    const version=readAdminVersion(db,record,versionId);
    if(!version?.attachments.some(attachment=>attachment.assetId===value))fail(404,'NOT_FOUND');
    const response=openMedia(db,admin,mediaRoot,value,variant,req.headers);
    auditRead(context,admin,'history.media',record,versionId);
    res.writeHead(response.status,{...response.headers,'cache-control':'no-store'});
    res.end(response.bytes);
  }else fail(404,'NOT_FOUND');
  return true;
}
