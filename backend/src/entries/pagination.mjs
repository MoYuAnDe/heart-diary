import {createHash, createHmac, randomBytes, timingSafeEqual} from 'node:crypto';
import {authorize, fail, idValid} from '../auth/authorize.mjs';
import {realDate} from '../features/couple-contract.mjs';
import {publicHistorySnapshot} from '../history/snapshot.mjs';
import {sendReadableJsonBytes} from '../read-validator.mjs';
import {diaryCityEntryCount} from './location.mjs';

const maxPageBytes = 262144;
const maxPreviewBytes = 2048;
const cursorWindow = 15 * 60 * 1000;
const signingKey = randomBytes(32);
const viewVersion = 'diary-v3.1';
const digest = value => createHash('sha256').update(JSON.stringify(value)).digest('hex');
const mac = value => createHmac('sha256', signingKey).update(value).digest();
const scope = ctx => digest([ctx.role, ctx.deviceId]);
const snapshotFor = (ctx, type, version) => digest([
  viewVersion, type, ctx.datasetEpoch, ctx.authGeneration, scope(ctx), version,
]);
const validDay = value => realDate(value) && !value.startsWith('0000-');
const validTime = value => typeof value === 'string' && /^([01][0-9]|2[0-3]):[0-5][0-9]$/.test(value);
const authors = ['peng', 'ping', 'unknown'];
const dayMs = 24 * 60 * 60 * 1000;

function queryParams(params, allowed) {
  const query = Object.create(null);
  for (const [key, value] of params) {
    if (!allowed.includes(key) || Object.hasOwn(query, key)) fail(400, 'INVALID_QUERY');
    query[key] = value;
  }
  return query;
}

function pageLimit(raw) {
  if (raw === undefined) return 24;
  if (!/^(?:[1-9]|[1-3][0-9]|4[0-8])$/.test(raw)) fail(400, 'INVALID_QUERY');
  return Number(raw);
}

function entryQuery(params) {
  const {date, from, to, undated, favorite, author, q, limit, cursor, anchorId} = queryParams(params,
    ['date', 'from', 'to', 'undated', 'favorite', 'author', 'q', 'limit', 'cursor', 'anchorId']);
  if ([date, from, to].some(value => value !== undefined && !validDay(value)) ||
      (date !== undefined || undated !== undefined) && (from !== undefined || to !== undefined) ||
      from && to && from > to || undated !== undefined && (undated !== '1' || date !== undefined) ||
      favorite !== undefined && favorite !== '1' || author !== undefined && !authors.includes(author) ||
      q?.length > 200 || anchorId !== undefined && (!idValid(anchorId) || cursor !== undefined)) {
    fail(400, 'INVALID_QUERY');
  }
  return {day: undated ? '' : date ?? null, from: from ?? null, to: to ?? null, favorite: favorite === '1',
    author: author ?? null, search: q?.trim() ? q : null, limit: pageLimit(limit), cursor, anchorId};
}

function calendarRange(params) {
  const {month, from, to} = queryParams(params, ['month', 'from', 'to']);
  if (month !== undefined) {
    if (from !== undefined || to !== undefined || !validDay(month + '-01')) fail(400, 'INVALID_QUERY');
    return [month + '-01', month + '-31'];
  }
  if (!validDay(from) || !validDay(to) || from > to || Date.parse(to) - Date.parse(from) >= 366 * dayMs) {
    fail(400, 'INVALID_QUERY');
  }
  return [from, to];
}

function readCursor(cursor, ctx, snapshot, binding, now) {
  if (cursor === undefined) return {boundary: null, expiresAt: (Math.floor(now / cursorWindow) + 2) * cursorWindow};
  if (cursor.length > 2048 || !/^[A-Za-z0-9_-]+\.[A-Za-z0-9_-]{43}$/.test(cursor)) fail(400, 'INVALID_CURSOR');
  const [encoded, signed] = cursor.split('.');
  const signature = Buffer.from(signed, 'base64url');
  if (signature.toString('base64url') !== signed || !timingSafeEqual(mac(encoded), signature)) fail(400, 'INVALID_CURSOR');
  const [owner, savedSnapshot, savedBinding, expiresAt, boundary] = JSON.parse(Buffer.from(encoded, 'base64url'));
  if (owner !== scope(ctx) || savedBinding !== binding) fail(400, 'INVALID_CURSOR');
  if (savedSnapshot !== snapshot || expiresAt <= now) fail(409, 'CURSOR_STALE');
  return {boundary, expiresAt};
}

function cursorWriter(ctx, snapshot, binding, expiresAt) {
  const owner = scope(ctx);
  return boundary => {
    const encoded = Buffer.from(JSON.stringify([owner, snapshot, binding, expiresAt, boundary])).toString('base64url');
    return encoded + '.' + mac(encoded).toString('base64url');
  };
}

// The first omitted row (by count or UTF-8 budget) remains reachable from the last emitted key.
function boundedPage(snapshot, name, rows, limit, encode, next, boundary) {
  const prefix = `{"snapshot":"${snapshot}","${name}":[`;
  const suffix = '],"nextCursor":';
  let bytes = Buffer.byteLength(prefix + suffix) + 1;
  const items = [];
  let cursor = 'null';
  for (const row of rows.slice(0, limit)) {
    const item = encode(row);
    const newBytes = bytes + Buffer.byteLength(item) + (items.length ? 1 : 0);
    const more = items.length + 1 < rows.length;
    const nextCursor = more ? JSON.stringify(next(boundary(row))) : 'null';
    if (newBytes + Buffer.byteLength(nextCursor) > maxPageBytes) {
      if (!items.length) fail(413, 'ENTRY_PAGE_ITEM_TOO_LARGE');
      break;
    }
    items.push(item);
    bytes = newBytes;
    cursor = nextCursor;
  }
  return prefix + items.join(',') + suffix + cursor + '}';
}

const text = value => typeof value === 'string' ? value : '';
const nullableText = value => typeof value === 'string' ? value : null;
const nullableId = value => idValid(value) ? value : null;
const flag = value => value === true || typeof value === 'string' && value.toLowerCase() === 'true';

function entryCard(entry, day, time, revision) {
  const role = entry.owner_role ?? entry.authorRole ?? (entry.author === 0 ? 'peng' : entry.author === 1 ? 'ping' : null);
  const body = Buffer.from(text(entry.text));
  let end = Math.min(body.length, maxPreviewBytes);
  while (end < body.length && (body[end] & 0xc0) === 0x80) end--;
  const photos = [];
  const attachmentIds = new Set();
  for (const photo of Array.isArray(entry.photos) ? entry.photos.slice(0, 9) : []) {
    if (!idValid(photo?.attachmentId) || !idValid(photo.assetId) || photo.attachmentId === photo.assetId ||
        attachmentIds.has(photo.attachmentId)) continue;
    attachmentIds.add(photo.attachmentId);
    photos.push({attachmentId: photo.attachmentId, assetId: photo.assetId, sortOrder: photos.length});
  }
  return {
    id: entry.id, revision, orderRevision: Number.isSafeInteger(entry.orderRevision) && entry.orderRevision >= 0 ? entry.orderRevision : 0,
    date: day || null, time, authorRole: authors.includes(role) ? role : 'unknown',
    textPreview: body.toString('utf8', 0, end), textTruncated: end < body.length,
    mood: nullableText(entry.mood), moodOptionId: nullableId(entry.moodOptionId), stickerId: nullableId(entry.stickerId),
    favorite: flag(entry.favorite), memorial: flag(entry.memorial), photos,
    ...(entry.location ? {location:entry.location} : {}),
    ...(!photos.length && idValid(entry.assetId) ? {assetId: entry.assetId} : {}),
  };
}

const ready = new WeakSet();
function prepareIndex(db) {
  if (ready.has(db)) return;
  // Both the source text (for substring search) and its previews stay in process memory.
  db.exec('PRAGMA temp_store=MEMORY');
  db.transaction(() => db.exec(`CREATE TEMP TABLE diary_v3_index_version(epoch TEXT, version INTEGER);
    CREATE TEMP TABLE diary_v3_entries(
      position INTEGER PRIMARY KEY, id TEXT NOT NULL UNIQUE, owner TEXT, day TEXT NOT NULL,
      author TEXT NOT NULL, favorite INTEGER NOT NULL, real INTEGER NOT NULL, body TEXT NOT NULL, card TEXT NOT NULL
    );
    CREATE INDEX diary_v3_by_day ON diary_v3_entries(day DESC, position DESC);
    CREATE INDEX diary_v3_by_author ON diary_v3_entries(author, day DESC, position DESC);
    CREATE INDEX diary_v3_by_favorite ON diary_v3_entries(favorite, day DESC, position DESC);
    CREATE INDEX diary_v3_by_real_day ON diary_v3_entries(real, day);
    CREATE TEMP TABLE diary_v3_history_version(epoch TEXT, id TEXT, revision INTEGER);
    CREATE TEMP TABLE diary_v3_history(
      toRevision INTEGER NOT NULL, historyId TEXT NOT NULL, fromRevision INTEGER,
      actorRole TEXT NOT NULL, deleted INTEGER NOT NULL, PRIMARY KEY(toRevision, historyId)
    ) WITHOUT ROWID;`))();
  ready.add(db);
}

function refreshEntries(db, epoch, version) {
  const cached = db.prepare('SELECT epoch,version FROM diary_v3_index_version').get();
  if (cached?.epoch === epoch && cached.version === version) return;
  const {payload} = db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get();
  const entries = JSON.parse(payload).entries.map(entry => ({
    entry, day: validDay(entry.date) ? entry.date : '', time: validTime(entry.time) ? entry.time : null,
  }));
  entries.sort((a,b) => b.day.localeCompare(a.day) || (b.day ? text(b.time).localeCompare(text(a.time)) : 0) ||
    text(b.entry.date).localeCompare(text(a.entry.date)) || text(b.entry.time).localeCompare(text(a.entry.time)) ||
    (a.entry.legacyOrder ?? 0) - (b.entry.legacyOrder ?? 0) || a.entry.id.localeCompare(b.entry.id));
  const revisions = new Map(db.prepare("SELECT entity_id,revision FROM entity_versions WHERE couple_id='couple-lab' AND entity_type='entry'")
    .all().map(row => [row.entity_id, row.revision]));
  db.exec('DELETE FROM diary_v3_entries; DELETE FROM diary_v3_index_version');
  const insert = db.prepare('INSERT INTO diary_v3_entries VALUES (?,?,?,?,?,?,?,?,?)');
  entries.forEach(({entry, day, time}, index) => {
    const revision = revisions.get(entry.id);
    if (!Number.isSafeInteger(revision) || revision < 1) throw Error('ENTRY_VERSION_MISSING');
    const card = entryCard(entry, day, time, revision);
    insert.run(-index, entry.id, nullableText(entry.owner_role), day, card.authorRole, Number(card.favorite),
      Number(!flag(entry.sample)), text(entry.text), JSON.stringify(card));
  });
  db.prepare('INSERT INTO diary_v3_index_version VALUES (?,?)').run(epoch, version);
}

const diaryVersion = db => db.prepare("SELECT version FROM diary WHERE id='couple-lab'").get().version;

function entryFilter({day, from, to, author, favorite, search}) {
  const clauses = [], args = [];
  const add = (sql, value) => {clauses.push(sql); args.push(value);};
  if (day !== null) add('day=?', day);
  if (from) add('day>=?', from);
  if (to) {clauses.push("day<>''"); add('day<=?', to);}
  if (author) add('author=?', author);
  if (favorite) clauses.push('favorite=1');
  if (search) add('instr(body,?)>0', search);
  return {clauses, args};
}

function entryPage(db, ctx, query, now) {
  const version = diaryVersion(db);
  const {day, from, to, favorite, author, search, limit, cursor, anchorId, city} = query;
  const binding = digest(['entries', day, from, to, favorite, author, search, limit, ...(city?[city]:[])]);
  const snapshot = snapshotFor(ctx, 'entries', [version, binding]);
  const {boundary, expiresAt} = readCursor(cursor, ctx, snapshot, binding, now);
  refreshEntries(db, ctx.datasetEpoch, version);
  const {clauses, args} = entryFilter(query);
  if(city){
    clauses.push('id IN (SELECT entry_id FROM diary_entry_cities WHERE city_code=?)');
    args.push(city);
  }
  if (anchorId !== undefined) {
    const anchor = db.prepare('SELECT day,position FROM diary_v3_entries WHERE ' + [...clauses, 'id=?'].join(' AND ')).get(...args, anchorId);
    if (!anchor) fail(404, 'NOT_FOUND');
    clauses.push('(day,position)<=(?,?)'); args.push(anchor.day, anchor.position);
  }
  if (boundary) {
    if (day !== null) {clauses.push('position<?'); args.push(boundary[1]);}
    else {clauses.push('(day,position)<(?,?)'); args.push(...boundary.slice(0, 2));}
  }
  const where = clauses.length ? ' WHERE ' + clauses.join(' AND ') : '';
  const rows = db.prepare('SELECT id,day,position,card FROM diary_v3_entries' + where + ' ORDER BY day DESC,position DESC LIMIT ?')
    .all(...args, limit + 1);
  return boundedPage(snapshot, 'entries', rows, limit, row => row.card,
    cursorWriter(ctx, snapshot, binding, expiresAt), row => [row.day, row.position, row.id]);
}

export function diaryCityPage(db,ctx,city,params,now) {
  const {cursor}=queryParams(params,['cursor']);
  prepareIndex(db);
  return db.transaction(()=>{
    const page=JSON.parse(entryPage(db,ctx,{...entryQuery(new URLSearchParams()),cursor,city},now));
    return {...page,entryCount:diaryCityEntryCount(db,city)};
  })();
}

function entryDays(db, ctx, range) {
  refreshEntries(db, ctx.datasetEpoch, diaryVersion(db));
  const days = db.prepare('SELECT day AS date,count(*) AS count FROM diary_v3_entries WHERE real=1 AND day BETWEEN ? AND ? GROUP BY day ORDER BY day')
    .all(...range);
  const undatedCount = db.prepare("SELECT count(*) AS count FROM diary_v3_entries WHERE real=1 AND day=''").get().count;
  const snapshot = snapshotFor(ctx, 'days', [range, days, undatedCount]);
  return JSON.stringify({snapshot, days, undatedCount});
}

function historyVersion(db, ctx, id) {
  refreshEntries(db, ctx.datasetEpoch, diaryVersion(db));
  const owner = db.prepare('SELECT owner FROM diary_v3_entries WHERE id=?').get(id)?.owner ?? db.prepare(`SELECT owner_role
    FROM tombstones WHERE couple_id='couple-lab' AND entity_type IN ('entry','entry_purge') AND entity_id=? AND restored_revision IS NULL`)
    .get(id)?.owner_role;
  if (!owner) fail(404, 'NOT_FOUND');
  authorize(ctx, owner);
  const entity = db.prepare(`SELECT entity_type,revision FROM entity_versions
    WHERE couple_id='couple-lab' AND entity_type IN ('entry','entry_purge') AND entity_id=?`).get(id);
  if (!entity) fail(404, 'NOT_FOUND');
  return entity;
}

function refreshHistory(db, epoch, id, revision) {
  const cached = db.prepare('SELECT epoch,id,revision FROM diary_v3_history_version').get();
  if (cached?.epoch === epoch && cached.id === id && cached.revision === revision) return;
  db.exec('DELETE FROM diary_v3_history; DELETE FROM diary_v3_history_version');
  db.prepare(`INSERT INTO diary_v3_history
    SELECT to_revision,history_id,from_revision,actor_role,COALESCE(json_type(snapshot_json,'$.deleted')='true',0)
    FROM entity_history WHERE couple_id='couple-lab' AND entity_type='entry' AND entity_id=?`).run(id);
  db.prepare('INSERT INTO diary_v3_history_version VALUES (?,?,?)').run(epoch, id, revision);
}

function historyPage(db, ctx, id, params, now) {
  const {cursor, limit: raw} = queryParams(params, ['limit', 'cursor']);
  const limit = pageLimit(raw);
  const {revision, entity_type: type} = historyVersion(db, ctx, id);
  const binding = digest(['history', id, limit]);
  const snapshot = snapshotFor(ctx, 'history', [id, type, revision, binding]);
  const {boundary, expiresAt} = readCursor(cursor, ctx, snapshot, binding, now);
  if (type === 'entry_purge') fail(409, 'ENTRY_PURGED');
  refreshHistory(db, ctx.datasetEpoch, id, revision);
  const rows = db.prepare('SELECT * FROM diary_v3_history' + (boundary ? ' WHERE (toRevision,historyId)>(?,?)' : '') +
    ' ORDER BY toRevision,historyId LIMIT ?').all(...(boundary ?? []), limit + 1);
  return boundedPage(snapshot, 'history', rows, limit, row => JSON.stringify({...row, deleted: row.deleted === 1}),
    cursorWriter(ctx, snapshot, binding, expiresAt), row => [row.toRevision, row.historyId]);
}

function historyDetail(db, ctx, id, historyId, params) {
  queryParams(params, []);
  if (historyVersion(db, ctx, id).entity_type === 'entry_purge') fail(409, 'ENTRY_PURGED');
  const row = db.prepare(`SELECT * FROM entity_history
    WHERE history_id=? AND couple_id='couple-lab' AND entity_type='entry' AND entity_id=?`).get(historyId, id);
  if (!row) fail(404, 'NOT_FOUND');
  const snapshot = publicHistorySnapshot(row.snapshot_json);
  return JSON.stringify({historyId: row.history_id, fromRevision: row.from_revision, toRevision: row.to_revision,
    actorRole: row.actor_role, snapshot: {...snapshot, deleted: snapshot.deleted === true}});
}

export function serveDiaryPagination(db, ctx, req, res, url, now) {
  const path = url.pathname;
  const history = /^\/api\/v3\/entries\/([A-Za-z0-9_-]{1,80})\/history(?:\/([A-Za-z0-9_-]{1,80}))?$/.exec(path);
  if (path !== '/api/v3/entries' && path !== '/api/v3/entry-days' && !history) return false;
  if (req.method !== 'GET') fail(405, 'METHOD_NOT_ALLOWED');
  prepareIndex(db);
  const params = url.searchParams;
  const body = db.transaction(() => {
    if (history?.[2]) return historyDetail(db, ctx, history[1], history[2], params);
    if (history) return historyPage(db, ctx, history[1], params, now);
    if (path === '/api/v3/entry-days') return entryDays(db, ctx, calendarRange(params));
    return entryPage(db, ctx, entryQuery(params), now);
  })();
  sendReadableJsonBytes(req, res, body);
  return true;
}
