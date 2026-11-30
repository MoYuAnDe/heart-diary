import assert from 'node:assert/strict';
import { fork } from 'node:child_process';
import { EventEmitter, once } from 'node:events';
import { mkdtempSync, readdirSync, rmdirSync, unlinkSync } from 'node:fs';
import { Agent, request } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { performance } from 'node:perf_hooks';
import test from 'node:test';
import { entryWrite, listPath, projectionEntries } from './support/perf-01-projection.mjs';

const clock = () => performance.timeOrigin + performance.now();
const marksPath = '/api/v3/entry-days?month=2024-12';
const day = '2024-12-29';
const movedDay = '2024-12-30';
const anchor = 'perf-anchor';
const target = 'perf-mixed';
const historyPath = id => `/api/v3/entries/${id}/history`;
const tag = reply => ({'if-none-match': reply.headers.etag});

function launchWorker(databasePath, size, reopen) {
  const child = fork(new URL('./support/perf-01-projection-worker.mjs', import.meta.url),
    [databasePath, String(size), reopen ? 'reopen' : 'initialize'], {execArgv: ['--expose-gc']});
  const exited = once(child, 'exit');
  const agent = new Agent({keepAlive: true, maxSockets: 12});
  const events = new EventEmitter();
  const messages = new Map();
  let next = 0;
  let clockOffset;
  child.on('message', message => {
    const key = `${message.kind}:${message.id ?? ''}`;
    messages.set(key, message);
    events.emit(key);
  });
  async function take(kind, id = '') {
    const key = `${kind}:${id}`;
    if (!messages.has(key)) await once(events, key, {signal: AbortSignal.timeout(15000)});
    const message = messages.get(key);
    messages.delete(key);
    return message;
  }
  const ready = take('ready');
  return {
    ready,
    begin: id => take('build-start', id),
    async calibrateClock() {
      const bounds = [];
      for (let i = 0; i < 5; i++) {
        const id = `clock-${++next}`;
        const before = clock();
        child.send({kind: 'clock', id});
        const {at} = await take('clock', id);
        bounds.push({min: before - at, max: clock() - at});
      }
      clockOffset = bounds.sort((a,b) => (a.max-a.min)-(b.max-b.min))[0];
      return clockOffset;
    },
    async call(id, path, {method = 'GET', body, headers = {}} = {}) {
      const {port} = await ready;
      const sentAt = clock();
      const payload = body === undefined ? undefined : Buffer.from(JSON.stringify(body));
      const response = new Promise((resolve, reject) => {
        const req = request({hostname: '127.0.0.1', port, path, method, agent,
          signal: AbortSignal.timeout(15000), headers: {
            authorization: 'Bearer ' + 'a'.repeat(64), 'x-perf-01-id': id,
            ...(payload && {'content-type': 'application/json', 'content-length': payload.length}), ...headers,
          }}, res => {
          const ttfbMs = clock() - sentAt;
          const chunks = [];
          res.on('data', chunk => chunks.push(chunk));
          res.on('error', reject);
          res.on('end', () => {
            const bytes = Buffer.concat(chunks);
            try {resolve({status: res.statusCode, headers: res.headers, bytes,
              body: bytes.length ? JSON.parse(bytes) : undefined, sentAt, ttfbMs, totalMs: clock() - sentAt});}
            catch (error) {reject(error);}
          });
        });
        req.on('error', reject);
        req.end(payload);
      });
      const [reply, measured] = await Promise.all([response, take('request', id)]);
      return {...reply, trace: measured.trace, clockOffset};
    },
    async memory(gc = false) {
      const id = `memory-${++next}`;
      child.send({kind: 'sample', id, gc});
      return take('memory', id);
    },
    async stop() {
      agent.destroy();
      if (child.connected) child.send({kind: 'stop'});
      const timer = setTimeout(() => child.kill(), 5000);
      try {assert.deepEqual(await exited, [0, null]);}
      finally {clearTimeout(timer);}
    },
  };
}

function ordered(rows) {
  return [...rows.values()].sort((a,b) => b.date.localeCompare(a.date) ||
    (b.time ?? '').localeCompare(a.time ?? '') || a.legacyOrder - b.legacyOrder || a.id.localeCompare(b.id));
}

function checkPage(reply, rows, version) {
  assert.equal(reply.status, 200);
  assert.equal(reply.trace.readVersion, version);
  assert.deepEqual(reply.body.entries.map(row => ({id: row.id, revision: row.revision, date: row.date, favorite: row.favorite})),
    ordered(rows).slice(0,48).map(({id, revision, date, favorite}) => ({id, revision, date, favorite})));
}

function checkMarks(reply, rows, version) {
  assert.equal(reply.status, 200);
  assert.equal(reply.trace.readVersion, version);
  const counts = new Map();
  for (const row of rows.values()) {
    if (row.date.startsWith('2024-12')) counts.set(row.date, (counts.get(row.date) ?? 0) + 1);
  }
  assert.deepEqual(reply.body.days, [...counts].sort().map(([date, count]) => ({date, count})));
}

function metrics(replies) {
  return replies.map(({status, bytes, sentAt, trace, clockOffset, ttfbMs, totalMs}) => ({
    id: trace.id, path: trace.path, method: trace.method, status, bytes: bytes.length, sentAt,
    enteredAt: trace.enteredAt, beforeVersion: trace.entryVersion, readVersion: trace.readVersion,
    finalVersion: trace.finalVersion, builds: trace.builds, historyBuilds: trace.historyBuilds,
    handlerMs: trace.finishedAt - trace.enteredAt,
    dispatchToHandlerMs: trace.enteredAt + (clockOffset.min + clockOffset.max) / 2 - sentAt,
    immediateMs: trace.immediateMs, ttfbMs, totalMs,
  }));
}

for (const size of [500, 1200, 5000]) {
  test(`PERF-01 v3 concurrent loopback, mixed commands and reopen (${size})`, {timeout: 90000}, async t => {
    const directory = mkdtempSync(join(tmpdir(), 'hd-perf01-'));
    const databasePath = join(directory, 'fixture.sqlite');
    let worker = launchWorker(databasePath, size, false);
    const evidence = {size, databasePath, workers: [], phases: {}, setupWrites: [], mixed: [], memory: []};
    const rows = new Map(projectionEntries(size).map(entry => [entry.id, entry]));
    let version = 1;
    let order = 0;
    let anchorRevision = 0;
    let targetRevision = 0;
    const checkRebuild = (replies, expectedVersion) => {
      const builds = replies.flatMap(reply => reply.trace.builds);
      assert.equal(builds.filter(build => build.version === expectedVersion).length, 1);
      assert.ok(builds.every(build => build.epoch === 'epoch'));
    };

    async function burst(name, followers, leader = listPath) {
      const first = worker.call(`${name}-leader`, leader);
      await worker.begin(`${name}-leader`);
      return Promise.all([first, ...followers.map(({key, path, options}) => worker.call(`${name}-${key}`, path, options))]);
    }

    async function saveAnchor() {
      const revision = anchorRevision + 1;
      const after = {date: day, time: '22:00', text: `anchor revision ${revision}`};
      const reply = await worker.call(`anchor-${revision}`, `/api/v2/entries/${anchor}`, {
        method: 'PUT', body: entryWrite(anchor, `anchor-${revision}`, anchorRevision || null, anchorRevision, after),
      });
      assert.equal(reply.status, 200, JSON.stringify(reply.body));
      assert.equal(reply.body.result.revision, revision);
      assert.equal(reply.trace.finalVersion, ++version);
      evidence.setupWrites.push(...metrics([reply]));
      anchorRevision = revision;
      rows.set(anchor, {id: anchor, revision, favorite: false, legacyOrder: 3, ...after});
    }

    async function traverse(name) {
      let cursor;
      let pages = 0;
      const ids = [];
      do {
        const reply = await worker.call(`${name}-${pages}`, listPath + (cursor ? `&cursor=${cursor}` : ''));
        assert.equal(reply.status, 200);
        assert.equal(reply.trace.readVersion, version);
        assert.equal(reply.trace.builds.length, 0);
        ids.push(...reply.body.entries.map(row => row.id));
        cursor = reply.body.nextCursor;
        assert.ok(++pages <= Math.ceil(rows.size / 48));
      } while (cursor);
      assert.deepEqual(ids, ordered(rows).map(row => row.id));
      return {pages, rows: ids.length, unique: new Set(ids).size};
    }

    try {
      const initial = await worker.ready;
      assert.equal(initial.version, version);
      evidence.workers.push({...initial, clockOffset:await worker.calibrateClock()});
      const followers = [
        {key:'list-a', path:listPath}, {key:'list-b', path:listPath}, {key:'list-c', path:listPath},
        {key:'marks', path:marksPath}, {key:'couple', path:'/api/v2/couple'},
      ];
      const cold = await burst('cold', followers);
      checkRebuild(cold, version);
      for (const reply of cold.slice(0,4)) {
        checkPage(reply, rows, version);
        assert.deepEqual(reply.bytes, cold[0].bytes);
        assert.equal(reply.headers.etag, cold[0].headers.etag);
      }
      checkMarks(cold[4], rows, version);
      assert.equal(cold[5].status, 200);
      evidence.phases.cold = metrics(cold);
      evidence.memory.push(await worker.memory(true));

      const warm = [];
      for (let i = 0; i < 5; i++) {
        const reply = await worker.call(`warm-${i}`, listPath, {headers: tag(cold[0])});
        assert.equal(reply.status, 304);
        assert.equal(reply.bytes.length, 0);
        assert.equal(reply.trace.builds.length, 0);
        warm.push(reply);
      }
      evidence.phases.warm = metrics(warm);

      await saveAnchor();
      await saveAnchor();
      const changed = await burst('changed', [...followers.slice(0,2), ...followers.slice(3),
        {key:'history',path:historyPath(anchor)}]);
      checkRebuild(changed, version);
      for (const reply of changed.slice(0,3)) checkPage(reply, rows, version);
      checkMarks(changed[3], rows, version);
      assert.equal(changed[4].status, 200);
      const history = changed[5];
      assert.equal(history.status, 200);
      assert.equal(history.trace.historyBuilds.length, 1);
      assert.deepEqual(history.body.history.map(row => row.toRevision), [2]);
      const prior = await worker.call('anchor-snapshot', historyPath(anchor) + '/' + history.body.history[0].historyId);
      assert.equal(prior.body.snapshot.entry.text, 'anchor revision 1');
      const stale = await worker.call('stale-after-write', listPath + '&cursor=' + cold[0].body.nextCursor);
      assert.deepEqual([stale.status, stale.body.code, stale.trace.builds.length], [409, 'CURSOR_STALE', 0]);
      evidence.phases.changed = metrics([...changed, prior, stale]);

      for (const step of [
        {name:'create', method:'PUT', date:day, favorite:false, text:'mixed original'},
        {name:'edit', method:'PUT', date:day, favorite:false, text:'mixed edited'},
        {name:'move-date', method:'PUT', date:movedDay, favorite:false, text:'mixed moved'},
        {name:'favorite', method:'PATCH', favorite:true},
        {name:'unfavorite', method:'PATCH', favorite:false},
        {name:'delete', method:'DELETE'},
        {name:'restore', method:'POST'},
        {name:'restore-history', method:'POST', history:true},
      ]) {
        await saveAnchor(); // A real write guarantees a stale projection before each mixed wave.
        const before = new Map(rows);
        const previous = before.get(target);
        const oldVersion = version;
        const operationId = `mixed-${step.name}`;
        const base = {deviceId:'device-a',datasetEpoch:'epoch',operationId,expectedRevision:targetRevision};
        let body, path;
        if (step.method === 'PUT') {
          path = `/api/v2/entries/${target}`;
          body = entryWrite(target, operationId, targetRevision || null, order, {date:step.date,text:step.text});
        } else if (step.method === 'PATCH') {
          path = `/api/v2/entries/${target}/favorite`;
          body = {apiVersion:2,...base,payload:{entryId:target,expectedOrderRevision:order,favorite:step.favorite}};
        } else {
          path = `/api/v1/entries/${target}${step.method === 'POST' ? '/restore' : ''}`;
          body = {...base,payload:{entryId:target}};
          if (step.history) {
            const revisions = await worker.call('before-history-restore', historyPath(target));
            assert.equal(revisions.status, 200);
            evidence.phases.historyLookup = metrics([revisions]);
            body.payload.historyId = revisions.body.history[0].historyId;
            await saveAnchor();
          }
        }
        const atStart = new Map(rows);
        const startVersion = version;
        const result = await burst(step.name, [
          {key:'write', path, options:{method:step.method,body}},
          {key:'list', path:listPath}, {key:'marks', path:marksPath}, {key:'couple', path:'/api/v2/couple'},
        ]);
        const [leader, write, list, marks, couple] = result;
        checkPage(leader, atStart, startVersion);
        assert.equal(write.status, 200, JSON.stringify(write.body));
        assert.equal(write.body.result.revision, ++targetRevision);
        assert.equal(write.trace.finalVersion, ++version);
        assert.equal(couple.status, 200);
        order++;
        if (step.method === 'DELETE') rows.delete(target);
        else {
          const expected = step.history ? {date:day,favorite:false,text:'mixed original'} : step.method === 'POST' ?
            {date:movedDay,favorite:false,text:'mixed moved'} : {...previous,...step};
          rows.set(target, {...expected,id:target,revision:targetRevision,legacyOrder:4,time:'21:30'});
        }
        for (const [reply, check] of [[list,checkPage],[marks,checkMarks]]) {
          assert.ok([startVersion, version].includes(reply.trace.readVersion));
          check(reply, reply.trace.readVersion === startVersion ? atStart : rows, reply.trace.readVersion);
        }
        const after = await worker.call(`${step.name}-settled`, listPath);
        checkPage(after, rows, version);
        checkRebuild([...result,after], startVersion);
        checkRebuild([...result,after], version);
        const exact = await worker.call(`${step.name}-entry`, `/api/v2/entries/${target}`);
        if (step.method === 'DELETE') assert.equal(exact.status, 404);
        else {
          assert.equal(exact.status, 200);
          const expected = rows.get(target);
          assert.deepEqual([exact.body.date,exact.body.text,exact.body.favorite,exact.body.revision],
            [expected.date,expected.text,expected.favorite,targetRevision]);
        }
        const stale = await worker.call(`${step.name}-stale`, listPath + '&cursor=' + leader.body.nextCursor);
        assert.deepEqual([stale.status,stale.body.code,stale.trace.builds.length], [409,'CURSOR_STALE',0]);
        const extra = [];
        if (step.method === 'PATCH' || step.name === 'edit') {
          const unchangedMarks = await worker.call(`${step.name}-unchanged-marks`, marksPath, {headers:tag(marks)});
          assert.deepEqual([unchangedMarks.status,unchangedMarks.bytes.length,unchangedMarks.trace.builds.length], [304,0,0]);
          extra.push(unchangedMarks);
        }
        if (step.name === 'favorite') {
          const replay = await worker.call('favorite-replay', path, {method:step.method,body});
          assert.equal(replay.status, 200);
          assert.equal(replay.body.replayed, true);
          assert.equal(replay.trace.finalVersion, version);
          assert.deepEqual(replay.body.result, write.body.result);
          extra.push(replay);
        }
        const build = leader.trace.builds[0];
        // The parent dispatches only after the build-start IPC signal. The lower
        // clock bound proves it sent the write before the worker ended the build.
        const dispatchedDuringBuild = write.sentAt < build.endedAt + write.clockOffset.min;
        if (dispatchedDuringBuild) assert.ok(write.trace.enteredAt >= build.endedAt);
        assert.equal(dispatchedDuringBuild, true, step.name);
        evidence.mixed.push({operation:step.name, oldVersion, startVersion, committedVersion:version,
          dispatchedDuringBuild, requests:metrics([...result,after,exact,stale,...extra])});
        evidence.memory.push(await worker.memory(evidence.mixed.length % 2 === 0));
      }

      const targetHistory = await worker.call('settled-history', historyPath(target));
      assert.equal(targetHistory.status, 200);
      assert.deepEqual(targetHistory.body.history.map(row => row.toRevision), [2,3,4,5,6,7,8]);
      assert.deepEqual(targetHistory.body.history.filter(row => row.deleted).map(row => row.toRevision), [7]);
      const original = await worker.call('settled-original', historyPath(target) + '/' + targetHistory.body.history[0].historyId);
      assert.equal(original.body.snapshot.entry.text, 'mixed original');
      evidence.phases.finalHistory = metrics([targetHistory,original]);
      evidence.traversal = await traverse('walk');
      const datePath = `/api/v3/entries?date=${day}&limit=48`;
      const [beforeRestart, stableDate] = await Promise.all([
        worker.call('before-restart', listPath), worker.call('stable-date', datePath),
      ]);
      assert.equal(stableDate.body.nextCursor, null);
      await worker.stop();
      worker = null;
      worker = launchWorker(databasePath, size, true);
      const reopened = await worker.ready;
      assert.equal(reopened.version, version);
      evidence.workers.push({...reopened, clockOffset:await worker.calibrateClock()});
      const restart = await burst('restart', followers);
      checkRebuild(restart, version);
      checkPage(restart[0], rows, version);
      checkMarks(restart[4], rows, version);
      assert.deepEqual(restart[0].body.entries, beforeRestart.body.entries);
      assert.equal(restart[0].body.snapshot, beforeRestart.body.snapshot);
      assert.notEqual(restart[0].headers.etag, beforeRestart.headers.etag);
      const invalid = await worker.call('old-process-cursor', listPath + '&cursor=' + beforeRestart.body.nextCursor);
      assert.deepEqual([invalid.status, invalid.body.code], [400, 'INVALID_CURSOR']);
      const stillStable = await worker.call('restart-stable-date', datePath, {headers:tag(stableDate)});
      assert.deepEqual([stillStable.status,stillStable.bytes.length], [304,0]);
      evidence.phases.restart = metrics([...restart,invalid,stillStable]);
      evidence.reopenedTraversal = await traverse('walk-reopen');
      evidence.memory.push(await worker.memory(true));
    } finally {
      try {await worker?.stop();}
      finally {
        for (const file of readdirSync(directory)) {
          assert.ok(['fixture.sqlite','fixture.sqlite-wal','fixture.sqlite-shm','fixture.sqlite-journal'].includes(file));
          unlinkSync(join(directory,file));
        }
        rmdirSync(directory);
      }
    }
    evidence.cleaned = {workersExited:true, databaseDirectoryRemoved:true};
    t.diagnostic(JSON.stringify(evidence));
  });
}
