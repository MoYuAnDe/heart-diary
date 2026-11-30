import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import Database from '../src/db/sqlite.mjs';
import {openDatabase} from '../src/db/worker.mjs';
import {businessTablesFor, checkSchema, digests, excludedTables} from '../src/backup/policy.mjs';
import {closure} from '../src/backup/closure.mjs';
import {copyBusinessDatabase} from '../src/backup/snapshot.mjs';
import {validateContract, validateSchema} from '../src/protocol/contracts.mjs';
import {moduleDeclaration} from '../src/backup/modules.mjs';
import {serveAdmin} from '../src/admin/routes.mjs';
import {seedCredentials} from '../src/auth/sessions.mjs';
import {checkDescriptor} from '../src/restore/descriptor.mjs';

const wire = JSON.parse(fs.readFileSync(new URL('../../protocol/contracts/location/wire.schema.json', import.meta.url), 'utf8'));
const sharingFixtures = JSON.parse(fs.readFileSync(new URL('../../protocol/fixtures/location/sharing.json', import.meta.url), 'utf8'));
const adminWire = JSON.parse(fs.readFileSync(new URL('../../protocol/contracts/admin/devices.schema.json', import.meta.url), 'utf8'));

const baseTime = 1_800_000_000_000;
const pub = {schemaVersion: 22, dataRootId: 'location-fixture', dbRelativePath: 'main.sqlite', datasetEpoch: 'epoch', authGeneration: 'auth'};

async function fixture(t, schemaVersion = pub.schemaVersion) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'location-sharing-'));
  let db;
  t.after(() => {
    db?.close();
    fs.rmSync(dir, {recursive: true, force: true});
  });
  const olderVersion = schemaVersion === 25 ? 24 : 21;
  const older = openDatabase({...pub, schemaVersion: olderVersion}, dir);
  older.prepare("UPDATE diary SET payload=? WHERE id='couple-lab'").run('{"entries":[],"marker":"original"}');
  older.close();
  if (schemaVersion === 25) fs.copyFileSync(path.join(dir,pub.dbRelativePath),path.join(dir,'schema24-backup.sqlite'));
  db = openDatabase({...pub, schemaVersion}, dir);
  const {createLocationService} = await import('../src/features/location.mjs');
  const devices = {};
  for (const [deviceId, role, state] of [
    ['peng-a', 'peng', 'bound'], ['peng-b', 'peng', 'bound'], ['ping-a', 'ping', 'bound'],
    ['peng-legacy', 'peng', 'bound'], ['peng-unbound', 'peng', 'pending'], ['admin', 'admin', 'bound'],
  ]) {
    const installationId = `${deviceId}-installation`;
    const sessionId = `${deviceId}-auth-session`;
    db.prepare('INSERT INTO devices VALUES (?, ?, ?, ?, ?)').run(deviceId, role, 'test-hash', 'active', baseTime);
    db.prepare(`INSERT INTO auth_installations
      (installation_id, registration_number, public_key, device_name, state, current_device_id, binding_generation, created_at)
      VALUES (?, ?, ?, ?, ?, ?, 1, ?)`)
      .run(installationId, `HD-000000-${String(Object.keys(devices).length).padStart(6, '0')}`, installationId, deviceId, state, deviceId, baseTime);
    db.prepare('INSERT INTO device_sessions VALUES (?, ?, ?, ?, 1, ?, ?, NULL, ?)')
      .run(sessionId, role, deviceId, `${deviceId}-hash`, 'epoch', 'auth', baseTime + 86400000);
    devices[deviceId] = {deviceId, role, sessionId, installationId, datasetEpoch: 'epoch', authGeneration: 'auth'};
  }
  const service = createLocationService(db, {ttlSeconds: 300});
  const [a,b,p] = ['peng-a','peng-b','ping-a'].map(key => devices[key]);
  const select = (device, revision, role = device.role, audit) => service.setPrimary(device.installationId,
    {role, expectedBindingGeneration: 1, expectedRevision: revision}, baseTime, audit);
  const enable = (device, at = baseTime) => service.setConsent(device,
    {enabled: true, expectedRevision: service.read(device, at).own.revision}, at).own;
  return {db, dir, service, devices, a, b, p, select, enable, createLocationService};
}

async function adminClient(db, service, schemaVersion, initialTime = baseTime) {
  const origin = 'https://admin.example.test';
  const password = 'synthetic-admin-password';
  seedCredentials(db, {peng: 'synthetic-peng-password', ping: 'synthetic-ping-password', admin: password});
  let at = initialTime;
  async function request(method, endpoint, headers, body) {
    const url = new URL(`/api/admin/v1/${endpoint}`, origin);
    const response = {headers: {}, body: null};
    const res = {setHeader(name, value) { response.headers[name.toLowerCase()] = value; }};
    await serveAdmin({db, publication: {...pub, schemaVersion}, req: {method, headers}, res, url,
      config: {adminOrigin: origin}, now: () => at,
      meta: {requestId: 'synthetic-request', userAgent: headers['user-agent']}, location: service,
      assertGate() {}, json: async () => body, send: (_, status, payload) => Object.assign(response, {status, body: payload})});
    return response;
  }
  const login = async () => {
    const response = await request('POST', 'login', {origin}, {password});
    return {origin, cookie: response.headers['set-cookie'].split(';')[0], 'x-admin-csrf': response.body.csrfToken};
  };
  const headers = await login();
  const view = (viewId, active = true, credentials = headers) =>
    request('POST', 'location/view', credentials, {active, viewId});
  const events = async () => (await request('GET', 'security-events?eventType=LOCATION_CURRENT_VIEWED', {cookie: headers.cookie})).body.events;
  return {request, login, headers, view, events, setTime(value) { at = value; }};
}

function changeAdminConsent(service, device, enabled, operationId, at = baseTime) {
  const input = {enabled, operationId, expectedRevision: service.read(device, at).own.revision};
  return {input, snapshot: service.setAdminViewConsent(device, input, at)};
}

function point(own, sequence = 1, capturedAt = baseTime) {
  return {generation: own.generation, sessionId: own.sessionId, sequence, capturedAt,
    latitude: 0, longitude: 0, accuracy: 32.4, intervalSeconds: 15};
}

test('schema 25 retains one authorized position per role across process restart and removes it on revocation', async t => {
  const {db,dir,a,b,p,service,createLocationService} = await fixture(t,25);
  const publication={protocolVersion:1,publicationId:'loc-qa',parentPublicationId:null,dataRootId:'loc-qa',datasetEpoch:'epoch',authGeneration:'auth',
    dbRelativePath:'roots/loc-qa/db/main.sqlite',mediaRelativePath:'roots/loc-qa/media',schemaVersion:25,rootManifestSha256:'a'.repeat(64)};
  assert.equal(checkDescriptor(publication).schemaVersion,25);
  assert.deepEqual(moduleDeclaration(25).includedModules,moduleDeclaration(24).includedModules);
  assert.equal(JSON.parse(db.prepare('SELECT payload FROM diary').get().payload).marker,'original');
  for (const device of [a,p]) {
    const initial=service.read(device,baseTime).own;
    const enabled=service.setConsent(device,{enabled:true,claimPrimary:true,expectedRevision:initial.revision},baseTime).own;
    assert.equal(enabled.primary,true);
    service.upload(device,{...point(enabled),longitude:device===a?116.4:121.5},baseTime);
  }
  assert.throws(()=>service.setConsent(b,{enabled:true,claimPrimary:true,expectedRevision:service.read(b,baseTime).own.revision},baseTime),
    {code:'LOCATION_PRIMARY_REQUIRED'});
  const reopened=openDatabase({...pub,schemaVersion:25},dir);
  try {
    assert.equal(checkSchema(reopened),25);
    assert.equal(reopened.prepare('SELECT COUNT(*) count FROM location_last_points').get().count,2);
    const restarted=createLocationService(reopened,{ttlSeconds:300});
    const stale=restarted.read(p,baseTime+400_000).peer;
    assert.equal(stale.state,'stale');
    assert.equal(stale.point.longitude,116.4);
    assert.equal(stale.point.receivedAt,baseTime);
    assert.equal(stale.point.coordinateSystem,'WGS84');
    const admin=await adminClient(reopened,restarted,25,baseTime+400_000);
    await assert.rejects(admin.view('anonymous',true,{origin:admin.headers.origin}),{code:'ADMIN_UNAUTHENTICATED'});
    await assert.rejects(admin.view('mobile',true,{authorization:'Bearer synthetic'}),{code:'FORBIDDEN'});
    const response=await admin.view('retained-positions');
    assert.equal(response.headers['cache-control'],'no-store');
    assert.equal(validateSchema(wire.$defs.adminSnapshot,response.body,wire),true);
    assert.deepEqual(response.body.roles.map(({role,pointState,point,lastCapturedAt}) =>
      [role,pointState,point?.longitude,lastCapturedAt]),[
      ['peng','stale',116.4,baseTime],['ping','stale',121.5,baseTime],
    ]);
    const events=await admin.events();
    assert.deepEqual(events.map(({owner})=>owner).sort(),['peng','ping']);
    assert.doesNotMatch(JSON.stringify(events),/latitude|longitude|accuracy|116\.4|121\.5/);
    assert.ok(excludedTables.includes('location_last_points'));
    const archivePath=path.join(dir,'schema25-business.sqlite');
    copyBusinessDatabase(reopened,archivePath,25,digests(reopened),closure(reopened));
    const archive=new Database(archivePath,{readonly:true});
    try {
      assert.equal(checkSchema(archive),25);
      assert.equal(archive.prepare('SELECT COUNT(*) count FROM location_last_points').get().count,0);
    } finally { archive.close(); }
    reopened.prepare("UPDATE devices SET status='revoked' WHERE device_id=?").run(a.deviceId);
    assert.equal(restarted.read(p,baseTime+400_001).peer.point,null);
    assert.equal(reopened.prepare('SELECT COUNT(*) count FROM location_last_points').get().count,1);
    const {pointState,point:removedPoint}=(await admin.view('retained-positions')).body.roles[0];
    assert.equal(pointState,'unavailable');
    assert.equal(removedPoint,null);
  } finally { reopened.close(); }
  const rollback=openDatabase({...pub,schemaVersion:24,dbRelativePath:'schema24-backup.sqlite'},dir);
  try {
    assert.equal(checkSchema(rollback),24);
    assert.equal(JSON.parse(rollback.prepare('SELECT payload FROM diary').get().payload).marker,'original');
  } finally { rollback.close(); }
});

test('schema 25 keeps the old admin control consistent and only serves the currently shared device', async t => {
  const {db,service,a,b,p,select,enable}=await fixture(t,25);
  for (const device of [a,b,p]) service.read(device,baseTime);
  select(a,0);
  select(p,0);
  const peng=enable(a);
  enable(p);
  const admin=await adminClient(db,service,25);
  const cards=async()=> (await admin.view('shared-positions')).body.roles;
  assert.deepEqual((await cards()).map(({pointState,point})=>[pointState,point]),[['waiting',null],['waiting',null]]);
  service.upload(a,point(peng),baseTime);
  await cards();
  assert.equal(peng.adminViewAllowed,true);
  assert.equal(service.read(a,baseTime).own.viewerActive,true);

  select(b,peng.revision);
  assert.equal((await cards())[0].point,null);
  const replacement=enable(b);
  assert.equal((await cards())[0].pointState,'waiting');
  service.upload(b,{...point(replacement),longitude:123},baseTime);
  assert.equal((await cards())[0].point.longitude,123);

  const removed=changeAdminConsent(service,a,false,'legacy-withdraw');
  assert.equal(removed.snapshot.own.adminViewAllowed,false);
  assert.equal(removed.snapshot.own.viewerActive,false);
  assert.equal(removed.snapshot.own.revision,replacement.revision+1);
  assert.equal((await cards())[0].pointState,'ungranted');
  assert.equal((await cards())[0].point,null);
  assert.equal(service.read(p,baseTime).peer.state,'fresh');
  const restored=changeAdminConsent(service,b,true,'legacy-reallow');
  assert.equal(restored.snapshot.own.adminViewAllowed,true);
  assert.equal((await cards())[0].pointState,'fresh');

  service.setConsent(a,{enabled:false,operationId:'disable-entire-share'},baseTime);
  assert.equal((await cards())[0].pointState,'disabled');
  assert.equal((await cards())[0].point,null);

  service.upload(p,point(service.read(p,baseTime).own),baseTime);
  assert.equal((await cards())[1].pointState,'fresh');
  db.prepare("UPDATE auth_installations SET state='unbound',current_device_id=NULL WHERE installation_id=?").run(p.installationId);
  assert.equal((await cards())[1].pointState,'unavailable');
  assert.equal((await cards())[1].point,null);
});

test('schema 22 preserves old business rows and excludes location state from business archives', async t => {
  const {db, dir, service, a, select, enable} = await fixture(t);
  assert.equal(checkSchema(db), 22);
  assert.equal(JSON.parse(db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get().payload).marker, 'original');
  service.read(a, baseTime);
  select(a, 0);
  service.upload(a, point(enable(a)), baseTime);
  const names = db.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name LIKE 'location_%'").all().map(row => row.name);
  assert.ok(names.length);
  assert.ok(names.every(name => excludedTables.includes(name) && !businessTablesFor(db).includes(name)));
  for (const name of names) {
    assert.doesNotMatch(JSON.stringify(db.pragma(`table_info(${name})`)), /latitude|longitude|accuracy/i);
  }
  const sourceStream = db.prepare("SELECT stream_id FROM message_stream_heads WHERE recipient_role='peng'").get().stream_id;
  const bundle = path.join(dir, 'business.sqlite');
  copyBusinessDatabase(db, bundle, 22, digests(db), closure(db));
  const archived = new Database(bundle, {readonly: true});
  try {
    assert.equal(checkSchema(archived), 22);
    assert.deepEqual(digests(archived), digests(db));
    assert.ok([...names, 'message_stream_heads', 'message_stream_entries'].every(name =>
      archived.prepare(`SELECT count(*) count FROM ${name}`).get().count === 0));
  } finally { archived.close(); }
  const restored = openDatabase({...pub, dbRelativePath: 'business.sqlite', dataRootId: 'restored-root'}, dir);
  try {
    assert.equal(restored.prepare('SELECT count(*) count FROM auth_installations').get().count, 0);
    assert.equal(restored.prepare('SELECT count(*) count FROM location_role_state').get().count, 0);
    assert.notEqual(restored.prepare("SELECT stream_id FROM message_stream_heads WHERE recipient_role='peng'").get().stream_id, sourceStream);
  } finally { restored.close(); }
});

test('main device selection is role-scoped, checks capability and atomically rotates the source', async t => {
  const {db, service, devices, a, b, p, select, enable} = await fixture(t);
  assert.throws(() => service.read(devices.admin, baseTime), {code: 'FORBIDDEN'});
  assert.throws(() => service.read(devices['peng-unbound'], baseTime), {code: 'DEVICE_BINDING_REQUIRED'});
  assert.throws(() => select(devices['peng-legacy'], 0), {code: 'LOCATION_DEVICE_INELIGIBLE'});
  for (const device of [a,b,p]) service.read(device, baseTime);
  assert.throws(() => select(p, 0, 'peng'), {code: 'LOCATION_DEVICE_INELIGIBLE'});
  let audit;
  select(a, 0, a.role, event => {audit = event;});
  assert.equal(audit.before.deviceId, null);
  assert.equal(audit.after.deviceId, a.deviceId);
  assert.equal(service.read(a, baseTime).own.primary, true);
  assert.equal(service.read(p, baseTime).peer.state, 'waiting');
  assert.throws(() => enable(b), {code: 'LOCATION_PRIMARY_REQUIRED'});
  const initial = enable(a);
  service.upload(a, point(initial), baseTime);
  assert.equal(service.read(p, baseTime).peer.state, 'fresh');
  const revision = service.read(b, baseTime).own.revision;
  assert.throws(() => select(b, revision - 1), {code: 'LOCATION_REVISION_CHANGED'});
  select(b, revision);
  assert.equal(service.read(b, baseTime).own.consented, false);
  assert.equal(service.read(p, baseTime).peer.point, null);
  assert.throws(() => service.upload(a, point(initial, 2, baseTime+1), baseTime+1), {code: 'LOCATION_PRIMARY_REQUIRED'});
  const newSession = enable(b);
  assert.notEqual(newSession.sessionId, initial.sessionId);
  service.upload(b, point(newSession), baseTime);
  assert.equal(service.read(p, baseTime).peer.state, 'fresh');
  db.prepare("UPDATE devices SET status='revoked' WHERE device_id=?").run(b.deviceId);
  assert.equal(service.read(p, baseTime).peer.point, null);
  assert.throws(() => service.read(b, baseTime), {code: 'DEVICE_BINDING_REQUIRED'});
  assert.equal(service.read(a, baseTime).own.primaryDeviceName, null);
  select(a, service.read(a, baseTime).own.revision);
  const resumed = service.read(a, baseTime).own;
  assert.equal(resumed.consented, true);
  assert.notEqual(resumed.sessionId, initial.sessionId);
  service.upload(a, point(resumed), baseTime);
  db.prepare(`UPDATE auth_installations SET state='unbound', current_device_id=NULL,
    binding_generation=binding_generation+1 WHERE installation_id=?`).run(a.installationId);
  assert.equal(service.read(p, baseTime).peer.point, null);
  assert.throws(() => service.upload(a, point(resumed, 2, baseTime + 1), baseTime + 1), {code: 'DEVICE_BINDING_REQUIRED'});
});

test('Admin Web selection requires its own authorized session and audits only the source transition', async t => {
  const {db, service, a, b, enable} = await fixture(t);
  const origin = 'https://admin.example.test';
  const adminPassword = 'synthetic-admin-password';
  seedCredentials(db, {peng: 'synthetic-peng-password', ping: 'synthetic-ping-password', admin: adminPassword});
  async function request(method, endpoint, headers, body) {
    const url = new URL(`/api/admin/v1/${endpoint}`, origin);
    const response = {headers: {}, body: null};
    const res = {setHeader(name, value) { response.headers[name.toLowerCase()] = value; }};
    await serveAdmin({db, publication: pub, req: {method, headers}, res, url, config: {adminOrigin: origin},
      now: () => baseTime, meta: {requestId: 'synthetic-request'}, location: service, assertGate() {},
      json: async () => body, send: (_, status, payload) => Object.assign(response, {status, body: payload})});
    return response;
  }
  const login = await request('POST', 'login', {origin}, {password: adminPassword});
  const cookie = login.headers['set-cookie'].split(';')[0];
  const headers = {origin, cookie, 'x-admin-csrf': login.body.csrfToken};
  const primary = device => `devices/${device.installationId}/location-primary`;
  const command = {role: 'peng', expectedBindingGeneration: 1, expectedRevision: 0};
  service.read(a, baseTime);
  await assert.rejects(request('POST', primary(a), {origin, cookie}, command), {code: 'ADMIN_CSRF_INVALID'});
  await assert.rejects(request('POST', primary(b), headers, command), {code: 'LOCATION_DEVICE_INELIGIBLE'});
  const chosen = await request('POST', primary(a), headers, command);
  assert.equal(chosen.body.device.location.primary, true);
  assert.equal(chosen.body.device.location.consented, false);
  const active = enable(a);
  service.upload(a, {...point(active), latitude: 0.125, longitude: 1.25}, baseTime);
  const detail = await request('GET', `devices/${a.installationId}`, {cookie});
  assert.equal(validateSchema(adminWire.$defs.deviceDetail, detail.body, adminWire), true);
  assert.equal(detail.body.device.location.lastUpdatedAt, new Date(baseTime).toISOString());
  assert.doesNotMatch(JSON.stringify(detail.body), /latitude|longitude|accuracy|0\.125|1\.25/);
  const {events} = (await request('GET', 'security-events?eventType=LOCATION_PRIMARY_CHANGED', {cookie})).body;
  assert.equal(events.length, 1);
  assert.equal(events[0].owner, 'peng');
  assert.deepEqual(events[0].before, {revision: 0, deviceId: null});
  assert.deepEqual(events[0].after, {revision: 1, deviceId: a.deviceId});
  assert.equal(db.prepare('SELECT count(*) count FROM change_log').get().count, 0);
});

test('another bound device can close a role and retries cannot expose its old point', async t => {
  const {service, a, b, p, select, enable} = await fixture(t);
  service.read(a, baseTime);
  select(a, 0);
  const initial = enable(a);
  service.upload(a, point(initial), baseTime);
  service.setConsent(b, {enabled: false, operationId: 'synthetic-close-b'}, baseTime+1);
  assert.deepEqual(service.read(p, baseTime+1).peer, {state: 'disabled', point: null});
  assert.equal(service.read(a, baseTime+1).own.consented, false);
  assert.throws(() => service.setConsent(a, {enabled: true, expectedRevision: initial.revision}, baseTime+2),
    {code: 'LOCATION_REVISION_CHANGED'});
  assert.throws(() => service.upload(a, point(initial, 2, baseTime+2), baseTime+2), {code: 'LOCATION_SESSION_CHANGED'});
  service.read(b, baseTime+2);
  select(b, service.read(b, baseTime+2).own.revision);
  assert.equal(service.read(b, baseTime+2).own.enabled, false);
  assert.equal(service.read(p, baseTime+2).peer.state, 'disabled');
  assert.notEqual(enable(b, baseTime+2).sessionId, initial.sessionId);
  assert.equal(service.read(p, baseTime+2).peer.state, 'waiting');
});

test('retrying a confirmed close after a newer consent leaves the new sharing session active', async t => {
  const {service, a, b, p, select, enable} = await fixture(t);
  service.read(a, baseTime);
  service.read(b, baseTime);
  select(a, 0);
  enable(a);
  const close = {enabled: false, operationId: 'synthetic-close-lost-response'};
  assert.equal(service.setConsent(a, close, baseTime + 1).closeOperationId, close.operationId);
  select(b, service.read(b, baseTime + 2).own.revision);
  const current = enable(b, baseTime + 2);
  service.upload(b, point(current, 1, baseTime + 3), baseTime + 3);
  const retried = service.setConsent(a, close, baseTime + 4);
  assert.equal(retried.closeOperationId, close.operationId);
  assert.equal(retried.own.enabled, true);
  assert.equal(service.read(p, baseTime + 4).peer.state, 'fresh');
});

test('shared schema accepts valid synthetic location messages and rejects invalid wire fields', () => {
  for (const {definition, name, sample, valid} of sharingFixtures.cases) {
    assert.equal(validateSchema(wire.$defs[definition], sample, wire), valid, name);
  }
});

test('view leases and sequence, capture and expiry rules are independent of receipt time', async t => {
  const {db, service, a, p, select, enable, createLocationService} = await fixture(t);
  service.read(a, baseTime);
  select(a, 0);
  const initial = enable(a);
  service.setView(p, {active: true}, baseTime);
  assert.equal(service.read(a, baseTime + 59_999).own.viewerActive, true);
  assert.equal(service.read(a, baseTime + 60_000).own.viewerActive, false);
  service.setView(p, {active: true}, baseTime);
  db.prepare('UPDATE device_sessions SET revoked_at=? WHERE session_id=?').run(baseTime, p.sessionId);
  assert.equal(service.read(a, baseTime).own.viewerActive, false);
  db.prepare('UPDATE device_sessions SET revoked_at=NULL WHERE session_id=?').run(p.sessionId);
  service.upload(a, point(initial, 1), baseTime + 1000);
  const current = service.read(p, baseTime + 1000).peer.point;
  assert.equal(current.coordinateSystem, 'WGS84');
  assert.equal(current.capturedAt, baseTime);
  assert.equal(current.receivedAt, baseTime + 1000);
  service.upload(a, point(initial, 1), baseTime + 2000);
  assert.equal(service.read(p, baseTime + 2000).peer.point.receivedAt, baseTime + 1000);
  assert.throws(() => service.upload(a, {...point(initial, 1), latitude: 1}, baseTime+2000), {code: 'LOCATION_POINT_OUT_OF_ORDER'});
  assert.throws(() => service.upload(a, point(initial, 2, baseTime - 1), baseTime+2000), {code: 'LOCATION_POINT_OUT_OF_ORDER'});
  assert.throws(() => service.upload(a, point(initial, 2, baseTime + 9000), baseTime+2000), {code: 'INVALID_LOCATION_POINT'});
  assert.throws(() => service.upload(a, {...point(initial, 2), longitude: 181}, baseTime+2000), {code: 'INVALID_LOCATION_POINT'});
  assert.equal(service.read(p, baseTime + 60_001).peer.state, 'stale');
  assert.equal(service.read(p, baseTime + 300_000).peer.point, null);
  assert.equal(service.read(a, baseTime + 300_000).own.lastSequence, 1);
  const restarted = createLocationService(db, {ttlSeconds: 300});
  assert.equal(restarted.read(p, baseTime + 5000).peer.state, 'waiting');
  assert.equal(restarted.read(a, baseTime + 5000).own.lastSequence, 1);
  assert.throws(() => restarted.upload(a, point(initial, 1), baseTime+5000), {code: 'LOCATION_POINT_OUT_OF_ORDER'});
});

test('upgrading Schema 22 preserves sharing and business rows with private admin consent defaulting off', async t => {
  const {db, dir, a, p, select, enable, service, createLocationService} = await fixture(t);
  service.read(a, baseTime);
  select(a, 0);
  const original = enable(a);
  assert.equal(Object.hasOwn(original, 'adminViewAllowed'), false);
  service.upload(a, point(original), baseTime);
  assert.equal(service.read(p, baseTime).peer.state, 'fresh');
  const legacyAdmin = await adminClient(db, service, 22);
  await assert.rejects(legacyAdmin.view('schema-22'), {code: 'SCHEMA_UPGRADE_REQUIRED'});
  db.close();

  const upgraded = openDatabase({...pub, schemaVersion: 23}, dir);
  try {
    assert.equal(checkSchema(upgraded), 23);
    assert.equal(JSON.parse(upgraded.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get().payload).marker, 'original');
    const current = createLocationService(upgraded, {ttlSeconds: 300});
    assert.deepEqual(current.read(a, baseTime).own, {
      ...original, adminViewAllowed: false, lastSequence: 1,
    });
    current.upload(a, point(original, 2, baseTime + 1), baseTime + 1);
    assert.equal(current.read(p, baseTime + 1).peer.state, 'fresh');
    const admin = await adminClient(upgraded, current, 23, baseTime + 1);
    assert.equal((await admin.view('schema-23')).body.roles[0].pointState, 'ungranted');
    changeAdminConsent(current, a, true, 'archive-excluded-grant', baseTime + 1);
    const version = checkSchema(upgraded);
    const sha256 = '0'.repeat(64);
    assert.equal(validateContract('publication', {protocolVersion: 1, publicationId: 'synthetic-23',
      parentPublicationId: 'synthetic-22', dataRootId: pub.dataRootId, datasetEpoch: pub.datasetEpoch,
      authGeneration: pub.authGeneration, dbRelativePath: `roots/${pub.dataRootId}/db/main.sqlite`,
      mediaRelativePath: `roots/${pub.dataRootId}/media`, schemaVersion: version, rootManifestSha256: sha256}), true);
    const bundle = path.join(dir, 'upgraded-business.sqlite');
    const data = closure(upgraded);
    const businessDigests = digests(upgraded);
    copyBusinessDatabase(upgraded, bundle, version, businessDigests, data);
    const manifest = {protocolVersion: 1, status: 'complete', ...moduleDeclaration(version),
      backupId: 'synthetic-backup', source: {rootId: pub.dataRootId, schemaVersion: version, cutSeq: 0},
      database: {relativePath: 'business.sqlite', sha256, bytes: fs.statSync(bundle).size},
      media: [], businessDigests, excluded: data.excluded, rebuildVariants: data.rebuildVariants};
    assert.equal(validateContract('backup', manifest), true);
    const archive = new Database(bundle, {readonly: true});
    try {
      assert.equal(checkSchema(archive), 23);
      assert.deepEqual(digests(archive), digests(upgraded));
      assert.equal(archive.prepare('SELECT count(*) AS count FROM location_role_state').get().count, 0);
      assert.equal(archive.prepare('SELECT count(*) AS count FROM location_device_state').get().count, 0);
    } finally { archive.close(); }
  } finally { upgraded.close(); }
  assert.throws(() => openDatabase(pub, dir), {message: 'ROOT_MISMATCH'});
});

test('admin consent is a role-local revisioned operation and old grants cannot reopen it', async t => {
  const {service, a, b, p, devices, select, enable} = await fixture(t, 23);
  for (const device of [a, b, p]) service.read(device, baseTime);
  select(a, 0);
  select(p, 0);
  assert.throws(() => changeAdminConsent(service, a, true, 'inactive-primary'), {code: 'LOCATION_SESSION_CHANGED'});
  assert.throws(() => changeAdminConsent(service, b, true, 'secondary-grant'), {code: 'LOCATION_PRIMARY_REQUIRED'});
  assert.throws(() => changeAdminConsent(service, devices.admin, true, 'forged-grant'), {code: 'FORBIDDEN'});
  const initial = enable(a);
  service.upload(a, point(initial), baseTime);

  const grant = changeAdminConsent(service, a, true, 'grant-peng');
  assert.equal(grant.snapshot.own.adminViewAllowed, true);
  assert.equal(grant.snapshot.own.revision, initial.revision + 1);
  assert.equal(grant.snapshot.own.sessionId, initial.sessionId);
  assert.equal(service.read(p, baseTime).own.adminViewAllowed, false);
  assert.equal(service.setAdminViewConsent(a, grant.input, baseTime).own.revision, grant.snapshot.own.revision);
  assert.throws(() => service.setAdminViewConsent(a, {...grant.input, enabled: false}, baseTime), {code: 'IDEMPOTENCY_MISMATCH'});
  assert.throws(() => service.setAdminViewConsent(a, {...grant.input, role: 'ping'}, baseTime), {code: 'INVALID_LOCATION_ADMIN_CONSENT'});
  const revoke = changeAdminConsent(service, b, false, 'revoke-peng', baseTime + 1);
  assert.equal(revoke.snapshot.own.adminViewAllowed, false);
  assert.equal(service.read(p, baseTime + 1).peer.state, 'fresh');
  assert.throws(() => service.setAdminViewConsent(a, grant.input, baseTime + 1), {code: 'LOCATION_REVISION_CHANGED'});

  changeAdminConsent(service, a, true, 'grant-before-close', baseTime + 2);
  service.setConsent(b, {enabled: false, operationId: 'close-entire-share'}, baseTime + 3);
  assert.equal(service.read(a, baseTime + 3).own.adminViewAllowed, false);
  assert.deepEqual(service.read(p, baseTime + 3).peer, {state: 'disabled', point: null});
  assert.equal(enable(a, baseTime + 4).adminViewAllowed, false);
});

test('admin location requires an eligible same-origin web session and returns only permitted fresh points', async t => {
  const {db, service, a, b, p, select, enable, createLocationService} = await fixture(t, 23);
  for (const device of [a, b, p]) service.read(device, baseTime);
  select(a, 0);
  select(p, 0);
  const peng = enable(a);
  const ping = enable(p);
  const admin = await adminClient(db, service, 23);
  await assert.rejects(admin.view('anonymous', true, {origin: admin.headers.origin}), {code: 'ADMIN_UNAUTHENTICATED'});
  await assert.rejects(admin.view('mobile', true, {authorization: 'Bearer synthetic'}), {code: 'FORBIDDEN'});
  await assert.rejects(admin.view('cross-origin', true, {...admin.headers, origin: 'https://other.example.test'}),
    {code: 'ADMIN_ORIGIN_FORBIDDEN'});
  await assert.rejects(admin.view('no-csrf', true, {...admin.headers, 'x-admin-csrf': undefined}), {code: 'ADMIN_CSRF_INVALID'});
  await assert.rejects(admin.request('GET', 'location/view', {cookie: admin.headers.cookie}), {code: 'METHOD_NOT_ALLOWED'});
  await assert.rejects(admin.request('POST', 'location/view?role=peng', admin.headers, {}), {code: 'INVALID_QUERY'});
  await assert.rejects(admin.request('POST', 'location/view', admin.headers, {active: true, viewId: 'extra', role: 'peng'}),
    {code: 'INVALID_LOCATION_VIEW'});
  const coords = {...point(peng), latitude: 4.125, longitude: 6.25};
  service.upload(a, coords, baseTime);
  assert.equal(service.read(p, baseTime).peer.point.latitude, 4.125);
  const denied = await admin.view('two-roles');
  assert.equal(denied.headers['cache-control'], 'no-store');
  assert.deepEqual(denied.body.roles.map(({role, pointState, point, lastCapturedAt}) => [role, pointState, point, lastCapturedAt]),
    [['peng', 'ungranted', null, null], ['ping', 'ungranted', null, null]]);

  changeAdminConsent(service, a, true, 'allow-first');
  const first = (await admin.view('two-roles')).body;
  assert.equal(validateSchema(wire.$defs.adminSnapshot, first, wire), true);
  assert.equal(first.roles[0].primaryDeviceName, a.deviceId);
  assert.equal(first.roles[0].primaryDeviceLastActiveAt, null);
  assert.equal(first.roles[0].pointState, 'fresh');
  assert.equal(first.roles[0].point.latitude, 4.125);
  assert.equal(first.roles[0].point.accuracy, 32.4);
  assert.equal(first.roles[0].point.coordinateSystem, 'WGS84');
  assert.equal(first.roles[1].point, null);
  changeAdminConsent(service, p, true, 'allow-second');
  assert.equal((await admin.view('two-roles')).body.roles[1].pointState, 'waiting');
  const updatedAt = baseTime + 5_000;
  service.upload(a, {...coords, sequence: 2, capturedAt: updatedAt}, updatedAt + 150);
  service.upload(p, point(ping, 1, updatedAt), updatedAt);
  db.prepare('INSERT INTO auth_device_activity(device_id,last_active_at) VALUES (?,?)').run(a.deviceId, updatedAt + 150);
  admin.setTime(updatedAt + 200);
  const updated = (await admin.view('two-roles')).body;
  assert.equal(updated.roles[0].point.capturedAt, updatedAt);
  assert.equal(updated.roles[0].point.receivedAt, updatedAt + 150);
  assert.equal(updated.roles[0].primaryDeviceLastActiveAt, updatedAt + 150);
  assert.equal(updated.roles[1].pointState, 'fresh');
  const restarted = await adminClient(db, createLocationService(db, {ttlSeconds: 300}), 23, updatedAt + 300);
  assert.deepEqual((await restarted.view('restarted')).body.roles.map(role => [role.pointState, role.point]),
    [['unavailable', null], ['unavailable', null]]);
  admin.setTime(updatedAt + 60_001);
  const stale = (await admin.view('two-roles')).body.roles[0];
  assert.equal(stale.pointState, 'stale');
  assert.equal(stale.point, null);
  assert.equal(stale.lastCapturedAt, updatedAt);
  admin.setTime(updatedAt + 300_000);
  const expired = (await admin.view('two-roles')).body.roles[0];
  assert.equal(expired.pointState, 'stale');
  assert.equal(expired.point, null);
  assert.equal(expired.lastCapturedAt, null);
});

test('admin leases are deduplicated, cancel safely, audit once and honor authorization changes on each request', async t => {
  const {db, service, a, b, p, select, enable} = await fixture(t, 23);
  for (const device of [a, b, p]) service.read(device, baseTime);
  select(a, 0);
  select(p, 0);
  const peng = enable(a);
  enable(p);
  service.upload(a, {...point(peng), latitude: 12.375, longitude: 45.625}, baseTime);
  const admin = await adminClient(db, service, 23);
  const own = (device = a, at = baseTime) => service.read(device, at).own;
  await admin.view('no-consent');
  assert.equal(own().viewerActive, false);
  changeAdminConsent(service, a, true, 'allow-admin');
  await admin.view('one', true, {...admin.headers, 'user-agent': 'synthetic-view-marker'});
  await admin.view('two');
  assert.equal(own().viewerActive, true);
  assert.equal(own(p).viewerActive, false);
  const events = await admin.events();
  assert.equal(events.length, 1);
  assert.equal(events[0].actor, 'admin');
  assert.equal(events[0].owner, 'peng');
  assert.equal(events[0].result, 'success');
  assert.equal(events[0].targetId, db.prepare('SELECT session_id FROM admin_web_sessions').get().session_id);
  assert.equal(events[0].userAgent, null);
  assert.doesNotMatch(JSON.stringify(events), /latitude|longitude|accuracy|12\.375|45\.625/);
  assert.equal(db.prepare('SELECT count(*) count FROM read_receipts').get().count, 0);

  assert.deepEqual((await admin.view('one', false)).body, {cancelled: true});
  assert.equal(own().viewerActive, true);
  await assert.rejects(admin.view('one'), {code: 'LOCATION_VIEW_CLOSED'});
  await admin.view('two', false);
  await admin.view('no-consent', false);
  assert.equal(own().viewerActive, false);
  await admin.view('cancel-first', false);
  await assert.rejects(admin.view('cancel-first'), {code: 'LOCATION_VIEW_CLOSED'});
  await admin.view('new-interval');
  assert.equal((await admin.events()).length, 2);
  assert.equal(own(a, baseTime + 59_999).viewerActive, true);
  assert.equal(own(a, baseTime + 60_000).viewerActive, false);

  admin.setTime(baseTime + 60_001);
  await admin.view('new-interval');
  assert.equal(own(a, baseTime + 60_001).viewerActive, true);
  changeAdminConsent(service, a, false, 'withdraw-admin', baseTime + 60_002);
  admin.setTime(baseTime + 60_002);
  assert.equal(own(a, baseTime + 60_002).viewerActive, false);
  assert.equal((await admin.view('new-interval')).body.roles[0].point, null);
  assert.equal(service.read(p, baseTime + 60_002).peer.point.latitude, 12.375);
  changeAdminConsent(service, a, true, 'allow-before-switch', baseTime + 60_002);
  select(b, own(a, baseTime + 60_002).revision);
  assert.equal(own(b, baseTime + 60_002).adminViewAllowed, false);
  assert.throws(() => service.upload(a, point(peng, 2, baseTime + 60_002), baseTime + 60_002), {code: 'LOCATION_PRIMARY_REQUIRED'});
  assert.equal((await admin.view('new-interval')).body.roles[0].point, null);
  enable(b, baseTime + 60_002);
  changeAdminConsent(service, b, true, 'allow-before-rebind', baseTime + 60_002);
  db.prepare('UPDATE auth_installations SET binding_generation=binding_generation+1 WHERE installation_id=?').run(b.installationId);
  assert.equal(own(a, baseTime + 60_002).adminViewAllowed, false);
  assert.equal((await admin.view('new-interval')).body.roles[0].pointState, 'unavailable');

  changeAdminConsent(service, p, true, 'allow-ping-before-expiry', baseTime + 60_002);
  await admin.view('new-interval');
  assert.equal(own(p, baseTime + 60_002).viewerActive, true);
  db.prepare('UPDATE admin_web_sessions SET expires_at=?').run(baseTime + 60_003);
  admin.setTime(baseTime + 60_003);
  await assert.rejects(admin.view('new-interval'), {code: 'ADMIN_UNAUTHENTICATED'});
  assert.equal(own(p, baseTime + 60_003).viewerActive, false);
  const anotherAdmin = await admin.login();
  await admin.view('logout-tab', true, anotherAdmin);
  assert.equal(own(p, baseTime + 60_003).viewerActive, true);
  for (let i = 0; i < 7; i++) await admin.view(`bounded-tab-${i}`, true, anotherAdmin);
  await assert.rejects(admin.view('over-limit', true, anotherAdmin), {code: 'LOCATION_VIEW_LIMIT'});
  await admin.view('bounded-tab-6', false, anotherAdmin);
  await admin.view('over-limit', true, anotherAdmin);
  await admin.request('POST', 'logout', anotherAdmin, {});
  assert.equal(own(p, baseTime + 60_003).viewerActive, false);
});
