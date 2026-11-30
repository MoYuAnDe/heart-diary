import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import crypto from 'node:crypto';
import {spawnSync} from 'node:child_process';
import Database from '../../tools/runtime/database.mjs';
import {schemaDDL, checkSchema, excludedTables, businessTablesFor, digests, hash} from '../src/backup/policy.mjs';
import {moduleDeclaration, verifyModuleBundle} from '../src/backup/modules.mjs';
import {validateContract} from '../src/protocol/contracts.mjs';
import {verifyBundle, identity} from '../src/backup/verify.mjs';
import {RecoveryManager} from '../src/restore/manager.mjs';
import {openDatabase} from '../src/db/worker.mjs';
import {uid, evidence, asUser, inlineAsUser, modulePath} from './support/monthly-trigger-backup.mjs';

const mode = process.env.SECURITY_RESTORE_1024_MODE ?? 'contract';
const roles = ['peng', 'ping', 'admin'];
const runtimeTables = ['credentials', 'devices', 'device_sessions', 'auth_device_activity', 'login_attempts', 'operation_receipts', 'upload_intents', 'change_log', 'backup_runtime'];
const publicationFixture = version => ({protocolVersion: 1, publicationId: 'security-pub', parentPublicationId: null,
  dataRootId: 'security-root', datasetEpoch: 'security-epoch', authGeneration: 'security-auth',
  dbRelativePath: 'roots/security-root/db/main.sqlite', mediaRelativePath: 'roots/security-root/media',
  schemaVersion: version, rootManifestSha256: 'a'.repeat(64)});

test('1024 current production DDL actually contains the new authentication runtime table', () => {
  const db = new Database(':memory:');
  try {
    db.exec(fs.readFileSync(new URL('../src/db/schema.sql', import.meta.url), 'utf8'));
    assert.ok(db.prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name='auth_device_activity'").get(),
      'auth_device_activity is absent from the production DDL');
  } finally {db.close();}
});

test('1024 schema16 excludes device activity while exact schema14 and schema15 contracts remain portable', () => {
  for (const version of [14, 15, 16]) {
    const db = new Database(':memory:');
    try {
      db.exec(schemaDDL(version));
      assert.equal(checkSchema(db), version);
      const table = db.prepare("SELECT sql FROM sqlite_master WHERE name='auth_device_activity'").get();
      assert.equal(Boolean(table), version === 16, 'the new runtime table belongs only to schema16');
      const modules = moduleDeclaration(version);
      assert.equal(modules.formatVersion, 2);
      assert.equal(modules.includedModules.length, 15);
      assert.equal(verifyModuleBundle({...modules, source: {schemaVersion: version}}), true);
      assert.equal(validateContract('publication', publicationFixture(version)), true);
      if (version === 16) {
        assert.ok(excludedTables.includes('auth_device_activity'));
        assert.equal(businessTablesFor(db).includes('auth_device_activity'), false);
        assert.equal(Object.hasOwn(digests(db), 'auth_device_activity'), false);
        assert.deepEqual({...modules, sourceSchemaVersion: 15}, moduleDeclaration(15), 'runtime metadata adds no business module/capability');
        db.exec('DROP TABLE auth_device_activity');
        assert.equal(checkSchema(db), 15, 'a missing runtime table must never qualify as schema16');
      }
      db.exec('CREATE INDEX security_unapproved ON devices(role)');
      assert.throws(() => checkSchema(db), /UNKNOWN_SCHEMA/, 'new indexes must still fail closed');
    } finally { db.close(); }
  }
  const modified = new Database(':memory:');
  try {
    modified.exec(schemaDDL(16));
    modified.exec('ALTER TABLE auth_device_activity ADD COLUMN arbitrary TEXT');
    assert.throws(() => checkSchema(modified), /UNKNOWN_SCHEMA/);
  } finally { modified.close(); }
});

function ownTree(directory) {
  for (const entry of fs.readdirSync(directory, {withFileTypes: true})) {
    const file = directory + '/' + entry.name;
    if (entry.isDirectory()) ownTree(file);
    else { fs.chownSync(file, 10001, 20000); fs.chmodSync(file, 0o640); }
  }
  fs.chownSync(directory, 10001, 20000); fs.chmodSync(directory, 0o2750);
}

function seedProducer() {
  assert.equal(process.getuid(), 0);
  for (const file of ['/publication/current.json', '/publication/bootstrap.json', '/runtime/control/current.json', '/runtime/roots/business-b']) {
    assert.equal(fs.existsSync(file), false, 'fresh producer volume required: ' + file);
  }
  process.umask(0o027); process.setgroups([20000]);
  for (const directory of ['/runtime', '/runtime/roots', '/publication']) {
    fs.mkdirSync(directory, {recursive: true}); fs.chownSync(directory, 0, 20000); fs.chmodSync(directory, 0o2750);
  }
  fs.chownSync('/vault', 10002, 10003); fs.chmodSync('/vault', 0o750);
  fs.chownSync('/private-auth', 0, 0); fs.chmodSync('/private-auth', 0o700);
  const publication = {...publicationFixture(16), publicationId: uid('security-pub'), dataRootId: 'business-b',
    datasetEpoch: uid('security-epoch'), authGeneration: uid('security-auth'),
    dbRelativePath: 'roots/business-b/db/main.sqlite', mediaRelativePath: 'roots/business-b/media'};
  const db = openDatabase(publication);
  try {
    assert.equal(checkSchema(db), 16);
    assert.deepEqual(JSON.parse(db.prepare('SELECT payload FROM diary').get().payload).entries, []);
    assert.equal(db.prepare('SELECT count(*) n FROM media_assets').get().n, 0);
  } finally { db.close(); }
  fs.mkdirSync('/runtime/' + publication.mediaRelativePath, {recursive: true}); ownTree('/runtime/roots/business-b');
  const passwords = Object.fromEntries(roles.map(role => [role, crypto.randomBytes(32).toString('hex')]));
  for (const [name, value] of [['current.json', publication], ['bootstrap.json', passwords]]) {
    fs.writeFileSync('/publication/' + name, JSON.stringify(value), {flag: 'wx', mode: 0o640});
    fs.chownSync('/publication/' + name, 0, 20000);
  }
  return {publication, passwords};
}

// Producer and consumer run in different containers/volumes. Authentication
// material stays only in the private root-only fixture volume, never the export.
test('1024 official producer snapshots schema16 with empty authentication runtime and one representative original', {skip: mode !== 'producer'}, async () => {
  const {publication, passwords} = seedProducer();
  const {startBusiness} = await import('./support/business-lab.mjs');
  const {command, put} = await import('./support/entry-v2.mjs');
  const lab = await startBusiness({managed: true});
  const readDb = callback => {const db = new Database('/runtime/' + publication.dbRelativePath, {readonly: true}); try {return callback(db);} finally {db.close();}};
  try {
    const sessions = Object.fromEntries(await Promise.all(roles.map(async role => [role, await lab.login(role)])));
    const changedPassword = crypto.randomBytes(32).toString('hex');
    const changed = await lab.request('POST', '/api/v2/account-security/password', {
      currentPassword: passwords.peng, newPassword: changedPassword, confirmPassword: changedPassword,
    }, sessions.peng);
    assert.equal(changed.status, 200, changed.data.code);
    assert.equal((await lab.request('GET', '/api/v2/entries', undefined, sessions.peng)).status, 401);
    const relogin = await lab.request('POST', '/api/v1/login', {role: 'peng', password: changedPassword,
      deviceId: sessions.peng.deviceId, deviceCredential: sessions.peng.deviceCredential});
    assert.equal(relogin.status, 200, relogin.data.code);
    const current = {...sessions.peng, ...relogin.data};
    const generated = spawnSync('python3', ['-c', "from PIL import Image;import sys;Image.new('RGB',(2,2),(235,90,110)).save(sys.stdout.buffer,format='PNG')"],
      {env: {PATH: process.env.PATH, PYTHONPATH: '/opt/python'}, timeout: 5000});
    assert.equal(generated.status, 0, 'tiny synthetic image generation');
    const bytes = generated.stdout;
    const assetId = uid('security-original'), sha256 = hash(bytes);
    const started = await lab.request('POST', '/api/v1/uploads', {assetId, sha256, bytes: bytes.length,
      mime: 'image/png', deviceId: current.deviceId, datasetEpoch: publication.datasetEpoch}, current);
    assert.equal(started.status, 200, started.data.code);
    const content = await lab.raw('PUT', '/api/v1/uploads/' + started.data.uploadId + '/content', bytes, current,
      {'x-m1-device-id': current.deviceId, 'x-m1-dataset-epoch': publication.datasetEpoch});
    assert.equal(content.status, 200);
    const completed = await lab.request('POST', '/api/v1/uploads/' + started.data.uploadId + '/complete', {
      deviceId: current.deviceId, datasetEpoch: publication.datasetEpoch}, current);
    assert.equal(completed.status, 200, completed.data.code);
    const envelope = command(current, {entryId: uid('security-entry'), text: '1024 合成恢复代表日记',
      photos: [{attachmentId: uid('security-attachment'), assetId, sortOrder: 0}]});
    const entry = {id: envelope.payload.entryId, envelope, ...await put(lab, current, envelope)};
    assert.equal(entry.status, 200, entry.data.code);
    const view = await lab.request('GET', '/api/v2/entries/' + entry.id, undefined, current);
    assert.equal(view.status, 200, view.data.code);
    const entriesByRole = {};
    for (const role of roles) {
      const byRole = await lab.request('GET', '/api/v2/entries/' + entry.id, undefined, role === 'peng' ? current : sessions[role]);
      assert.equal(byRole.status, 200, byRole.data.code); entriesByRole[role] = byRole.data;
    }
    const original = await lab.raw('GET', '/api/v1/media/' + assetId + '/original', undefined, current);
    assert.equal(original.status, 200); assert.equal(hash(Buffer.from(await original.arrayBuffer())), sha256);
    const sourceCounts = readDb(db => Object.fromEntries(runtimeTables.map(table => [table, db.prepare('SELECT count(*) n FROM ' + table).get().n])));
    for (const table of ['credentials', 'devices', 'device_sessions', 'auth_device_activity', 'operation_receipts']) assert.ok(sourceCounts[table] > 0, table);
    const expected = {entryId: entry.id, entry: view.data, entriesByRole, assetId, sha256, bytes: bytes.length,
      businessDigests: readDb(digests), oldEpoch: publication.datasetEpoch, oldAuthGeneration: publication.authGeneration, sourceRoot: publication.dataRootId};
    fs.writeFileSync('/private-auth/source.json', JSON.stringify({sessions: {...sessions, pengCurrent: current},
      passwords, changedPassword, oldOperation: entry.envelope,
      credentialFingerprint: readDb(db => hash(JSON.stringify(db.prepare('SELECT * FROM credentials ORDER BY role').all())))}), {flag: 'wx', mode: 0o600});
    const backupId = uid('security-backup'), config = '/publication/' + backupId + '.json', gate = '/publication/backup-gate.json';
    fs.writeFileSync(config, JSON.stringify({backupId, sourceRoot: '/source', publication}), {flag: 'wx', mode: 0o644});
    fs.writeFileSync(gate, JSON.stringify({id: uid('security-gate'), publicationId: publication.publicationId,
      dataRootId: publication.dataRootId, state: 'BACKUP'}), {flag: 'wx', mode: 0o640}); fs.chownSync(gate, 0, 20000);
    let report;
    try {report = asUser(10002, 10003, modulePath('../../src/backup/worker.mjs'), [config], 60000);}
    finally {fs.unlinkSync(gate);}
    assert.equal(report.ok, true); assert.equal(report.sourceWriteDenied, true); assert.equal(report.sourceUnchanged, true);
    const canaries = [...Object.values(passwords), changedPassword, ...Object.values({...sessions, current}).flatMap(session => [session.token, session.deviceCredential]).filter(Boolean)];
    const verified = verifyBundle(report.bundle, {canaries});
    assert.equal(verified.manifest.source.schemaVersion, 16); assert.equal(verified.manifest.includedModules.length, 15);
    assert.deepEqual(verified.manifest.businessDigests, expected.businessDigests);
    const db = new Database(report.bundle + '/business.sqlite', {readonly: true});
    try {for (const table of runtimeTables) assert.equal(db.prepare('SELECT count(*) n FROM ' + table).get().n, 0, table);} finally {db.close();}
    fs.mkdirSync('/runtime/roots/results/portable', {recursive: true});
    fs.cpSync(report.bundle, '/runtime/roots/results/portable/bundle', {recursive: true, errorOnExist: true});
    fs.writeFileSync('/runtime/roots/results/portable/expected.json', JSON.stringify(expected), {flag: 'wx', mode: 0o640});
    evidence('security-restore-producer', {passed: true, schemaVersion: 16, formatVersion: 2, moduleCount: 15,
      officialReadOnlyWorker: true, sourceUnchanged: true, sourceCounts, backupRuntimeRows: 0, sourcePasswordChanged: true,
      secretScanPassed: true, sourceMediaMounted: false, original: {assetId, sha256, bytes: bytes.length}, nativeUIVerified: false});
  } finally {await lab.stop();}
});

test('1024 independent empty-root restore seeds fresh credentials, rejects all source authentication and serves original HTTP bytes', {skip: mode !== 'consumer'}, async () => {
  for (const path of ['/source', '/publication', '/fixtures', '/runtime/control/current.json', '/runtime/roots/business-b']) assert.equal(fs.existsSync(path), false, path);
  if (fs.existsSync('/runtime/roots')) assert.deepEqual(fs.readdirSync('/runtime/roots'), []);
  const mounts = fs.readFileSync('/proc/self/mountinfo', 'utf8').split('\n').filter(Boolean).map(line => line.split(' '));
  assert.ok(mounts.some(fields => fields[4] === '/input' && fields[5].split(',').includes('ro')));
  assert.equal(mounts.some(fields => ['/source', '/publication', '/fixtures'].includes(fields[4])), false);
  const bundle = '/input/bundle', expected = JSON.parse(fs.readFileSync('/input/expected.json'));
  const privateAuth = JSON.parse(fs.readFileSync('/private-auth/source.json'));
  const before = identity(bundle + '/business.sqlite'), verified = verifyBundle(bundle);
  const manager = new RecoveryManager('/runtime'); let publication;
  const sessions = {};
  const request = async (method, route, body, session) => {
    const response = await fetch(manager.status.baseUrl + route, {method,
      headers: {...(body === undefined ? {} : {'content-type': 'application/json'}), ...(session ? {authorization: 'Bearer ' + session.token} : {})},
      ...(body === undefined ? {} : {body: JSON.stringify(body)})});
    return {status: response.status, data: await response.json()};
  };
  const readDb = callback => {const db = new Database('/runtime/' + publication.dbRelativePath, {readonly: true}); try {return callback(db);} finally {db.close();}};
  try {
    await manager.start(); publication = (await manager.initialize({bundle})).publication;
    assert.equal(publication.schemaVersion, 16);
    assert.notEqual(publication.datasetEpoch, expected.oldEpoch); assert.notEqual(publication.authGeneration, expected.oldAuthGeneration);
    assert.notEqual(publication.dataRootId, expected.sourceRoot);
    readDb(db => {
      assert.equal(checkSchema(db), 16); assert.deepEqual(digests(db), expected.businessDigests);
      assert.equal(db.prepare('SELECT count(*) n FROM credentials').get().n, 3);
      for (const table of runtimeTables.filter(table => table !== 'credentials')) assert.equal(db.prepare('SELECT count(*) n FROM ' + table).get().n, 0, table);
      assert.notEqual(hash(JSON.stringify(db.prepare('SELECT * FROM credentials ORDER BY role').all())), privateAuth.credentialFingerprint);
    });
    for (const session of Object.values(privateAuth.sessions)) {
      for (const route of ['/api/v2/entries', '/api/v1/media/' + expected.assetId + '/original', '/api/v2/account-security/devices?role=peng']) {
        assert.equal((await request('GET', route, undefined, session)).status, 401, route);
      }
      assert.equal((await request('PUT', '/api/v2/entries/' + expected.entryId, privateAuth.oldOperation, session)).status, 401);
    }
    for (const role of roles) {
      const oldLogin = await request('POST', '/api/v1/login', {role, password: privateAuth.passwords[role]});
      assert.equal(oldLogin.status, 401);
    }
    assert.equal((await request('POST', '/api/v1/login', {role: 'peng', password: privateAuth.changedPassword})).status, 401);
    const secretFile = '/runtime/secrets/' + publication.publicationId + '.json';
    const passwords = JSON.parse(fs.readFileSync(secretFile));
    for (const role of roles) {
      const sourceDevice = privateAuth.sessions[role];
      assert.equal((await request('POST', '/api/v1/login', {role, password: passwords[role],
        deviceId: sourceDevice.deviceId, deviceCredential: sourceDevice.deviceCredential})).status, 401);
      const login = await request('POST', '/api/v1/login', {role, password: passwords[role]});
      assert.equal(login.status, 200, login.data.code); sessions[role] = login.data;
      const view = await request('GET', '/api/v2/entries/' + expected.entryId, undefined, sessions[role]);
      assert.equal(view.status, 200, view.data.code); assert.deepEqual(view.data, expected.entriesByRole[role]);
    }
    const response = await fetch(manager.status.baseUrl + '/api/v1/media/' + expected.assetId + '/original', {headers: {authorization: 'Bearer ' + sessions.peng.token}});
    assert.equal(response.status, 200); assert.equal(response.headers.get('content-type'), 'image/png');
    const bytes = Buffer.from(await response.arrayBuffer()); assert.equal(bytes.length, expected.bytes); assert.equal(hash(bytes), expected.sha256);
    const devices = await request('GET', '/api/v2/account-security/devices?role=peng', undefined, sessions.peng);
    assert.equal(devices.status, 200, devices.data.code);
    const publicList = JSON.stringify(devices.data);
    for (const session of Object.values(privateAuth.sessions)) assert.equal(publicList.includes(session.deviceId), false);
    const permissions = inlineAsUser(10001, 20000, `import fs from 'node:fs';
      const codes=[()=>fs.accessSync('/input/bundle/business.sqlite',fs.constants.W_OK),()=>fs.readFileSync(${JSON.stringify(secretFile)}),()=>fs.readFileSync('/private-auth/source.json')]
      .map(f=>{try{f();return 'GRANTED'}catch(e){return e.code}});console.log(JSON.stringify({codes}));`);
    assert.ok(['EROFS', 'EACCES'].includes(permissions.codes[0])); assert.equal(permissions.codes[1], 'EACCES'); assert.equal(permissions.codes[2], 'EACCES');
    assert.deepEqual(identity(bundle + '/business.sqlite'), before); assert.deepEqual(verifyBundle(bundle).manifest, verified.manifest);
    evidence('security-restore-consumer', {passed: true, independentEmptyRuntime: true, sourceMounted: false,
      sourceMediaMounted: false, publicationMounted: false, fixturesMounted: false, schemaVersion: 16, formatVersion: 2, moduleCount: 15,
      runtimeRowsEmptyBeforeLogin: true, freshCredentialsAllRoles: true, oldPasswordsRejected: true,
      oldTokensRejectedForReadWriteReplayMedia: true, oldDeviceBindingsRejected: true,
      newEpoch: true, newAuthGeneration: true, businessDigestsExact: true, representativeEntryAllRoles: true,
      deviceListContainsNoSourceDevice: true, ownerSecretDeniedToApi: true, inputPreserved: true,
      originalHttpSha256: hash(bytes), originalBytes: bytes.length, nativeUIVerified: false});
  } finally {await manager.stop();}
});
