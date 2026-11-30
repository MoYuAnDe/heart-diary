import assert from 'node:assert/strict';
import test from 'node:test';
import {startBusiness, publication, sha} from './support/business-lab.mjs';
import {command, put, query} from './support/entry-v2.mjs';

test('ARCH-03 startup and diary HTTP compatibility transcript', async t => {
  assert.equal(publication.schemaVersion, 19);
  const lab = await startBusiness({managed: true});
  try {
    assert.match(lab.baseUrl, /^http:\/\/127\.0\.0\.1:\d+$/);
    const owner = await lab.login(), partner = await lab.login('ping');
    // A fixed synthetic read session makes the v3 snapshot and an unsliced
    // page's ETag comparable across independent server processes.
    const probe = {deviceId: 'arch03-read-probe', token: 'e'.repeat(64)};
    query('INSERT INTO devices VALUES (?,?,?,?,?)', [probe.deviceId, 'peng', 'synthetic', 'active', 0]);
    query('INSERT INTO device_sessions VALUES (?,?,?,?,?,?,?,?,?)', [
      'arch03-read-session', 'peng', probe.deviceId, sha(Buffer.from(probe.token)), 1,
      publication.datasetEpoch, publication.authGeneration, null, Date.now() + 60000,
    ]);
    const a = 'arch03-entry-a', b = 'arch03-entry-b', day = '2026-11-11';
    const make = (id, time) => ({entryId: id, date: day, time, text: '合成正文 ' + id, favorite: false});
    const createA = command(owner, make(a, '14:00'), null, 'arch03-create-a');
    const createB = command(partner, make(b, '13:30'), null, 'arch03-create-b');
    assert.equal((await put(lab, owner, createA)).status, 200);
    assert.equal((await put(lab, partner, createB)).status, 200);
    const v2 = '/api/v2/entries', v3 = '/api/v3/entries';
    const dayQuery = v3 + '?date=' + day;
    const before = await lab.request('GET', dayQuery + '&limit=1', undefined, probe);
    assert.equal(before.status, 200);
    assert.deepEqual(before.data.entries.map(row => row.id), [a]);
    const nextPath = dayQuery + '&limit=1&cursor=' + encodeURIComponent(before.data.nextCursor);
    const next = await lab.request('GET', nextPath, undefined, probe);
    assert.deepEqual(next.data.entries.map(row => row.id), [b]);
    assert.equal(next.data.nextCursor, null);
    assert.equal((await lab.request('GET', nextPath, undefined, partner)).data.code, 'INVALID_CURSOR');
    const edit = command(owner, {...createA.payload, text: '更新后的合成正文', expectedOrderRevision: 1}, 1, 'arch03-edit-a');
    assert.equal((await put(lab, owner, edit)).status, 200);
    const stale = await lab.request('GET', nextPath, undefined, probe);
    assert.equal(stale.status, 409);
    assert.equal(stale.data.code, 'CURSOR_STALE');

    const transcript = [];
    for (const path of [v2, v2 + '/' + a, dayQuery, '/api/v3/entry-days?month=2026-11']) {
      const response = await lab.raw('GET', path, undefined, probe);
      assert.equal(response.status, 200);
      const bytes = Buffer.from(await response.arrayBuffer());
      const hash = sha(bytes);
      const etag = response.headers.get('etag');
      assert.equal(etag, '"' + hash + '"');
      const conditional = await lab.raw('GET', path, undefined, probe, {'if-none-match': etag});
      assert.equal(conditional.status, 304);
      assert.equal((await conditional.arrayBuffer()).byteLength, 0);
      transcript.push({path, status: response.status, etag, responseSha256: hash, conditional: conditional.status});
    }
    const history = await lab.request('GET', '/api/v1/entries/' + a + '/history', undefined, probe);
    const index = await lab.request('GET', v3 + '/' + a + '/history', undefined, probe);
    assert.equal(history.status, 200);
    assert.equal(index.status, 200);
    assert.equal(index.data.history.length, 1);
    const {historyId} = index.data.history[0];
    const snapshot = await lab.request('GET', v3 + '/' + a + '/history/' + historyId, undefined, probe);
    assert.equal(snapshot.status, 200);
    assert.deepEqual(snapshot.data, history.data.history[0]);
    const {historyId: generatedId, ...historyContent} = snapshot.data;
    assert.ok(generatedId);
    const denied = await lab.request('GET', v3 + '/' + a + '/history', undefined, partner);
    assert.equal(denied.status, 403);
    assert.equal(denied.data.code, 'FORBIDDEN');
    const observed = {transcript, historyContent, pages: [a, b],
      stale: [stale.status, stale.data.code], historyDenied: [denied.status, denied.data.code]};
    t.diagnostic('ARCH03_PARITY ' + Buffer.from(JSON.stringify(observed)).toString('base64url'));
  } finally {
    await lab.stop();
  }
});
