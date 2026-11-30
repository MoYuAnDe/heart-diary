import {randomUUID} from 'node:crypto';
import {fail, idValid} from '../auth/authorize.mjs';
import {openMedia} from '../media/read.mjs';
import {cursorBinding,cursorFor,cursorValues,recordedMillis} from './paging.mjs';

const fixedRoles = ['peng','ping','admin'];
const eventPattern = /^[A-Za-z0-9_.-]{1,80}$/;
const results = ['success','failure'];
const dayMs = 86_400_000;
const summaryKeys = ['state','role','revision','bindingGeneration','deviceId','previousDeviceId',
  'targetRole','revokedSessionCount','restoredFrom','versionId','deleted','purged','lockResetGeneration'];

const limitedText = (value,max) => typeof value === 'string' ? value.replace(/[\x00-\x1f\x7f]/g,' ').slice(0,max) : null;
const knownRole = value => fixedRoles.includes(value) ? value : null;
const safeId = value => idValid(value) ? value : null;
const businessId = value => typeof value === 'string' && value.length > 0 && value.length <= 200 &&
  !/[\x00-\x1f\x7f/\\]/u.test(value) ? value : null;
const safeEvent = value => typeof value === 'string' && eventPattern.test(value) ? value : null;
const iso = value => value == null ? null : new Date(value).toISOString();

export function adminRequestMeta(req) {
  return {requestId:randomUUID(),sourceIp:null,userAgent:limitedText(req.headers['user-agent'],256)};
}

function auditSummary(value) {
  if (!value || typeof value !== 'object') return null;
  return JSON.stringify(Object.fromEntries(summaryKeys.flatMap(key => {
    const field = value[key];
    if (field === null || typeof field === 'boolean' || Number.isSafeInteger(field)) return [[key,field]];
    return safeEvent(field) ? [[key,field]] : [];
  })));
}

export function recordAdminEvent(db, publication, meta, event, now) {
  if (publication.schemaVersion < 20) return;
  if (!safeEvent(event.eventType) || !results.includes(event.result)) throw Error('INVALID_ADMIN_AUDIT_EVENT');
  db.prepare(`INSERT INTO admin_audit_events
    (event_id,occurred_at,dataset_epoch,actor,owner,device_id,installation_id,event_type,result,reason_code,
     request_id,source_ip,user_agent,target_type,target_id,version_id,operation_id,reason,before_json,after_json)
    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)`).run(
    randomUUID(),now,publication.datasetEpoch,knownRole(event.actor),knownRole(event.owner),safeId(event.deviceId),
    safeId(event.installationId),event.eventType,event.result,safeEvent(event.reasonCode),safeId(meta?.requestId) ?? randomUUID(),
    null,limitedText(meta?.userAgent,256),safeEvent(event.targetType),businessId(event.targetId),safeId(event.versionId),
    safeId(event.operationId),limitedText(event.reason,500),auditSummary(event.before),auditSummary(event.after),
  );
}

export function recordBusinessEvent(db, ctx, event, now) {
  if (!ctx.adminAudit) return;
  const {publication,meta} = ctx.adminAudit;
  recordAdminEvent(db,publication,meta,{actor:ctx.role,deviceId:ctx.deviceId,result:'success',...event},now);
}

function dateBound(value) {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) fail(400,'INVALID_QUERY');
  const date = Date.parse(value+'T00:00:00Z');
  if (!Number.isFinite(date) || new Date(date).toISOString().slice(0,10) !== value) fail(400,'INVALID_QUERY');
  return Date.parse(value+'T00:00:00+08:00');
}

function pageNumber(params,key,minimum,maximum,fallback) {
  if (!params.has(key)) return fallback;
  const value = params.get(key);
  if (!/^(0|[1-9][0-9]{0,6})$/.test(value) || Number(value) < minimum || Number(value) > maximum) fail(400,'INVALID_QUERY');
  return Number(value);
}

function filters(params, keys, installationId) {
  for (const key of params.keys()) {
    if (!keys.includes(key) || params.getAll(key).length !== 1) fail(400,'INVALID_QUERY');
  }
  const limit = pageNumber(params,'limit',1,100,30);
  const offset = pageNumber(params,'offset',0,1_000_000,0);
  const values = [], clauses = [];
  const add = (sql,...args) => {clauses.push(sql);values.push(...args);};
  const from = params.has('from') ? dateBound(params.get('from')) : null;
  const to = params.has('to') ? dateBound(params.get('to')) : null;
  if (from !== null && to !== null && from > to) fail(400,'INVALID_QUERY');
  if (from !== null) add('occurred_at >= ?',from);
  if (to !== null) add('occurred_at < ?',to+dayMs);
  if (params.has('role')) {
    const role = knownRole(params.get('role'));
    if (!role) fail(400,'INVALID_QUERY');
    add('(owner=? OR actor=?)',role,role);
  }
  if (params.has('deviceId')) {
    const deviceId = safeId(params.get('deviceId'));
    if (!deviceId) fail(400,'INVALID_QUERY');
    add('device_id=?',deviceId);
  }
  if (params.has('eventType')) {
    const event = safeEvent(params.get('eventType'));
    if (!event) fail(400,'INVALID_QUERY');
    add('event_type=?',event);
  }
  if (params.has('result')) {
    const result = params.get('result');
    if (!results.includes(result)) fail(400,'INVALID_QUERY');
    add('result=?',result);
  }
  if (params.has('type')) {
    const type = safeEvent(params.get('type'));
    if (!type) fail(400,'INVALID_QUERY');
    add('target_type=?',type);
  }
  if (params.has('state')) {
    const state = params.get('state');
    if (!['deleted','restored','purged','historical'].includes(state)) fail(400,'INVALID_QUERY');
    add('state=?',state);
  }
  if (installationId) add('installation_id=?',installationId);
  return {where:clauses.length ? ' WHERE '+clauses.join(' AND ') : '',values,limit,offset};
}

function eventView(row) {
  return {eventId:row.event_id,serverTimestamp:iso(row.occurred_at),actor:row.actor,owner:row.owner,
    deviceId:row.device_id,installationId:row.installation_id,eventType:row.event_type,result:row.result,
    reasonCode:row.reason_code,requestId:row.request_id,sourceIp:row.source_ip,userAgent:row.user_agent,
    targetType:row.target_type,targetId:row.target_id,versionId:row.version_id,operationId:row.operation_id,
    reason:row.reason,before:row.before_json ? JSON.parse(row.before_json) : null,
    after:row.after_json ? JSON.parse(row.after_json) : null};
}

export function readAdminEvents(db, params, {installationId,eventTypes,actor} = {}) {
  let {where,values,limit,offset} = filters(params,['role','deviceId','from','to','eventType','result','limit','offset'],installationId);
  if (eventTypes?.length) {
    where += `${where?' AND ':' WHERE '}event_type IN (${eventTypes.map(() => '?').join(',')})`;
    values.push(...eventTypes);
  }
  if (actor) {
    where += `${where?' AND ':' WHERE '}actor=?`;
    values.push(actor);
  }
  const rows = db.prepare(`SELECT * FROM admin_audit_events${where} ORDER BY occurred_at DESC,seq DESC LIMIT ? OFFSET ?`)
    .all(...values,limit+1,offset);
  return {events:rows.slice(0,limit).map(eventView),hasMore:rows.length>limit};
}

const deletionSource = `WITH saved AS (
  SELECT event_id,occurred_at,actor,owner,device_id,request_id,event_type,target_type,target_id,operation_id,
    json_extract(after_json,'$.revision') AS revision,'audit' AS source
  FROM admin_audit_events
  WHERE result='success' AND event_type IN ('entry_deleted','entry_purged','entry_restored','admin_entry_restored',
    'comment_deleted','album_comment_deleted','album_deleted','small_note_deleted','daily_mood_deleted',
    'wish_deleted','event_deleted','question_answers_deleted','monthly_memory_deleted','monthly_memory_event_deleted')
), legacy AS (
  SELECT 'entry-delete:'||t.entity_id||':'||t.deleted_revision, t.deleted_at,t.actor_role,t.owner_role,NULL,NULL,
    'entry_deleted','entry',t.entity_id,NULL,t.deleted_revision,'tombstone'
  FROM tombstones t WHERE t.couple_id='couple-lab' AND t.entity_type IN ('entry','entry_purge')
    AND NOT EXISTS(SELECT 1 FROM saved s WHERE s.event_type='entry_deleted' AND s.target_id=t.entity_id AND s.revision=t.deleted_revision)
  UNION ALL
  SELECT 'entry-purge:'||v.entity_id||':'||v.revision,v.updated_at,NULL,t.owner_role,NULL,NULL,'entry_purged',
    'entry',v.entity_id,NULL,v.revision,'purge_marker'
  FROM entity_versions v LEFT JOIN tombstones t USING (couple_id,entity_type,entity_id)
  WHERE v.couple_id='couple-lab' AND v.entity_type='entry_purge'
    AND NOT EXISTS(SELECT 1 FROM saved s WHERE s.event_type='entry_purged' AND s.target_id=v.entity_id AND s.revision=v.revision)
  UNION ALL
  SELECT 'comment-delete:'||c.id||':'||c.revision,c.deleted_at,h.actor_role,json_extract(c.payload_json,'$.role'),NULL,NULL,
    'comment_deleted','entry_comment',c.id,h.operation_id,c.revision,'comment_marker'
  FROM entry_comments c LEFT JOIN entry_comment_history h ON h.comment_id=c.id AND h.to_revision=c.revision
  WHERE c.deleted_at IS NOT NULL AND NOT EXISTS(SELECT 1 FROM saved s WHERE s.event_type='comment_deleted' AND s.target_id=c.id AND s.revision=c.revision)
  UNION ALL
  SELECT 'album-delete:'||p.id||':'||p.revision,p.deleted_at,h.actor_role,json_extract(p.payload_json,'$.uploaderRole'),NULL,NULL,
    'album_deleted','album_photo',p.id,h.operation_id,p.revision,'album_marker'
  FROM album_photos p LEFT JOIN album_photo_history h ON h.album_id=p.id AND h.to_revision=p.revision
  WHERE p.deleted_at IS NOT NULL AND NOT EXISTS(SELECT 1 FROM saved s WHERE s.event_type='album_deleted' AND s.target_id=p.id AND s.revision=p.revision)
  UNION ALL
  SELECT 'album-comment-delete:'||c.id||':'||c.revision,c.deleted_at,NULL,c.author_role,NULL,NULL,
    'album_comment_deleted','album_comment',c.id,NULL,c.revision,'album_comment_marker'
  FROM album_comments c WHERE c.deleted_at IS NOT NULL
    AND NOT EXISTS(SELECT 1 FROM saved s WHERE s.event_type='album_comment_deleted' AND s.target_id=c.id AND s.revision=c.revision)
), combined AS (
  SELECT * FROM saved UNION ALL SELECT * FROM legacy
), states AS (
  SELECT c.*,t.restored_revision,${recordedMillis('c.occurred_at')} AS sort_at,
    COALESCE(c.revision,0) AS sort_revision,CASE
    WHEN c.event_type='entry_purged' OR t.entity_type='entry_purge' THEN 'purged'
    WHEN c.event_type IN ('entry_restored','admin_entry_restored') THEN 'restored'
    WHEN c.target_type='entry' AND (t.entity_id IS NULL OR t.deleted_revision<>c.revision) THEN 'historical'
    WHEN t.restored_revision IS NOT NULL THEN 'restored'
    WHEN c.target_type='entry_comment' AND NOT EXISTS(SELECT 1 FROM entry_comments x WHERE x.id=c.target_id) THEN 'historical'
    ELSE 'deleted' END AS state
  FROM combined c LEFT JOIN tombstones t ON c.target_type='entry' AND t.entity_id=c.target_id
    AND t.couple_id='couple-lab' AND t.entity_type IN ('entry','entry_purge')
)`;

function legacyReceipt(db,row) {
  if (row.source==='audit') return null;
  const kind = row.target_type==='album_photo' ? 'album-photo' : row.target_type;
  const method = row.event_type==='entry_purged' ? 'PURGE' : 'DELETE';
  const matches = db.prepare(`SELECT DISTINCT r.role,r.device_id,r.operation_id
    FROM change_log l JOIN operation_receipts r ON r.entity_type=l.entity_type AND r.entity_id=l.entity_id
      AND r.committed_revision=l.revision AND r.operation_id=l.operation_id AND r.committed_at=l.at
    WHERE l.entity_type=? AND l.entity_id=? AND l.revision=? AND l.at=? AND l.event_type=?
      AND (? IS NULL OR r.role=?) AND (? IS NULL OR l.operation_id=?) LIMIT 2`).all(
    kind,row.target_id,row.revision,row.occurred_at,method,row.actor,row.actor,row.operation_id,row.operation_id,
  );
  return matches.length===1 ? matches[0] : null;
}

function deletionView(db, row) {
  const receipt = legacyReceipt(db,row);
  const restore = row.restored_revision == null ? null : db.prepare(`SELECT changed_at,actor_role FROM entity_history
    WHERE couple_id='couple-lab' AND entity_type='entry' AND entity_id=? AND to_revision=? LIMIT 1`)
    .get(row.target_id,row.restored_revision);
  const recoverable = row.target_type==='entry' && row.state==='deleted' && !!db.prepare(`SELECT 1 FROM entity_history
    WHERE couple_id='couple-lab' AND entity_type='entry' AND entity_id=? AND to_revision=?
    AND json_extract(snapshot_json,'$.deleted') IS NOT 1`).get(row.target_id,row.revision);
  return {eventId:row.event_id,serverTimestamp:iso(row.sort_at||null),actor:row.actor??receipt?.role??null,owner:row.owner,
    deviceId:row.device_id??receipt?.device_id??null,requestId:row.request_id,eventType:row.event_type,targetType:row.target_type,
    targetId:row.target_id,operationId:row.operation_id??receipt?.operation_id??null,revision:row.revision,source:row.source,state:row.state,
    recoverable,restoredAt:iso(restore?.changed_at),restoredBy:restore?.actor_role ?? null};
}

function photoCommentSnapshot(db,row,summary=false) {
  if(row.target_type!=='album_comment'||!db.prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name='album_comment_delete_history'").get())return null;
  const content=summary?'substr(h.content,1,80) AS summary':'h.content,h.updated_at';
  return db.prepare(`SELECT h.history_id,h.from_revision,${content} FROM album_comment_delete_history h
    JOIN album_comments c ON c.id=h.comment_id AND c.deleted_at=h.deleted_at AND c.revision=h.from_revision+1
    WHERE h.comment_id=? AND h.from_revision+1=? AND h.deleted_at=? AND (? IS NULL OR h.operation_id=?)`)
    .get(row.target_id,row.revision,row.occurred_at,row.operation_id,row.operation_id)??null;
}

export function readAdminDeletions(db,params,{summaries=true}={}) {
  let {where,values,limit,offset} = filters(params,['role','from','to','type','state','limit','offset','cursor']);
  if(params.has('offset')&&params.has('cursor'))fail(400,'INVALID_QUERY');
  const binding=cursorBinding(['deletions',limit,...['role','from','to','type','state'].map(key=>params.get(key))]);
  const boundary=cursorValues(params.get('cursor'),binding,keys=>keys.length===4&&
    Number.isSafeInteger(keys[0])&&keys[0]>=0&&Number.isSafeInteger(keys[1])&&keys[1]>=0&&safeEvent(keys[2])&&businessId(keys[3]));
  if(boundary){
    where+=(where?' AND ':' WHERE ')+'(sort_at,sort_revision,target_type,event_id)<(?,?,?,?)';
    values.push(...boundary);
  }
  const rows = db.prepare(`${deletionSource} SELECT * FROM states${where}
    ORDER BY sort_at DESC,sort_revision DESC,target_type DESC,event_id DESC LIMIT ? OFFSET ?`)
    .all(...values,limit+1,offset);
  const page=rows.slice(0,limit),last=page.at(-1),hasMore=rows.length>limit;
  const events=page.map(row=>({...deletionView(db,row),...(summaries&&row.target_type==='album_comment'?
    {summary:photoCommentSnapshot(db,row,true)?.summary??null}:{})}));
  return {events,hasMore,historyGap:true,nextCursor:hasMore?
    cursorFor(binding,[last.sort_at,last.sort_revision,last.target_type,last.event_id]):null};
}

const photoCommentDeletionPath='/api/admin/v1/deletions/photo-comments/';

function availablePhotoPreview(db,photoId) {
  return db.prepare(`SELECT p.asset_id,v.variant FROM album_photos p
    JOIN media_assets a ON a.asset_id=p.asset_id AND a.state='verified' AND a.source_verified=1 AND a.source_sha256=a.sha256
    JOIN media_variants v ON v.asset_id=a.asset_id AND v.state='ready' AND v.variant IN ('thumb','preview')
    WHERE p.id=? AND p.deleted_at IS NULL AND EXISTS (
      SELECT 1 FROM media_links l WHERE l.couple_id='couple-lab' AND l.owner_type='album-photo' AND l.owner_id=p.id
        AND l.asset_id=p.asset_id AND l.deleted_at IS NULL)
    ORDER BY v.variant='thumb' DESC LIMIT 1`).get(photoId);
}

export function serveAdminDeletionDetails(context,admin) {
  const {db,publication,req,res,url,meta,mediaRoot,send,now}=context;
  if(!url.pathname.startsWith(photoCommentDeletionPath))return false;
  if(admin?.role!=='admin'||!admin.adminId)fail(403,'FORBIDDEN');
  if(req.method!=='GET')fail(405,'METHOD_NOT_ALLOWED');
  if(url.search)fail(400,'INVALID_QUERY');
  const [encoded,action,...rest]=url.pathname.slice(photoCommentDeletionPath.length).split('/');
  let eventId;
  try{eventId=decodeURIComponent(encoded);}catch{fail(404,'NOT_FOUND');}
  if(!businessId(eventId)||rest.length||(action!==undefined&&action!=='photo-preview'))fail(404,'NOT_FOUND');
  const row=db.prepare(`${deletionSource} SELECT * FROM states WHERE event_id=?
    AND target_type='album_comment' AND event_type='album_comment_deleted'`).get(eventId);
  if(!row)fail(404,'NOT_FOUND');
  const comment=db.prepare('SELECT photo_id,created_at FROM album_comments WHERE id=?').get(row.target_id);
  const preview=comment&&availablePhotoPreview(db,comment.photo_id);
  const snapshot=photoCommentSnapshot(db,row),event=deletionView(db,row);
  const auditRead=eventType=>recordAdminEvent(db,publication,meta,{eventType,actor:admin.adminId,owner:event.owner,
    targetType:event.targetType,targetId:event.targetId,versionId:snapshot?.history_id,operationId:event.operationId,result:'success'},now());
  if(action==='photo-preview'){
    if(!preview)fail(404,'NOT_FOUND');
    const response=openMedia(db,admin,mediaRoot,preview.asset_id,preview.variant,req.headers);
    auditRead('history.media');
    res.writeHead(response.status,{...response.headers,'cache-control':'no-store'});
    res.end(response.bytes);
    return true;
  }
  const reason=row.source==='audit'?db.prepare('SELECT reason,reason_code FROM admin_audit_events WHERE event_id=?').get(eventId):null;
  const createdAt=iso(comment?.created_at||null);
  auditRead('history.photo_comment_deletion');
  send(res,200,{event,reason:reason?.reason??null,reasonCode:reason?.reason_code??null,originalCreatedAt:createdAt,
    snapshot:snapshot?{versionId:snapshot.history_id,revision:snapshot.from_revision,content:snapshot.content,
      createdAt,updatedAt:iso(snapshot.updated_at||null)}:null,
    parentPhoto:comment?{id:comment.photo_id,previewUrl:preview?
      photoCommentDeletionPath+encodeURIComponent(eventId)+'/photo-preview':null}:null});
  return true;
}
