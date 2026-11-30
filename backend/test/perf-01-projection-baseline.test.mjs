import assert from 'node:assert/strict';
import test from 'node:test';
import { setImmediate } from 'node:timers/promises';
import { contractHttp } from './support/arch-01-http.mjs';
import { entryWrite, listPath, observeProjection, seedProjection } from './support/perf-01-projection.mjs';

for (const size of [500, 1200, 5000]) {
  test(`PERF-01 baseline v3 initial, warm and after a real command (${size} entries)`, async t => {
    const { db, request } = contractHttp(t, { schemaVersion: 17 });
    seedProjection(db, size);
    let reading = false;
    const builds = observeProjection(db, { active: () => reading });
    async function read(headers) {
      const started = performance.now();
      const immediate = setImmediate().then(() => performance.now() - started);
      reading = true;
      let result;
      try { result = await request('GET', listPath, { headers }); }
      finally { reading = false; }
      const requestMs = performance.now() - started;
      return { result, requestMs, immediateMs: await immediate };
    }

    const cold = await read();
    assert.equal(cold.result.status, 200);
    assert.equal(cold.result.body.entries.length, 48);
    assert.equal(builds.length, 1);
    const warm = await read({ 'if-none-match': cold.result.headers.etag });
    assert.equal(warm.result.status, 304);
    assert.equal(warm.result.bytes.length, 0);
    assert.equal(builds.length, 1);
    const create = await request('PUT', '/api/v2/entries/projection-write', {
      body: entryWrite('projection-write', 'projection-baseline-create', null, 0),
    });
    assert.equal(create.status, 200, JSON.stringify(create.body));
    assert.equal(builds.length, 1);
    const after = await read({ 'if-none-match': cold.result.headers.etag });
    assert.equal(after.result.status, 200);
    assert.notEqual(after.result.headers.etag, cold.result.headers.etag);
    assert.equal(builds.length, 2);
    assert.equal(builds[1].version, builds[0].version + 1);
    const { version: sqlite } = db.prepare('SELECT sqlite_version() AS version').get();
    const summarize = ({ result, requestMs, immediateMs }) => ({
      status: result.status, bytes: result.bytes.length, requestMs, immediateMs,
    });
    t.diagnostic(JSON.stringify({ size, node: process.version, sqlite,
      cold: summarize(cold), warm: summarize(warm), after: summarize(after), builds }));
  });
}
