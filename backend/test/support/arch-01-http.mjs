import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {createRequire} from 'node:module';
import {DatabaseSync} from 'node:sqlite';
import {Readable} from 'node:stream';
import {compileFunction} from 'node:vm';
import {fail} from '../../src/auth/authorize.mjs';
import {hash} from '../../src/auth/devices.mjs';
import {authenticate, completeLogin, prepareLogin} from '../../src/auth/sessions.mjs';
import {catalogManifestLimit, readCatalog, readCatalogSnapshot} from '../../src/catalogs/read.mjs';
import {executeCommand} from '../../src/commands/execute.mjs';
import {albumCommentsDDL} from '../../src/db/migrations/017-album-comments.mjs';
import {privateDraftsDDL} from '../../src/db/migrations/018-private-drafts.mjs';
import {adminConsoleDDL} from '../../src/db/migrations/019-admin-console.mjs';
import {serveAdmin} from '../../src/admin/routes.mjs';
import {serveAdminWeb} from '../../src/admin/static.mjs';
import {adminRequestMeta, recordAdminEvent, recordBusinessEvent} from '../../src/admin/audit.mjs';
import {completeDeviceAuth, createDeviceChallenge, deviceAuthRateLimiter, executeInstallationCommand,
  readInstallations} from '../../src/auth/device-binding.mjs';
import {readEntries, findActiveEntry} from '../../src/entries/queries.mjs';
import {serveDiaryPagination} from '../../src/entries/pagination.mjs';
import {listTrash} from '../../src/trash/service.mjs';
import {readHistory} from '../../src/history/service.mjs';
import {publicEntry} from '../../src/entries/projection.mjs';
import {activityNotifications} from '../../src/features/notifications-events.mjs';
import {
  privateDraftOwner, privateDraftBodyLimit, privateDraftFileLimit, readPrivateDrafts,
  readPrivateDraftHistory, putPrivateDraft, putPrivateDraftFile, readPrivateDraftFile,
} from '../../src/features/private-drafts.mjs';
import {submitPrivateDraft, verifyPrivateDraftCompletion} from '../../src/features/private-draft-submission.mjs';
import {sendReadableJson, sendReadableJsonBytes} from '../../src/read-validator.mjs';
import {serveAndroidUpdates} from '../../src/updates/android.mjs';
import {androidUpdateAccess} from '../../src/updates/device-access.mjs';
import {messageReadState} from '../../src/features/message-stream.mjs';

export const fixtureNow = 1_800_000_000_000;
const schema = readFileSync(new URL('../../src/db/schema.sql', import.meta.url), 'utf8');
const serverUrl = new URL('../../src/server.mjs', import.meta.url);
const source = readFileSync(serverUrl, 'utf8');
const start = source.indexOf('async function readBytes(req,limit){');
const end = source.indexOf('server.headersTimeout=', start);
assert.ok(start >= 0 && end > start, 'HTTP handler boundaries in server.mjs changed');
const handlerSource = source.slice(start, end);
assert.ok(handlerSource.includes('const server=http.createServer('));

// Exercise the existing request handler without its filesystem-backed startup
// or listen()/IPC hooks. The fixture adapter only supplies transport and DB I/O.
function requestHandler(db, publication, now, services) {
  const scope = {
    http: {createServer: handler => handler},
    db, publication, managed: false, coordinated: false, location: null,backupJobs:null,backupCutActive:false,
    now, fault: async () => {}, injectTransactionFailure: false, media: {root: null},
    fail, authenticate, prepareLogin, completeLogin, serveAndroidUpdates, messageReadState,
    androidUpdateAccess:clock=>androidUpdateAccess(clock,()=>{}), sendReadableJson, sendReadableJsonBytes, executeCommand,
    catalogManifestLimit, readCatalog, readCatalogSnapshot,
    serveAdmin, serveAdminWeb, adminRequestMeta, recordAdminEvent, recordBusinessEvent,
    completeDeviceAuth, createDeviceChallenge, executeInstallationCommand, readInstallations,
    limitDeviceAuth: deviceAuthRateLimiter(),
    config: {androidUpdatesDir: undefined},
    readEntries, findActiveEntry, publicEntry, activityNotifications, serveDiaryPagination, listTrash, readHistory,
    privateDraftOwner, privateDraftBodyLimit, privateDraftFileLimit, readPrivateDrafts,
    readPrivateDraftHistory, putPrivateDraft, putPrivateDraftFile, readPrivateDraftFile,
    submitPrivateDraft, verifyPrivateDraftCompletion,
    ...services,
  };
  return compileFunction(handlerSource + '\nreturn server;', Object.keys(scope), {filename: serverUrl.pathname})(
    ...Object.values(scope),
  );
}

// The application supplies a better-sqlite3-style transaction wrapper.
// Preserve nested savepoints when the draft submission calls a formal command.
class ContractDatabase extends DatabaseSync {
  #savepoint = 0;

  transaction(action) {
    const wrap = begin => (...args) => {
      const nested = this.isTransaction;
      const point = 'fixture_' + ++this.#savepoint;
      this.exec(nested ? 'SAVEPOINT ' + point : begin);
      try {
        const result = action(...args);
        this.exec(nested ? 'RELEASE ' + point : 'COMMIT');
        return result;
      } catch (error) {
        this.exec(nested ? 'ROLLBACK TO ' + point + '; RELEASE ' + point : 'ROLLBACK');
        throw error;
      }
    };
    return Object.assign(wrap('BEGIN'), {immediate: wrap('BEGIN IMMEDIATE')});
  }
}

const FixtureDatabase = process.env.PERF01_NATIVE_SQLITE === '1'
  ? createRequire(import.meta.url)('better-sqlite3')
  : ContractDatabase;

const identities = {
  'device-a': {role: 'peng', token: 'a'.repeat(64)},
  'device-b': {role: 'peng', token: 'b'.repeat(64)},
  'device-c': {role: 'ping', token: 'c'.repeat(64)},
  'device-admin': {role: 'admin', token: 'd'.repeat(64)},
};
export function roleDevice(role = 'peng') {
  const device = {peng: 'device-a', ping: 'device-c', admin: 'device-admin'}[role];
  assert.ok(device, 'fixture role');
  return device;
}

export function contractHttp(t, {
  schemaVersion = 19, maintenance = false, now = () => fixtureNow, services = {},
  databasePath = ':memory:', reopen = false,
} = {}) {
  const db = new FixtureDatabase(databasePath);
  t.after(() => db.close());
  const publication = {schemaVersion, datasetEpoch: 'epoch', authGeneration: 'auth'};
  if (reopen) {
    const meta = db.prepare('SELECT root_id,schema_version FROM dataset_meta').get();
    assert.equal(meta?.root_id, 'arch-01');
    assert.equal(meta.schema_version, schemaVersion);
  } else {
    // A new synthetic database is created from DDL without running migrations.
    db.exec(schema + (schemaVersion >= 18 ? albumCommentsDDL : '') + (schemaVersion >= 19 ? privateDraftsDDL : '') +
      (schemaVersion >= 20 ? adminConsoleDDL : ''));
    db.prepare('INSERT INTO dataset_meta VALUES (?,?)').run('arch-01', schemaVersion);
    db.prepare('INSERT INTO diary VALUES (?,?,0)').run('couple-lab', '{"entries":[]}');
    if (schemaVersion >= 15) db.prepare("INSERT INTO catalog_meta VALUES ('global',1)").run();
    for (const [device, {role, token}] of Object.entries(identities)) {
      db.prepare('INSERT INTO devices VALUES (?,?,?,?,?)').run(device, role, 'synthetic', 'active', fixtureNow);
      db.prepare('INSERT INTO device_sessions VALUES (?,?,?,?,?,?,?,?,?)').run(
        'session-' + device, role, device, hash(token), 1,
        publication.datasetEpoch, publication.authGeneration, null, fixtureNow + 60 * 60_000,
      );
      db.prepare(`INSERT INTO auth_installations
        (installation_id,registration_number,public_key,state,current_device_id,created_at)
        VALUES (?,?,?,?,?,?)`).run('install-' + device, 'reg-' + device, 'key-' + device, 'bound', device, fixtureNow);
    }
  }
  const handler = requestHandler(maintenance ? null : db, publication, now, services);
  return {
    db,
    handler,
    async request(method, url, {device = 'device-a', body, headers = {}} = {}) {
      const bytes = body === undefined ? null : Buffer.isBuffer(body) ? body : Buffer.from(JSON.stringify(body));
      const req = Readable.from(bytes ? [bytes] : []);
      Object.assign(req, {
        method, url, headers: {
          ...(bytes ? {'content-length': String(bytes.length)} : {}),
          ...(device ? {authorization: 'Bearer ' + identities[device].token} : {}),
          ...headers,
        },
        socket: {remoteAddress: '127.0.0.1'},
      });
      const result = {status: undefined, headers: {}, bytes: Buffer.alloc(0)};
      const res = {
        get headersSent() { return result.status !== undefined; },
        setHeader(name, value) { result.headers[name.toLowerCase()] = value; },
        writeHead(status, headers) { result.status = status; Object.assign(result.headers, headers); },
        end(data) { if (data !== undefined) result.bytes = Buffer.from(data); },
        destroy() { assert.fail('fixture response destroyed'); },
      };
      await handler(req, res);
      assert.ok(Number.isInteger(result.status), 'fixture handler produced no response');
      if (result.headers['content-type']?.split(';',1)[0] === 'application/json' && result.bytes.length) {
        result.body = JSON.parse(result.bytes.toString('utf8'));
      }
      return result;
    },
  };
}
