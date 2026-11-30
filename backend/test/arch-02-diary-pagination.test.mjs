import assert from 'node:assert/strict';
import test from 'node:test';
import {contractHttp, fixtureNow} from './support/arch-01-http.mjs';

const list = '/api/v3/entries';
const days = '/api/v3/entry-days';
const v2 = '/api/v2/entries';

function seed(db, entries) {
  db.transaction(() => {
    const insert = db.prepare('INSERT INTO entity_versions VALUES (?,?,?,?,?)');
    for (const {id} of entries) insert.run('couple-lab', 'entry', id, 1, fixtureNow);
    db.prepare('UPDATE diary SET payload=?,version=version+1 WHERE id=?').run(JSON.stringify({entries}), 'couple-lab');
  })();
}

function row(id, fields = {}) {
  return {id, owner_role: 'peng', date: '2024-02-29', time: null, text: '合成日记', ...fields};
}

async function get(request, path, options) {
  const reply = await request('GET', path, options);
  assert.equal(reply.status, 200, JSON.stringify(reply.body));
  return reply;
}

test('v3 returns filtered cards, stable continuation, and a conditional month result', async t => {
  const {db, request} = contractHttp(t);
  const empty = await get(request, list);
  assert.deepEqual(empty.body.entries, []);
  assert.equal(empty.body.nextCursor, null);
  seed(db, [
    row('old', {date: '2024-02-28'}), row('late', {time: '20:01', favorite: true}),
    row('earlier', {time: '09:23', owner_role: 'ping', favorite: true}),
    row('legacy', {date: '2024-02-30', assetId: 'legacy-asset'}),
    row('sample', {date: '2024-02-27', sample: true}),
  ]);
  const query = '?date=2024-02-29&favorite=1&limit=1';
  const first = await get(request, list + query);
  assert.deepEqual(first.body.entries.map(e => e.id), ['late']);
  assert.ok(first.body.nextCursor);
  const conditional = await request('GET', list + query, {headers: {'if-none-match': first.headers.etag}});
  assert.equal(conditional.status, 304);
  assert.equal(conditional.bytes.length, 0);
  const next = list + query + '&cursor=' + first.body.nextCursor;
  const second = await get(request, next);
  assert.equal(second.body.snapshot, first.body.snapshot);
  assert.deepEqual(second.body.entries.map(e => e.id), ['earlier']);
  assert.equal(second.body.nextCursor, null);
  assert.deepEqual((await get(request, next)).body, second.body);
  assert.equal((await request('GET', next, {device: 'device-b'})).body.code, 'INVALID_CURSOR');
  assert.equal((await request('GET', next.replace('favorite=1&', ''))).body.code, 'INVALID_CURSOR');
  assert.equal((await request('GET', next + 'a')).body.code, 'INVALID_CURSOR');
  assert.equal((await request('GET', list + '?limit=49')).body.code, 'INVALID_QUERY');
  const anchored = await get(request, list + '?from=2024-02-29&to=2024-02-29&author=ping&anchorId=earlier');
  assert.deepEqual(anchored.body.entries.map(e => e.id), ['earlier']);
  assert.equal((await request('GET', list + '?favorite=1&anchorId=old')).status, 404);
  const undated = await get(request, list + '?undated=1');
  assert.deepEqual(undated.body.entries.map(e => [e.id, e.date, e.assetId]), [['legacy', null, 'legacy-asset']]);
  assert.deepEqual((await get(request, days + '?month=2024-02')).body.days,
    [{date: '2024-02-28', count: 1}, {date: '2024-02-29', count: 2}]);
  const range = await get(request, days + '?from=2024-02-29&to=2024-03-02');
  assert.deepEqual(range.body.days, [{date: '2024-02-29', count: 2}]);
  assert.equal(range.body.undatedCount, 1);
  assert.equal((await request('GET', days + '?from=2024-02-30&to=2024-03-02')).body.code, 'INVALID_QUERY');
  assert.equal((await request('GET', days + '?from=2024-02-29&to=2025-03-02')).body.code, 'INVALID_QUERY');
  const legacy = await get(request, v2 + '?limit=1');
  assert.deepEqual(Object.keys(legacy.body), ['entries']);
  assert.equal(legacy.body.entries.length, 5);
  assert.equal(legacy.body.entries.find(e => e.id === 'legacy').date, '2024-02-30');
});

test('expired cursors are stale and a first-page revalidation renews the token', async t => {
  let now = fixtureNow;
  const {db, request} = contractHttp(t, {now: () => now});
  seed(db, [row('a'), row('b')]);
  const path = list + '?limit=1';
  const first = await get(request, path);
  assert.notEqual((await get(request, path, {device: 'device-c'})).headers.etag, first.headers.etag);
  now += 30 * 60_000;
  const expired = await request('GET', path + '&cursor=' + first.body.nextCursor);
  assert.deepEqual([expired.status, expired.body.code], [409, 'CURSOR_STALE']);
  const renewed = await get(request, path, {headers: {'if-none-match': first.headers.etag}});
  assert.equal(renewed.body.snapshot, first.body.snapshot);
  assert.notEqual(renewed.body.nextCursor, first.body.nextCursor);
  assert.equal((await get(request, path + '&cursor=' + renewed.body.nextCursor)).body.entries[0].id, 'b');
});

test('UTF-8 wire limits preserve a row deferred to the next page and reject an oversized single row', async t => {
  const {db, request} = contractHttp(t);
  seed(db, [row('a', {mood: '界'.repeat(45000)}), row('b', {mood: '界'.repeat(45000)}),
    row('c', {mood: '界'.repeat(90000)})]);
  const first = await get(request, list);
  assert.ok(first.bytes.length <= 262144);
  assert.deepEqual(first.body.entries.map(e => e.id), ['a']);
  const second = await get(request, list + '?cursor=' + first.body.nextCursor);
  assert.deepEqual(second.body.entries.map(e => e.id), ['b']);
  const oversized = await request('GET', list + '?cursor=' + second.body.nextCursor);
  assert.deepEqual([oversized.status, oversized.body.code], [413, 'ENTRY_PAGE_ITEM_TOO_LARGE']);
});

test('v3 authentication, entry writes, month-local ETags and historical visibility', async t => {
  const {db, request} = contractHttp(t);
  assert.equal((await request('GET', list, {device: null})).status, 401);
  const requestBody = (operationId, expectedRevision, payload) => ({
    operationId, deviceId: 'device-a', datasetEpoch: 'epoch', expectedRevision, payload,
  });
  const submit = (id, suffix, date, revision, orderRevision) => request('PUT', v2 + '/' + id, {
    body: {apiVersion: 2, ...requestBody(id + suffix, revision, {
      entryId: id, date, time: null, text: '合成正文 ' + suffix, why: '', mood: null, moodOptionId: null,
      stickerId: null, favorite: false, memorial: false, photos: [], expectedOrderRevision: orderRevision,
    })},
  });
  assert.equal((await submit('one', '-create', '2024-02-29', null, 0)).status, 200);
  assert.equal((await submit('two', '-create', '2024-02-28', null, 0)).status, 200);
  const first = await get(request, list + '?limit=1');
  const cursor = () => list + '?limit=1&cursor=' + first.body.nextCursor;
  const march = await get(request, days + '?month=2024-03');
  assert.equal((await submit('third', '-create', '2024-02-27', null, 0)).status, 200);
  assert.equal((await request('GET', cursor())).body.code, 'CURSOR_STALE');
  const beforeEdit = await get(request, list + '?limit=1');
  assert.equal((await submit('one', '-edit', '2024-02-29', 1, 1)).status, 200);
  const stale = await request('GET', list + '?limit=1&cursor=' + beforeEdit.body.nextCursor, {
    headers: {'if-none-match': beforeEdit.headers.etag},
  });
  assert.equal(stale.status, 409);
  assert.equal(stale.body.code, 'CURSOR_STALE');
  assert.equal((await request('GET', days + '?month=2024-03', {headers: {'if-none-match': march.headers.etag}})).status, 304);
  assert.equal((await submit('one', '-move', '2024-03-01', 2, 2)).status, 200);
  const moved = await get(request, days + '?month=2024-03');
  assert.notEqual(moved.headers.etag, march.headers.etag);
  assert.deepEqual(moved.body.days, [{date: '2024-03-01', count: 1}]);
  const path = '/api/v1/entries/one';
  assert.equal((await request('DELETE', path, {body: requestBody('trash-one', 3, {entryId: 'one'})})).status, 200);
  assert.deepEqual((await get(request, days + '?month=2024-03')).body.days, []);
  const hist = list + '/one/history';
  const history = await get(request, hist + '?limit=1');
  assert.deepEqual(history.body.history.map(r => [r.fromRevision, r.toRevision, r.deleted]), [[1, 2, false]]);
  const historyPath = hist + '?limit=1&cursor=' + history.body.nextCursor;
  const prepare = db.prepare.bind(db);
  const prepared = [];
  db.prepare = sql => { prepared.push(sql); return prepare(sql); };
  const historyNext = await get(request, historyPath);
  assert.deepEqual(historyNext.body.history.map(r => r.toRevision), [3]);
  const historySql = prepared.find(sql => sql.startsWith('SELECT * FROM diary_v3_history WHERE'));
  const historyPlan = prepare('EXPLAIN QUERY PLAN ' + historySql).all(2, history.body.history[0].historyId, 2);
  assert.ok(historyPlan.some(step => /SEARCH diary_v3_history USING PRIMARY KEY/.test(step.detail)));
  db.prepare = prepare;
  const {historyId} = history.body.history[0];
  assert.equal((await request('GET', hist, {device: 'device-c'})).status, 403);
  assert.equal((await get(request, hist + '/' + historyId)).body.snapshot.entry.text, '合成正文 -create');
  assert.equal((await request('GET', list + '/two/history/' + historyId)).status, 404);
  assert.equal((await request('POST', path + '/restore', {body: requestBody('restore-one', 4, {entryId: 'one'})})).status, 200);
  assert.equal((await request('GET', hist + '?limit=1&cursor=' + history.body.nextCursor)).body.code, 'CURSOR_STALE');
  assert.deepEqual((await get(request, days + '?month=2024-03')).body.days, [{date: '2024-03-01', count: 1}]);
  const beforeFavorite = await get(request, list + '?limit=1');
  const setFavorite = (favorite, revision) => request('PATCH', v2 + '/one/favorite', {body: {
    apiVersion: 2, ...requestBody('favorite-' + revision, revision, {entryId: 'one', favorite, expectedOrderRevision: revision}),
  }});
  assert.equal((await setFavorite(true, 5)).status, 200);
  assert.deepEqual((await get(request, list + '?favorite=1')).body.entries.map(e => e.id), ['one']);
  assert.equal((await request('GET', list + '?limit=1&cursor=' + beforeFavorite.body.nextCursor)).body.code, 'CURSOR_STALE');
  assert.equal((await setFavorite(false, 6)).status, 200);
  assert.deepEqual((await get(request, list + '?favorite=1')).body.entries, []);
});

test('v3 traverses 5,000 entries within row and UTF-8 byte budgets', async t => {
  const {db, request} = contractHttp(t);
  const photos = Array.from({length: 9}, (_, i) => ({attachmentId: 'attachment-' + i, assetId: 'asset-' + i, sortOrder: i}));
  const entries = Array.from({length: 5000}, (_, i) => row('row-' + String(i).padStart(4, '0'), {
    date: '2024-' + String(i % 12 + 1).padStart(2, '0') + '-' + String(i % 28 + 1).padStart(2, '0'),
    time: i % 2 === 0 ? '12:00' : null, owner_role: i % 2 === 0 ? 'peng' : 'ping',
    text: '中文🍀日本語 café'.repeat(115) + ' 末尾' + i, legacyOrder: i % 3,
    photos: photos.slice(0, i % 10), favorite: i % 5 === 0,
  }));
  seed(db, entries);
  const expected = entries.toSorted((a,b) => b.date.localeCompare(a.date) ||
    (b.time ?? '').localeCompare(a.time ?? '') || a.legacyOrder - b.legacyOrder || a.id.localeCompare(b.id));
  const read = [], latencies = [], pageSizes = [];
  let nextCursor, maxBytes = 0;
  do {
    const before = performance.now();
    const reply = await get(request, list + '?limit=48' + (nextCursor ? '&cursor=' + nextCursor : ''));
    latencies.push(performance.now() - before);
    maxBytes = Math.max(maxBytes, reply.bytes.length);
    assert.ok(reply.bytes.length <= 262144);
    assert.ok(reply.body.entries.length >= 1 && reply.body.entries.length <= 48);
    pageSizes.push(reply.body.entries.length);
    for (const card of reply.body.entries) {
      assert.ok(card.textTruncated && Buffer.byteLength(card.textPreview) <= 2048);
      assert.equal(card.textPreview.includes('\uFFFD'), false);
      assert.ok(card.photos.length <= 9);
      read.push(card.id);
    }
    nextCursor = reply.body.nextCursor;
    assert.ok(latencies.length < 500);
  } while (nextCursor);
  assert.equal(new Set(read).size, 5000);
  assert.deepEqual(read, expected.map(e => e.id));
  const favorites = await get(request, list + '?favorite=1&author=peng&q=' + encodeURIComponent('末尾4990'));
  assert.deepEqual(favorites.body.entries.map(e => e.id), ['row-4990']);
  const dayQuery = list + '?date=2024-02-02&limit=3';
  const day = await get(request, dayQuery);
  const prepared = [];
  const prepare = db.prepare.bind(db);
  db.prepare = sql => { prepared.push(sql); return prepare(sql); };
  await get(request, dayQuery + '&cursor=' + day.body.nextCursor);
  const dayPageSql = prepared.find(sql => sql.includes('ORDER BY day DESC,position DESC LIMIT ?'));
  assert.ok(dayPageSql);
  assert.equal(prepared.filter(sql => /entity_versions|SELECT payload FROM diary/.test(sql)).length, 0);
  const dayPlan = prepare('EXPLAIN QUERY PLAN ' + dayPageSql).all('2024-02-02', -1, 4).map(row => row.detail);
  assert.ok(dayPlan.some(step => /SEARCH.+diary_v3_by_day.+day=\? AND position</.test(step)), dayPlan.join('\n'));
  prepared.length = 0;
  await get(request, days + '?month=2024-02');
  const monthSql = prepared.find(sql => sql.includes('GROUP BY day'));
  const monthPlan = prepare('EXPLAIN QUERY PLAN ' + monthSql).all('2024-02-01', '2024-02-31').map(row => row.detail);
  assert.ok(monthPlan.some(step => /SEARCH.+COVERING INDEX diary_v3_by_real_day/.test(step)), monthPlan.join('\n'));
  db.prepare = prepare;
  const warm = latencies.slice(1).sort((a,b) => a-b);
  t.diagnostic(JSON.stringify({rows: read.length, pages: pageSizes.length,
    fullPages: pageSizes.filter(size => size === 48).length, lastPage: pageSizes.at(-1), maxBytes, coldMs: latencies[0],
    warmMedianMs: warm[Math.floor(warm.length / 2)], warmP95Ms: warm[Math.floor(warm.length * .95)], dayPlan, monthPlan}));
});

test('v3 history pages stay bounded with 1,536 full revisions', async t => {
  const {db, request} = contractHttp(t);
  const entry = row('long-history');
  const revisions = 1536;
  const text = '合成历史📖 한국어 résumé '.repeat(120);
  seed(db, [entry]);
  db.transaction(() => {
    db.prepare("UPDATE entity_versions SET revision=? WHERE entity_id=?").run(revisions + 1, entry.id);
    const insert = db.prepare('INSERT INTO entity_history VALUES (?,?,?,?,?,?,?,?,?,?)');
    for (let i = 1; i <= revisions; i++) {
      insert.run('history-' + i, 'couple-lab', 'entry', entry.id, i, i + 1, 'peng', 'operation-' + i,
        fixtureNow, JSON.stringify({entry: {...entry, text: text + i}, links: [], deleted: false}));
    }
  })();
  const path = list + '/' + entry.id + '/history';
  let cursor, count = 0, pages = 0, maxBytes = 0;
  do {
    const reply = await get(request, path + '?limit=48' + (cursor ? '&cursor=' + cursor : ''));
    assert.equal(reply.body.history.length, 48);
    assert.ok(reply.bytes.length <= 262144);
    maxBytes = Math.max(maxBytes, reply.bytes.length);
    for (const item of reply.body.history) {
      assert.equal(item.historyId, 'history-' + ++count);
      assert.equal(item.toRevision, count + 1);
      assert.equal(Object.hasOwn(item, 'snapshot'), false);
    }
    cursor = reply.body.nextCursor;
    assert.ok(++pages <= revisions / 48);
  } while (cursor);
  assert.equal(count, revisions);
  const detail = await get(request, path + '/history-' + revisions);
  assert.equal(detail.body.snapshot.entry.text, text + revisions);
  t.diagnostic(JSON.stringify({historyRows: count, pages, maxBytes, selectedSnapshotBytes: detail.bytes.length}));
});
