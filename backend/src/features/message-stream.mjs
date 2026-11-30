import {fail} from '../auth/authorize.mjs';
import {notificationId, notificationTypes} from './notifications-contract.mjs';

const pageSize = 16;
const pollMs = 1500;
const heartbeatMs = 10_000;
const maxStreams = 16;
const active = new Map();
const cursorPattern = /^([a-f0-9]{32})\.(0|[1-9][0-9]{0,15})$/;

export function messageReadState(db, ctx, input) {
 if (!['peng','ping'].includes(ctx.role)) fail(403,'FORBIDDEN');
 const refs = input?.refs;
 if (!input || Object.keys(input).length!==1 || !Array.isArray(refs) || refs.length>32 || refs.some(ref=>
  !ref || Object.keys(ref).length!==2 || !notificationId(ref.id) || !Number.isSafeInteger(ref.revision) || ref.revision<1)) {
  fail(400,'INVALID_MESSAGE_REFS');
 }
 if (!refs.length) return {cleared:[],unread:db.prepare(`SELECT id,revision,type FROM notifications
  WHERE recipient_role=? AND read_at IS NULL ORDER BY created_at DESC,id DESC LIMIT 32`).all(ctx.role)
  .filter(item=>notificationTypes.includes(item.type)&&notificationId(item.id)).map(({id,revision})=>({id,revision})).reverse()};
 const lookup = db.prepare('SELECT revision,read_at FROM notifications WHERE recipient_role=? AND id=?');
 return {cleared:refs.filter(ref=>{
  const current=lookup.get(ctx.role,ref.id);
  return !current || current.revision>=ref.revision && current.read_at!==null;
 })};
}

export function messagePage(db, role, cursor) {
 const head = db.prepare('SELECT stream_id, sequence FROM message_stream_heads WHERE recipient_role = ?').get(role);
 if (!head) fail(503, 'MESSAGE_STREAM_UNAVAILABLE');
 const match = cursor === null ? null : cursorPattern.exec(cursor);
 const after = match ? Number(match[2]) : null;
 if (cursor !== null && (!match || !Number.isSafeInteger(after))) fail(400, 'INVALID_CURSOR');
 const headId = head.stream_id + '.' + head.sequence;
 if (!match || match[1] !== head.stream_id || after > head.sequence)
  return {id:headId, event:'cursor', data:{}};
 if (after === head.sequence) return null;

 const rows = db.prepare(`
  SELECT e.sequence, n.id, n.revision, n.type, n.read_at, n.actor_role, n.recipient_role
  FROM message_stream_entries e JOIN notifications n ON n.id = e.notification_id
  WHERE e.recipient_role = ? AND e.sequence > ?
  ORDER BY e.sequence LIMIT ?
 `).all(role, after, pageSize + 1);
 const more = rows.length > pageSize;
 const page = rows.slice(0, pageSize);
 const items = page.filter(n => n.recipient_role === role && n.actor_role !== role && n.read_at === null &&
  notificationId(n.id) && notificationTypes.includes(n.type) && Number.isSafeInteger(n.revision) && n.revision > 0)
  .map(n => ({id:n.id, revision:n.revision}));
 const id = more ? head.stream_id + '.' + page.at(-1).sequence : headId;
 return {id, event:'messages', data:{items, more}};
}

export function serveMessageStream({db, ctx, req, res, url, recheck}) {
 if (req.method !== 'GET') fail(405, 'METHOD_NOT_ALLOWED');
 const once = url.search === '?once=1';
 if (url.search && !once) fail(400, 'INVALID_QUERY');
 if (!['peng','ping'].includes(ctx.role)) fail(403, 'FORBIDDEN');
 let cursor = req.headers['last-event-id'] ?? null;
 const first = messagePage(db, ctx.role, cursor);
 const headers = {
  'content-type':'text/event-stream; charset=utf-8',
  'cache-control':'private, no-store, no-transform',
  'x-accel-buffering':'no',
  'x-content-type-options':'nosniff',
 };
 const frame = page => 'id: ' + page.id + '\nevent: ' + page.event + '\ndata: ' + JSON.stringify(page.data) + '\n\n';
 if (once) {
  let page = first;
  const frames = [];
  while (page && frames.length < 8) {
   const more = page.data.more === true;
   if (more && frames.length === 7) page.data.more = false;
   frames.push(frame(page));
   page = more && frames.length < 8 ? messagePage(db,ctx.role,page.id) : null;
  }
  res.writeHead(200,headers).end(frames.join(''));
  return;
 }
 const previous = active.get(ctx.deviceId);
 if (!previous && active.size >= maxStreams) fail(429, 'MESSAGE_STREAM_LIMIT');
 previous?.();

 let timer;
 let lastWrite = Date.now();
 const close = () => res.destroy();
 const cleanup = () => {
  clearInterval(timer);
  if (active.get(ctx.deviceId) === close) active.delete(ctx.deviceId);
 };
 active.set(ctx.deviceId, close);
 res.once('close', cleanup);
 res.writeHead(200, headers);
 const write = frame => {
  lastWrite = Date.now();
  // Terminate on backpressure before queuing any additional frames. The next
  // connection resumes at the cursor the client actually received.
  if (!res.write(frame)) close();
 };
 const emit = page => {
  write(frame(page));
  cursor = page.id;
 };
 if (first) emit(first);
 else write(': connected\n\n');

 if (res.destroyed) return;
 timer = setInterval(() => {
  try {
   const fresh = recheck();
   if (['role','deviceId','sessionId','sessionGeneration','datasetEpoch','authGeneration'].some(key => fresh[key] !== ctx[key])) {
    res.end();
    return;
   }
   const page = messagePage(db, fresh.role, cursor);
   if (page) emit(page);
   else if (Date.now() - lastWrite >= heartbeatMs) write(': heartbeat\n\n');
  } catch {
   res.end();
  }
 }, pollMs);
 timer.unref();
}
