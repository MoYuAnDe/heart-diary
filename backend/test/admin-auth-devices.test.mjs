import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import test from 'node:test';
import Database from 'better-sqlite3';
import {authenticate, login, passwordCredential, seedCredentials} from '../src/auth/sessions.mjs';
import {completeDeviceAuth, createDeviceChallenge, executeInstallationCommand} from '../src/auth/device-binding.mjs';

const origin = 'https://admin.example.test';
const publication = {schemaVersion: 20, datasetEpoch: 'test-epoch', authGeneration: 'test-auth'};
const passwords = {admin: 'synthetic-admin-password', peng: 'synthetic-peng-password', ping: 'synthetic-ping-password'};
const fixtureNow = 1_800_000_000_000;

async function fixture(t) {
  const auth = await import('../src/admin/auth.mjs');
  const {migrateAdminConsole} = await import('../src/db/migrations/019-admin-console.mjs');
  const db = new Database(':memory:');
  t.after(() => db.close());
  db.pragma('foreign_keys = ON');
  db.exec(fs.readFileSync(new URL('../src/db/schema.sql', import.meta.url), 'utf8'));
  migrateAdminConsole(db);
  seedCredentials(db, passwords);
  const clock = {now: fixtureNow};
  function context(path, {method = 'GET', headers = {}, body} = {}) {
    const url = new URL(`/api/admin/v1/${path}`, origin);
    const response = {headers: {}, status: null, body: null};
    const res = {setHeader(name, value) { response.headers[name.toLowerCase()] = value; }};
    return {
      db, publication, url, response, req: {method, headers}, res, now: () => clock.now,
      config: {adminOrigin: origin}, meta: {requestId: 'fixture-request', sourceIp: '127.0.0.1', userAgent: 'fixture'},
      json: async () => body, send: (_res, status, payload) => Object.assign(response, {status, body: payload}),
      assertGate() {},
    };
  }
  async function webLogin() {
    const ctx = context('login', {method: 'POST', headers: {origin}, body: {password: passwords.admin}});
    assert.equal(await auth.serveAdminAuth(ctx), true);
    const cookieHeader = ctx.response.headers['set-cookie'];
    return {response: ctx.response, cookieHeader, cookie: cookieHeader.split(';')[0], csrf: ctx.response.body.csrfToken};
  }
  return {auth, db, clock, context, webLogin};
}

test('Web login uses its own cookie, and mobile bearer sessions have no Web access', async t => {
  const f = await fixture(t);
  const web = await f.webLogin();
  assert.equal(web.response.status, 200);
  assert.equal(web.response.body.role, 'admin');
  assert.match(web.cookieHeader, /^__Secure-heartdiary-admin=[a-f0-9]{64};/);
  assert.match(web.cookieHeader, /; Secure(?:;|$)/);
  assert.match(web.cookieHeader, /; HttpOnly(?:;|$)/);
  assert.match(web.cookieHeader, /; SameSite=Strict(?:;|$)/);
  assert.match(web.cookieHeader, /; Path=\/api\/admin\/v1\/(?:;|$)/);
  assert.doesNotMatch(JSON.stringify(web.response.body), new RegExp(web.cookie.split('=')[1]));
  assert.equal(f.db.prepare('SELECT COUNT(*) count FROM device_sessions').get().count, 0);
  assert.notEqual(f.db.prepare('SELECT token_hash FROM admin_web_sessions').get().token_hash, web.cookie.split('=')[1]);
  for (const role of ['admin', 'peng']) {
    const mobile = login(f.db, {role, password: passwords[role]}, publication, fixtureNow);
    assert.throws(() => f.auth.authenticateAdmin(f.context('session', {headers: {authorization: `Bearer ${mobile.token}`}})), {status: 403});
  }
  assert.equal(f.auth.authenticateAdmin(f.context('session', {headers: {cookie: web.cookie}})).adminId, 'admin');
});

test('Web writes reject a foreign Origin or missing CSRF, and logout revokes the cookie', async t => {
  const f = await fixture(t);
  const {cookie, csrf} = await f.webLogin();
  const logout = headers => f.auth.serveAdminAuth(f.context('logout', {method: 'POST', headers: {cookie, ...headers}}));
  await assert.rejects(logout({origin: 'https://foreign.example.test', 'x-admin-csrf': csrf}), {status: 403, code: 'ADMIN_ORIGIN_FORBIDDEN'});
  await assert.rejects(logout({origin}), {status: 403, code: 'ADMIN_CSRF_INVALID'});
  await logout({origin, 'x-admin-csrf': csrf});
  assert.throws(() => f.auth.authenticateAdmin(f.context('session', {headers: {cookie}})), {status: 401});
  assert.equal(f.db.prepare("SELECT count(*) count FROM admin_audit_events WHERE event_type='ADMIN_LOGOUT' AND result='success'").get().count, 1);
});

test('Web sessions fail at expiry or after a credential change', async t => {
  const f = await fixture(t);
  let web = await f.webLogin();
  f.clock.now = Date.parse(web.response.body.expiresAt);
  assert.throws(() => f.auth.authenticateAdmin(f.context('session', {headers: {cookie: web.cookie}})), {status: 401});
  web = await f.webLogin();
  const credential = passwordCredential('synthetic-new-admin-password');
  f.db.prepare("UPDATE credentials SET password_hash=?,kdf_params=? WHERE role='admin'").run(credential.passwordHash, credential.kdfParams);
  assert.throws(() => f.auth.authenticateAdmin(f.context('session', {headers: {cookie: web.cookie}})), {status: 401});
});

test('ordinary roles are refused and rejected password attempts persist without credentials', async t => {
  const f = await fixture(t);
  const submit = body => f.auth.serveAdminAuth(f.context('login', {method: 'POST', headers: {origin}, body}));
  await assert.rejects(submit({role: 'peng', password: passwords.peng}), {status: 403});
  for (let n = 0; n < 5; n++) await assert.rejects(submit({password: 'synthetic-wrong-password'}), {status: 401});
  await assert.rejects(submit({password: passwords.admin}), {status: 429});
  const rejected = f.db.prepare("SELECT * FROM admin_audit_events WHERE event_type='ADMIN_LOGIN' AND result='failure'").all();
  assert.equal(rejected.length, 7);
  assert.doesNotMatch(JSON.stringify(rejected), /synthetic-(wrong|peng|admin)-password/);
});

function installation(f) {
  const {privateKey, publicKey} = crypto.generateKeyPairSync('ec', {namedCurve: 'prime256v1'});
  const installationId = crypto.randomUUID();
  function challenge(purpose) {
    const key = purpose === 'register' ? {publicKey: publicKey.export({type: 'spki', format: 'der'}).toString('base64'), deviceName: 'Synthetic phone'} : {};
    const issued = createDeviceChallenge(f.db, {installationId, purpose, ...key}, publication, f.clock.now);
    return {challengeId: issued.challengeId, signature: crypto.sign('sha256', Buffer.from(issued.payload, 'base64'), privateKey).toString('base64')};
  }
  function prove(purpose, pairingRequest) {
    return completeDeviceAuth(f.db, challenge(purpose), publication, f.clock.now, {
      pairingRequest, meta: {requestId: 'fixture-app-request', sourceIp: '127.0.0.1', userAgent: 'fixture-app'},
    });
  }
  return {installationId, challenge, prove};
}

async function deviceApi(f) {
  const {serveAdminDevices} = await import('../src/admin/devices.mjs');
  const web = await f.webLogin();
  return async (path, body) => {
    const method = body === undefined ? 'GET' : 'POST';
    const ctx = f.context(path, {method, headers: {cookie: web.cookie, origin, 'x-admin-csrf': web.csrf}, body});
    const admin = f.auth.authenticateAdmin(ctx);
    if (method === 'POST') f.auth.authorizeAdminWrite(ctx, admin);
    assert.equal(await serveAdminDevices(ctx, admin), true);
    assert.equal(ctx.response.status, 200);
    return ctx.response.body;
  };
}

test('only the proven App sees the pairing code and Web binding consumes it atomically', async t => {
  const f = await fixture(t);
  const web = await deviceApi(f);
  const phone = installation(f);
  const pending = phone.prove('register', {deviceModel: 'Synthetic model', androidVersion: '15', appVersion: '1052'});
  assert.match(pending.pairingCode, /^\d{8}$/);
  assert.ok(Date.parse(pending.pairingExpiresAt) > f.clock.now);
  assert.equal(phone.prove('session').pairingCode, undefined);
  const list = await web('devices?state=pending&limit=1');
  assert.equal(list.devices[0].pairingValid, true);
  assert.equal(list.devices[0].deviceModel, 'Synthetic model');
  assert.equal(list.devices[0].androidVersion, '15');
  assert.doesNotMatch(JSON.stringify(list), new RegExp(pending.pairingCode));
  assert.notEqual(f.db.prepare('SELECT code_hash FROM admin_device_pairing').get().code_hash, pending.pairingCode);
  const bind = {targetRole: 'peng', expectedBindingGeneration: 0, pairingCode: pending.pairingCode};
  assert.equal((await web(`devices/${phone.installationId}/bind`, bind)).device.role, 'peng');
  await assert.rejects(web(`devices/${phone.installationId}/bind`, bind), {status: 409});
  const next = phone.prove('session');
  assert.equal(next.role, 'peng');
  const {events} = await web(`devices/${phone.installationId}/history`);
  assert.equal(events.filter(event => event.eventType === 'DEVICE_BOUND' && event.result === 'success').length, 1);
  assert.doesNotMatch(JSON.stringify(events), new RegExp(pending.pairingCode));
});

test('expired codes and repeated failed pairing submissions are rejected until device refresh', async t => {
  const f = await fixture(t);
  const web = await deviceApi(f);
  const phone = installation(f);
  let pending = phone.prove('register', {});
  f.clock.now = Date.parse(pending.pairingExpiresAt);
  const bind = pairingCode => web(`devices/${phone.installationId}/bind`, {targetRole: 'ping', expectedBindingGeneration: 0, pairingCode});
  await assert.rejects(bind(pending.pairingCode), {status: 409, code: 'DEVICE_PAIRING_EXPIRED'});
  pending = phone.prove('session', {});
  const wrong = pending.pairingCode === '00000000' ? '11111111' : '00000000';
  for (let n = 0; n < 5; n++) await assert.rejects(bind(wrong), {status: 403, code: 'DEVICE_PAIRING_INVALID'});
  await assert.rejects(bind(pending.pairingCode), {status: 429, code: 'DEVICE_PAIRING_THROTTLED'});
  assert.equal((await web(`devices/${phone.installationId}`)).device.state, 'pending');
  pending = phone.prove('session', {});
  assert.equal((await bind(pending.pairingCode)).device.role, 'ping');
});

test('a bound member token lasts 30 days but loses access immediately when its scope changes', async t => {
  const f = await fixture(t);
  const web = await deviceApi(f);
  const phone = installation(f);
  const {pairingCode} = phone.prove('register', {});
  await web(`devices/${phone.installationId}/bind`, {targetRole: 'peng', expectedBindingGeneration: 0, pairingCode});
  const member = phone.prove('session');
  const request = {headers: {authorization: `Bearer ${member.token}`}};
  const expiresAt = fixtureNow + 30 * 24 * 60 * 60 * 1000;
  assert.equal(f.db.prepare('SELECT expires_at FROM device_sessions WHERE session_id=?').get(member.sessionId).expires_at, expiresAt);
  assert.equal(authenticate(f.db, request, publication, expiresAt - 1).sessionId, member.sessionId);
  assert.throws(() => authenticate(f.db, request, publication, expiresAt), {status: 401});
  for (const changes of [{datasetEpoch: 'new-dataset'}, {authGeneration: 'new-auth'}]) {
    assert.throws(() => authenticate(f.db, request, {...publication, ...changes}, fixtureNow), {status: 401});
  }
  const admin = login(f.db, {role: 'admin', password: passwords.admin}, publication, fixtureNow);
  executeInstallationCommand(f.db, {headers: {authorization: `Bearer ${admin.token}`}}, publication, {
    installationId: phone.installationId, adminPassword: passwords.admin, expectedBindingGeneration: 1,
  }, 'unbind-installation', fixtureNow + 1, {requestId: 'unbind', sourceIp: '127.0.0.1', userAgent: 'fixture'});
  assert.throws(() => authenticate(f.db, request, publication, fixtureNow + 1), {status: 401});
  assert.equal(phone.prove('session').state, 'unbound');
});

test('Web rebind and revoke invalidate previous device credentials and challenges', async t => {
  const f = await fixture(t);
  const web = await deviceApi(f);
  const phone = installation(f);
  const path = `devices/${phone.installationId}`;
  const pending = phone.prove('register', {});
  await web(`${path}/bind`, {targetRole: 'peng', expectedBindingGeneration: 0, pairingCode: pending.pairingCode});
  const old = phone.prove('session');
  const stale = phone.challenge('session');
  const validBearer = token => authenticate(f.db, {headers: {authorization: `Bearer ${token}`}}, publication, f.clock.now);
  await assert.rejects(web(`${path}/rebind`, {targetRole: 'ping', expectedBindingGeneration: 1, confirmed: false}), {status: 400});
  assert.equal((await web(`${path}/rebind`, {targetRole: 'ping', expectedBindingGeneration: 1, confirmed: true})).device.role, 'ping');
  assert.throws(() => validBearer(old.token), {status: 401});
  assert.throws(() => completeDeviceAuth(f.db, stale, publication, f.clock.now), {status: 401});
  const next = phone.prove('session');
  assert.notEqual(next.deviceId, old.deviceId);
  assert.equal(next.role, 'ping');
  const {sessions} = await web(`${path}/sessions`);
  assert.ok(sessions.some(session => session.sessionId === next.sessionId));
  assert.doesNotMatch(JSON.stringify(sessions), new RegExp(next.token));
  assert.deepEqual(await web(`${path}/sessions/${next.sessionId}/revoke`, {confirmed: true, expectedBindingGeneration: 2}), {revoked: true});
  assert.throws(() => validBearer(next.token), {status: 401});
  const fresh = phone.prove('session');
  await web(`${path}/revoke`, {confirmed: true, expectedBindingGeneration: 2});
  assert.throws(() => validBearer(fresh.token), {status: 401});
  assert.equal(phone.prove('session').state, 'revoked');
});

test('a binding audit write failure rolls back the device and leaves its pairing code usable', async t => {
  const f = await fixture(t);
  const web = await deviceApi(f);
  const phone = installation(f);
  const {pairingCode} = phone.prove('register', {});
  const bind = () => web(`devices/${phone.installationId}/bind`, {targetRole: 'peng', expectedBindingGeneration: 0, pairingCode});
  f.db.exec(`CREATE TEMP TRIGGER fail_binding_event BEFORE INSERT ON admin_audit_events
    WHEN NEW.event_type='DEVICE_BOUND' BEGIN SELECT RAISE(ABORT,'FIXTURE_AUDIT_UNAVAILABLE'); END`);
  await assert.rejects(bind(), /FIXTURE_AUDIT_UNAVAILABLE/);
  const {device} = await web(`devices/${phone.installationId}`);
  assert.equal(device.state, 'pending');
  assert.equal(device.pairingValid, true);
  assert.equal(f.db.prepare('SELECT count(*) count FROM devices').get().count, 0);
  f.db.exec('DROP TRIGGER fail_binding_event');
  assert.equal((await bind()).device.role, 'peng');
});

test('a failed App proof is recorded without its challenge response or a pairing code', async t => {
  const f = await fixture(t);
  const phone = installation(f);
  const challenge = phone.challenge('register');
  const bad = {...challenge, signature: Buffer.from('fixture-invalid-signature').toString('base64')};
  assert.throws(() => completeDeviceAuth(f.db, bad, publication, f.clock.now, {pairingRequest: {}}), {status: 401});
  assert.throws(() => completeDeviceAuth(f.db, challenge, publication, f.clock.now, {pairingRequest: {}}), {status: 401});
  assert.equal(f.db.prepare('SELECT count(*) count FROM admin_device_pairing').get().count, 0);
  const events = f.db.prepare("SELECT * FROM admin_audit_events WHERE event_type='DEVICE_AUTHENTICATED'").all();
  assert.equal(events.length, 2);
  assert.ok(events.every(event => event.result === 'failure' && event.reason_code === 'INVALID_DEVICE_PROOF'));
  assert.ok(!JSON.stringify(events).includes(bad.signature));
  assert.ok(!JSON.stringify(events).includes(challenge.challengeId));
});
