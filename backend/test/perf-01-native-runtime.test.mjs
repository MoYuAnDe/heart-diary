import assert from 'node:assert/strict';
import {fork} from 'node:child_process';
import {createHash, randomBytes} from 'node:crypto';
import {once} from 'node:events';
import {
  mkdirSync, mkdtempSync, readFileSync, readdirSync, realpathSync, statfsSync, unlinkSync, writeFileSync,
} from 'node:fs';
import {createRequire} from 'node:module';
import test from 'node:test';

const enabled = process.env.PERF01_STANDALONE_RUNTIME === '1';
const runtime = '/runtime';
const publicationDirectory = '/publication';
const rootId = 'perf01-native';
const day = '2026-11-11';
const entryId = 'perf-native-a';
const listPath = '/api/v3/entries?date=' + day;
const daysPath = '/api/v3/entry-days?month=2026-11';
const historyPath = '/api/v3/entries/' + entryId + '/history';
const commandPath = '/api/v1/entries/' + entryId;
const sha = bytes => createHash('sha256').update(bytes).digest('hex');
const write = (path, value) => writeFileSync(path, JSON.stringify(value), {flag: 'wx', mode: 0o600});

async function withServer(mode, coverage, action) {
  const child = fork(new URL('../src/server.mjs', import.meta.url), [], {
    cwd: '/tmp',
    execArgv: [],
    env: {
      PATH: process.env.PATH,
      M1_PUBLICATION_MODE: mode,
      M1_RUNTIME_BASE: runtime,
      M1_API_HOST: '127.0.0.1',
      M1_API_PORT: '0',
      M1_TEST_MODE: '1',
      NODE_V8_COVERAGE: coverage,
    },
    stdio: ['ignore', 'inherit', 'inherit', 'ipc'],
  });
  const exited = once(child, 'exit');
  let controlId = 0;
  try {
    const [ready] = await Promise.race([
      once(child, 'message', {signal: AbortSignal.timeout(10_000)}),
      exited.then(result => assert.fail(`Server exited before readiness: ${result}`)),
    ]);
    assert.equal(ready.event, 'ready');
    assert.equal(ready.uid, 10001);
    assert.equal(ready.healthy, true);
    assert.equal(ready.closed, false);
    assert.match(ready.baseUrl, /^http:\/\/127\.0\.0\.1:[1-9]\d*$/);
    const call = async (path, {method = 'GET', session, body, etag, status = 200} = {}) => {
      const response = await fetch(ready.baseUrl + path, {
        method,
        headers: {
          ...(session && {authorization: 'Bearer ' + session.token}),
          ...(body && {'content-type': 'application/json'}),
          ...(etag && {'if-none-match': etag}),
        },
        body: body === undefined ? undefined : JSON.stringify(body),
        signal: AbortSignal.timeout(5_000),
      });
      const bytes = Buffer.from(await response.arrayBuffer());
      assert.equal(response.status, status, `${method} ${path}: ${bytes}`);
      return {bytes, etag: response.headers.get('etag'), json: bytes.length ? JSON.parse(bytes) : null};
    };
    const control = async (command, fields = {}) => {
      const id = ++controlId;
      const reply = once(child, 'message', {signal: AbortSignal.timeout(5_000)});
      child.send({id, command, ...fields});
      const [message] = await reply;
      assert.equal(message.id, id);
      assert.equal(message.ok, true);
      return message.value;
    };
    await action(call, control);
    return new URL(ready.baseUrl).port;
  } finally {
    const force = setTimeout(() => child.kill('SIGKILL'), 5_000);
    child.kill('SIGTERM');
    try {assert.deepEqual(await exited, [0, null]);}
    finally {clearTimeout(force);}
  }
}

function migrationCoverage(coverage) {
  const files = readdirSync(coverage).filter(file => file.endsWith('.json'));
  assert.equal(files.length, 3);
  const modules = new Set();
  for (const file of files) {
    const {result} = JSON.parse(readFileSync(coverage + '/' + file));
    const migrations = result.filter(script => script.url.includes('/src/db/migrations/'));
    assert.equal(migrations.length, 19);
    for (const {url, functions} of migrations) {
      modules.add(url);
      for (const {functionName, ranges} of functions) {
        if (!/^migrate[A-Z]/.test(functionName)) continue;
        assert.equal(ranges[0].count, 0, functionName);
      }
    }
  }
  return {processes: files.length, modules: modules.size, migrationsCalled: 0};
}

test('PERF-01 Linux standalone server preserves ARCH-03 transactions and ARCH-04 startup', {
  skip: !enabled && 'Requires the owned isolated Linux runtime with empty tmpfs directories',
  timeout: 30_000,
}, async t => {
  assert.equal(process.platform, 'linux');
  assert.equal(process.getuid(), 10001);
  assert.equal(process.getgid(), 20000);
  for (const path of ['/tmp', runtime, publicationDirectory]) {
    assert.equal(realpathSync(path), path);
    assert.equal(statfsSync(path).type, 0x01021994, path + ' must be tmpfs');
  }
  for (const path of [runtime, publicationDirectory]) assert.deepEqual(readdirSync(path), []);
  const coverage = mkdtempSync('/tmp/perf01-native-coverage-');
  const root = runtime + '/roots/' + rootId;
  const publication = {
    protocolVersion: 1, publicationId: rootId, parentPublicationId: null, dataRootId: rootId,
    datasetEpoch: 'perf01-native-epoch', authGeneration: 'perf01-native-auth', schemaVersion: 1,
    dbRelativePath: `roots/${rootId}/db/main.sqlite`, mediaRelativePath: `roots/${rootId}/media`,
    rootManifestSha256: 'a'.repeat(64),
  };
  const {publicationId, datasetEpoch, authGeneration, schemaVersion} = publication;
  const passwords = Object.fromEntries(['peng', 'ping', 'admin'].map(role => [role, randomBytes(24).toString('hex')]));
  write(publicationDirectory + '/current.json', publication);
  write(publicationDirectory + '/bootstrap.json', passwords);
  const ports = [];
  let session;
  let stable;
  ports.push(await withServer('managed', coverage, async (call, control) => {
    await call(listPath, {status: 401});
    session = (await call('/api/v1/login', {method: 'POST', body: {role: 'peng', password: passwords.peng}})).json;
    const partner = (await call('/api/v1/login', {method: 'POST', body: {role: 'ping', password: passwords.ping}})).json;
    const get = (path, options) => call(path, {session, ...options});
    const envelope = (actor, operationId, expectedRevision, payload) => ({
      operationId, deviceId: actor.deviceId, datasetEpoch, expectedRevision, payload,
    });
    const writeEntry = (id, actor, operationId, expectedRevision, text, status = 200) =>
      call('/api/v1/entries/' + id, {method: 'PUT', session: actor, status,
        body: envelope(actor, operationId, expectedRevision, {entryId: id, date: day, text})});
    assert.equal((await get(listPath)).json.entries.length, 0);
    const created = await writeEntry(entryId, session, 'native-create-a', null, '原始合成日记');
    const replay = await writeEntry(entryId, session, 'native-create-a', null, '原始合成日记');
    assert.equal(created.json.result.revision, 1);
    assert.equal(replay.json.replayed, true);
    assert.deepEqual(replay.json.result, created.json.result);
    await writeEntry('perf-native-b', partner, 'native-create-b', null, '另一位作者');
    const first = await get(listPath + '&limit=1');
    assert.equal(first.json.entries.length, 1);
    const nextPath = listPath + '&limit=1&cursor=' + encodeURIComponent(first.json.nextCursor);
    const second = await get(nextPath);
    assert.deepEqual([first.json.entries[0].id, second.json.entries[0].id].sort(), [entryId, 'perf-native-b']);
    assert.equal(second.json.nextCursor, null);
    assert.equal((await get(nextPath, {session: partner, status: 400})).json.code, 'INVALID_CURSOR');
    const before = await control('inspect', {entryId});
    await control('failTransaction');
    const failed = await writeEntry(entryId, session, 'native-rollback', 1, '回滚内容', 503);
    assert.equal(failed.json.code, 'TRANSACTION_ABORTED');
    assert.deepEqual(await control('inspect', {entryId}), before);
    assert.equal((await get(commandPath)).json.text, '原始合成日记');
    assert.equal((await writeEntry(entryId, session, 'native-edit', 1, '已编辑的合成日记')).json.result.revision, 2);
    assert.equal((await get(nextPath, {status: 409})).json.code, 'CURSOR_STALE');
    assert.equal((await get(historyPath)).json.history.length, 1);
    assert.equal((await get(historyPath, {session: partner, status: 403})).json.code, 'FORBIDDEN');
    const deleted = await get(commandPath, {method: 'DELETE', body: envelope(session, 'native-trash', 2, {entryId})});
    assert.equal(deleted.json.result.deleted, true);
    assert.deepEqual((await get(listPath)).json.entries.map(row => row.id), ['perf-native-b']);
    const history = (await get(historyPath)).json.history;
    const trashSnapshot = (await get(historyPath + '/' + history.at(-1).historyId)).json.snapshot;
    assert.equal(trashSnapshot.entry.text, '已编辑的合成日记');
    const restored = await get(commandPath + '/restore', {
      method: 'POST', body: envelope(session, 'native-restore', 3, {entryId}),
    });
    assert.equal(restored.json.result.revision, 4);
    assert.deepEqual((await get(daysPath)).json.days, [{date: day, count: 2}]);
    assert.equal((await get('/api/v2/entries')).json.entries.length, 2);
    assert.equal((await get('/api/v2/home', {status: 426})).json.code, 'SCHEMA_UPGRADE_REQUIRED');
    stable = await get(listPath);
    assert.equal(stable.etag, '"' + sha(stable.bytes) + '"');
    assert.equal((await get(listPath, {status: 304, etag: stable.etag})).bytes.length, 0);
    write(publicationDirectory + '/maintenance.json', {});
    assert.equal((await get(listPath, {status: 503})).json.code, 'MAINTENANCE');
    unlinkSync(publicationDirectory + '/maintenance.json');
  }));

  unlinkSync(publicationDirectory + '/bootstrap.json');
  write(publicationDirectory + '/bootstrap.json', {});
  ports.push(await withServer('managed', coverage, async call => {
    assert.deepEqual(await call(listPath, {session}), stable);
    assert.equal((await call(listPath, {session, status: 304, etag: stable.etag})).bytes.length, 0);
  }));

  const manifestPath = root + '/root-manifest.json';
  write(manifestPath, {rootId, schemaVersion, publicationId, datasetEpoch, authGeneration});
  publication.rootManifestSha256 = sha(readFileSync(manifestPath));
  mkdirSync(runtime + '/control', {mode: 0o700});
  write(runtime + '/control/current.json', publication);
  write(runtime + '/control/open-intent.json', {publicationId, datasetEpoch, authGeneration, possiblyExposed: true});
  ports.push(await withServer('coordinated', coverage, async call => {
    assert.deepEqual(await call(listPath, {session}), stable);
    assert.equal((await call(listPath, {session, status: 304, etag: stable.etag})).bytes.length, 0);
    write(runtime + '/control/maintenance.json', {});
    assert.equal((await call(listPath, {session, status: 503})).json.code, 'MAINTENANCE');
    unlinkSync(runtime + '/control/maintenance.json');
  }));

  const {default: Database, bindingPath} = await import('../src/db/sqlite.mjs');
  const {checkSchema} = await import('../src/backup/policy.mjs');
  const db = new Database(runtime + '/' + publication.dbRelativePath, {readonly: true, fileMustExist: true});
  try {
    assert.equal(checkSchema(db), 1);
    assert.equal(db.pragma('journal_mode', {simple: true}), 'wal');
    assert.equal(db.pragma('integrity_check', {simple: true}), 'ok');
    assert.deepEqual(db.pragma('foreign_key_check'), []);
    assert.equal(db.prepare('SELECT schema_version FROM dataset_meta').pluck().get(), 1);
    const binding = realpathSync(bindingPath);
    const {version: betterSqlite3} = createRequire(import.meta.url)('better-sqlite3/package.json');
    t.diagnostic(JSON.stringify({
      node: process.version, platform: process.platform, arch: process.arch, abi: process.versions.modules,
      sqlite: db.prepare('SELECT sqlite_version()').pluck().get(),
      sqliteSourceId: db.prepare('SELECT sqlite_source_id()').pluck().get(), betterSqlite3,
      binding, bindingSha256: sha(readFileSync(binding)), uid: process.getuid(), gid: process.getgid(),
      schema: schemaVersion, managedAndCoordinated: true, ports, sigtermExitCode: 0,
      ...migrationCoverage(coverage),
    }));
  } finally {db.close();}
});
