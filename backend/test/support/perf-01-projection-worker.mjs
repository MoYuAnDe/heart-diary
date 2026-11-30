import assert from 'node:assert/strict';
import { AsyncLocalStorage } from 'node:async_hooks';
import { existsSync } from 'node:fs';
import { createServer } from 'node:http';
import { once } from 'node:events';
import { performance } from 'node:perf_hooks';
import { readCouple } from '../../src/features/couple.mjs';
import { contractHttp } from './arch-01-http.mjs';
import { observeProjection, seedProjection } from './perf-01-projection.mjs';

const [databasePath, rawSize, action] = process.argv.slice(2);
const size = Number(rawSize);
assert.ok(process.send && typeof global.gc === 'function');
assert.ok([500, 1200, 5000].includes(size));
assert.ok(['initialize', 'reopen'].includes(action));
const reopen = action === 'reopen';
assert.equal(existsSync(databasePath), reopen);
const cleanups = [];
const {db, handler} = contractHttp({after: fn => cleanups.push(fn)}, {
  schemaVersion: 17, databasePath, reopen, services: {readCouple},
});
db.exec('PRAGMA journal_mode=WAL; PRAGMA synchronous=FULL');
if (!reopen) seedProjection(db, size);

const clock = () => performance.timeOrigin + performance.now();
const scope = new AsyncLocalStorage();
const prepare = db.prepare.bind(db);
const versionSql = "SELECT version FROM diary WHERE id='couple-lab'";
const version = () => prepare(versionSql).get().version;
db.prepare = sql => {
  const statement = prepare(sql);
  const trace = scope.getStore();
  if (!trace) return statement;
  if (sql === versionSql) return {get(...args) {
    const row = statement.get(...args);
    trace.readVersion = row.version;
    return row;
  }};
  if (sql === 'INSERT INTO diary_v3_history_version VALUES (?,?,?)') return {run(...args) {
    const result = statement.run(...args);
    trace.historyBuilds.push({epoch: args[0], entryId: args[1], revision: args[2]});
    return result;
  }};
  return statement;
};
observeProjection(db, {
  active: () => scope.getStore()?.path.startsWith('/api/v3/') === true,
  begin() {
    const trace = scope.getStore();
    trace.buildStartedAt = clock();
    process.send({kind: 'build-start', id: trace.id, at: trace.buildStartedAt});
  },
  finish(sample) {
    const trace = scope.getStore();
    trace.builds.push({...sample, startedAt: trace.buildStartedAt, endedAt: clock()});
  },
});

const server = createServer((req, res) => {
  const trace = {id: req.headers['x-perf-01-id'], method: req.method, path: req.url,
    enteredAt: clock(), entryVersion: version(), builds: [], historyBuilds: []};
  const immediate = new Promise(resolve => setImmediate(() => resolve(clock() - trace.enteredAt)));
  res.once('finish', async () => {
    const finishedAt = clock();
    const finalVersion = version();
    process.send({kind: 'request', id: trace.id, trace: {...trace, finishedAt, finalVersion,
      status: res.statusCode, immediateMs: await immediate}});
  });
  scope.run(trace, () => handler(req, res));
});
server.listen(0, '127.0.0.1');
await once(server, 'listening');
process.send({kind: 'ready', port: server.address().port, pid: process.pid, version: version(),
  node: process.version, sqlite: db.prepare('SELECT sqlite_version() AS version').get().version,
  memory: process.memoryUsage()});

process.on('message', message => {
  if (message.kind === 'clock') process.send({kind: 'clock', id: message.id, at: clock()});
  if (message.kind === 'sample') {
    const before = process.memoryUsage();
    if (message.gc) global.gc();
    process.send({kind: 'memory', id: message.id, version: version(), before, after: process.memoryUsage(), gc: message.gc});
  }
  if (message.kind === 'stop') {
    server.close(error => {
      assert.ifError(error);
      for (const cleanup of cleanups) cleanup();
      process.disconnect();
    });
  }
});
