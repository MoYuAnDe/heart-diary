import crypto from 'node:crypto';
import {newPasswordCredential} from '../auth/account-security.mjs';
import {fail} from '../auth/authorize.mjs';
import {hash, random} from '../auth/devices.mjs';
import {checkPasswordAttempts, clearPasswordAttempts, passwordMatches, recordPasswordFailure} from '../auth/sessions.mjs';
import {recordAdminEvent} from './audit.mjs';

const cookieName = '__Secure-heartdiary-admin';
const cookieOptions = 'Path=/api/admin/v1/; Secure; HttpOnly; SameSite=Strict';
const secretPattern = /^[a-f0-9]{64}$/;
const sessionSeconds = 3600;
const loginFailureLimit = 5;
const loginFailureWindowMs = 60_000;
const passwordFields = ['currentPassword', 'newPassword', 'confirmPassword'];

function credential(db) {
  return db.prepare("SELECT password_hash,kdf_params FROM credentials WHERE role='admin'").get();
}

function fingerprint(row) {
  return row ? hash(JSON.stringify([row.password_hash, row.kdf_params])) : null;
}

function sessionToken(req) {
  const header = req.headers.cookie;
  if (typeof header !== 'string') return null;
  const matches = header.split(';').map(value => value.trim()).filter(value => value.startsWith(`${cookieName}=`));
  if (matches.length !== 1) return null;
  const token = matches[0].slice(cookieName.length + 1);
  return secretPattern.test(token) ? token : null;
}

function csrfToken(token) {
  return crypto.createHmac('sha256', Buffer.from(token, 'hex')).update('heartdiary-admin-csrf-v1').digest('hex');
}

function sessionResponse(expiresAt, token) {
  return {role: 'admin', adminId: 'admin', csrfToken: token, expiresAt: new Date(expiresAt).toISOString()};
}

function assertOrigin({config, req}) {
  if (!config.adminOrigin || req.headers.origin !== config.adminOrigin) fail(403, 'ADMIN_ORIGIN_FORBIDDEN');
}

function activeSession(db, row, scope, at) {
  return !!row && row.revoked_at === null && row.expires_at > at &&
    row.dataset_epoch === scope.datasetEpoch && row.auth_generation === scope.authGeneration &&
    row.credential_fingerprint === fingerprint(credential(db));
}

export function adminSessionActive(db, admin, at) {
  return admin.role === 'admin' && activeSession(db,
    db.prepare('SELECT * FROM admin_web_sessions WHERE session_id=?').get(admin.sessionId), admin, at);
}

export function authenticateAdmin({db, publication, req, now}) {
  if (req.headers.authorization !== undefined) fail(403, 'FORBIDDEN');
  const token = sessionToken(req);
  if (!token) fail(401, 'ADMIN_UNAUTHENTICATED');
  const row = db.prepare('SELECT * FROM admin_web_sessions WHERE token_hash=?').get(hash(token));
  if (!activeSession(db, row, publication, now())) fail(401, 'ADMIN_UNAUTHENTICATED');
  return {role: 'admin', adminId: 'admin', sessionId: row.session_id, datasetEpoch: row.dataset_epoch,
    authGeneration: row.auth_generation, csrfToken: csrfToken(token), expiresAt: row.expires_at};
}

export function authorizeAdminWrite(context, admin) {
  assertOrigin(context);
  const value = context.req.headers['x-admin-csrf'];
  if (typeof value !== 'string' || !secretPattern.test(value) ||
    !crypto.timingSafeEqual(Buffer.from(value, 'hex'), Buffer.from(admin.csrfToken, 'hex'))) fail(403, 'ADMIN_CSRF_INVALID');
}

function audit(context, event, at) {
  recordAdminEvent(context.db, context.publication, context.meta, event, at);
}

function clearSessionCookie(res) {
  res.setHeader('Set-Cookie', `${cookieName}=; ${cookieOptions}; Max-Age=0`);
}

async function logIn(context) {
  const {db, publication, req, res, now, json, send, assertGate} = context;
  let session;
  try {
    assertOrigin(context);
    if (req.headers.authorization !== undefined) fail(403, 'FORBIDDEN');
    const body = await json(req, 2048);
    assertGate();
    if (!body || typeof body !== 'object' || Array.isArray(body) ||
      Object.keys(body).some(key => key !== 'password' && key !== 'role')) fail(400, 'INVALID_ADMIN_LOGIN');
    if (body.role !== undefined && body.role !== 'admin') fail(403, 'FORBIDDEN');
    if (typeof body.password !== 'string' || !body.password.length || body.password.length > 256) fail(401, 'INVALID_ADMIN_LOGIN');
    const at = now();
    const rate = db.prepare("SELECT count,until FROM admin_login_attempts WHERE key='admin'").get();
    if (rate?.until > at && rate.count >= loginFailureLimit) fail(429, 'ADMIN_LOGIN_THROTTLED');
    const verified = credential(db);
    const passwordValid = passwordMatches(body.password, verified);
    session = db.transaction(() => {
      const latestRate = db.prepare("SELECT count,until FROM admin_login_attempts WHERE key='admin'").get();
      if (latestRate?.until > at && latestRate.count >= loginFailureLimit) fail(429, 'ADMIN_LOGIN_THROTTLED');
      const credentialFingerprint = fingerprint(verified);
      if (!passwordValid || credentialFingerprint !== fingerprint(credential(db))) return null;
      db.prepare("DELETE FROM admin_login_attempts WHERE key='admin'").run();
      const token = random();
      const sessionId = crypto.randomUUID();
      const expiresAt = at + sessionSeconds * 1000;
      db.prepare(`INSERT INTO admin_web_sessions(session_id,token_hash,credential_fingerprint,dataset_epoch,
        auth_generation,created_at,expires_at,revoked_at) VALUES (?,?,?,?,?,?,?,NULL)`).run(
        sessionId, hash(token), credentialFingerprint, publication.datasetEpoch, publication.authGeneration, at, expiresAt);
      audit(context, {eventType: 'ADMIN_LOGIN', actor: 'admin', result: 'success'}, at);
      audit(context, {eventType: 'ADMIN_SESSION_CREATED', actor: 'admin', result: 'success'}, at);
      return {token, expiresAt};
    }).immediate();
    if (!session) fail(401, 'INVALID_ADMIN_LOGIN');
  } catch (error) {
    if (!error.status || error.status >= 500) throw error;
    const at = now();
    db.transaction(() => {
      if (error.status === 401) {
        db.prepare(`INSERT INTO admin_login_attempts(key,count,until) VALUES ('admin',1,?)
          ON CONFLICT(key) DO UPDATE SET count=CASE WHEN until>? THEN count+1 ELSE 1 END,until=excluded.until`)
          .run(at + loginFailureWindowMs, at);
      }
      audit(context, {eventType: 'ADMIN_LOGIN', result: 'failure', reasonCode: error.code}, at);
    }).immediate();
    throw error;
  }
  res.setHeader('Set-Cookie', `${cookieName}=${session.token}; ${cookieOptions}; Max-Age=${sessionSeconds}`);
  send(res, 200, sessionResponse(session.expiresAt, csrfToken(session.token)));
}

function logOut(context) {
  const {db, res, now, send, assertGate} = context;
  assertGate();
  db.transaction(() => {
    const admin = authenticateAdmin(context);
    authorizeAdminWrite(context, admin);
    const at = now();
    db.prepare('UPDATE admin_web_sessions SET revoked_at=? WHERE session_id=?').run(at, admin.sessionId);
    audit(context, {eventType: 'ADMIN_LOGOUT', actor: admin.adminId, result: 'success'}, at);
    audit(context, {eventType: 'ADMIN_SESSION_REVOKED', actor: admin.adminId, result: 'success'}, at);
  }).immediate();
  clearSessionCookie(res);
  send(res, 200, {revoked: true});
}

async function changePassword(context) {
  const {db, req, res, now, json, send, assertGate} = context;
  assertGate();
  const admin = authenticateAdmin(context);
  authorizeAdminWrite(context, admin);
  const event = {eventType:'ADMIN_PASSWORD_CHANGED', actor:admin.adminId, owner:admin.adminId, targetType:'credential'};
  let changed;
  try {
    const body = await json(req, 8192);
    assertGate();
    changed = db.transaction(() => {
      const fresh = authenticateAdmin(context);
      authorizeAdminWrite(context, fresh);
      if (!body || typeof body !== 'object' || Array.isArray(body) ||
        Object.keys(body).length !== passwordFields.length ||
        passwordFields.some(key => !Object.hasOwn(body, key) || typeof body[key] !== 'string') ||
        !body.currentPassword.length || body.currentPassword.length > 256) fail(400, 'INVALID_SECURITY_REQUEST');

      const at = now();
      checkPasswordAttempts(db, 'admin', at);
      if (!passwordMatches(body.currentPassword, credential(db))) {
        recordPasswordFailure(db, 'admin', at);
        audit(context, {...event, result:'failure', reasonCode:'CURRENT_PASSWORD_INVALID'}, at);
        return false;
      }

      const next = newPasswordCredential(db, body);
      db.prepare("UPDATE credentials SET password_hash=?, kdf_params=? WHERE role='admin'").run(next.passwordHash, next.kdfParams);
      const web = db.prepare('UPDATE admin_web_sessions SET revoked_at=? WHERE revoked_at IS NULL').run(at).changes;
      const legacy = db.prepare("UPDATE device_sessions SET revoked_at=? WHERE role='admin' AND revoked_at IS NULL").run(at).changes;
      clearPasswordAttempts(db, 'admin');
      db.prepare("DELETE FROM admin_login_attempts WHERE key='admin'").run();
      if (context.injectTransactionFailure?.()) throw Error('INJECTED_TXN_FAILURE');
      audit(context, {...event, result:'success', after:{revokedSessionCount:web+legacy}}, at);
      return true;
    }).immediate();
  } catch (error) {
    if (error.status < 500) audit(context, {...event, result:'failure', reasonCode:error.code}, now());
    throw error;
  }
  if (!changed) fail(403, 'CURRENT_PASSWORD_INVALID');
  clearSessionCookie(res);
  send(res, 200, {changed:true, reauthenticationRequired:true});
}

export async function serveAdminAuth(context) {
  const {publication, req, res, url, send} = context;
  const action = /^\/api\/admin\/v1\/(login|session|logout|password)$/.exec(url.pathname)?.[1];
  if (!action) return false;
  if (publication.schemaVersion < 20) fail(426, 'SCHEMA_UPGRADE_REQUIRED');
  if (url.search) fail(400, 'INVALID_QUERY');
  if (req.method !== (action === 'session' ? 'GET' : 'POST')) fail(405, 'METHOD_NOT_ALLOWED');
  if (action === 'login') await logIn(context);
  else if (action === 'logout') logOut(context);
  else if (action === 'password') await changePassword(context);
  else {
    const admin = authenticateAdmin(context);
    send(res, 200, sessionResponse(admin.expiresAt, admin.csrfToken));
  }
  return true;
}
