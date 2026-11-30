import {fail, idValid} from '../auth/authorize.mjs';
import {
  checkInstallationPairing, findInstallation, installationPairingValid, projectInstallation,
  readInstallationPairing, transitionInstallation,
} from '../auth/device-binding.mjs';
import {authenticateAdmin, authorizeAdminWrite} from './auth.mjs';
import {readAdminEvents, recordAdminEvent} from './audit.mjs';

const states = ['pending', 'bound', 'unbound', 'revoked'];
const roles = ['peng', 'ping'];
const transitions = {bind: 'bind-installation', rebind: 'bind-installation', revoke: 'revoke-installation', 'reset-lock': 'reset-app-lock'};
const eventTypes = {bind: 'DEVICE_BOUND', rebind: 'DEVICE_REBOUND', revoke: 'DEVICE_REVOKED',
  'reset-lock': 'DEVICE_LOCK_RESET_GRANTED', 'revoke-session': 'DEVICE_SESSION_REVOKED'};
const bindingHistory = ['DEVICE_BOUND', 'DEVICE_REBOUND', 'DEVICE_UNBOUND', 'DEVICE_REVOKED', 'DEVICE_LOCK_RESET_GRANTED', 'LOCATION_PRIMARY_CHANGED'];
const effectiveState = "CASE WHEN i.state='bound' AND COALESCE(d.status,'')<>'active' THEN 'revoked' ELSE i.state END";
const iso = value => value == null ? null : new Date(value).toISOString();

function pageQuery(params, extra = []) {
  for (const key of params.keys()) {
    if (!['limit', 'offset', ...extra].includes(key) || params.getAll(key).length !== 1) fail(400, 'INVALID_QUERY');
  }
  const limit = params.get('limit') ?? '30';
  const offset = params.get('offset') ?? '0';
  if (!/^[1-9][0-9]{0,2}$/.test(limit) || Number(limit) > 100 ||
    !/^(0|[1-9][0-9]{0,6})$/.test(offset) || Number(offset) > 1_000_000) fail(400, 'INVALID_QUERY');
  return {limit: Number(limit), offset: Number(offset)};
}

function deviceView(db, publication, installation, now, location) {
  const device = projectInstallation(db, installation);
  const pairing = readInstallationPairing(db, installation.installation_id);
  const pairingValid = device.state !== 'bound' && installationPairingValid(pairing, installation, publication, now);
  return {...device, deviceModel: pairing?.device_model ?? null, androidVersion: pairing?.android_version ?? null,
    appVersion: pairing?.app_version ?? null, pairingExpiresAt: pairing?.code_hash ? iso(pairing.expires_at) : null,
    pairingValid, ...(location ? {location: location.adminStatus(device, now)} : {})};
}

function readDevices(context) {
  const {db, publication, url, now} = context;
  const params = url.searchParams;
  const {limit, offset} = pageQuery(params, ['state', 'role']);
  const state = params.get('state');
  const role = params.get('role');
  if (state !== null && !states.includes(state) || role !== null && !roles.includes(role)) fail(400, 'INVALID_QUERY');
  const rows = db.prepare(`SELECT i.* FROM auth_installations i LEFT JOIN devices d ON d.device_id=i.current_device_id
    WHERE (? IS NULL OR (${effectiveState})=?) AND (? IS NULL OR (d.status='active' AND d.role=? AND i.state='bound'))
    ORDER BY i.created_at DESC,i.installation_id LIMIT ? OFFSET ?`).all(state, state, role, role, limit+1, offset);
  const at = now();
  return {devices: rows.slice(0, limit).map(row => deviceView(db, publication, row, at, context.location)), hasMore: rows.length > limit};
}

function readSessions(context, installation) {
  const {db, publication, url, now} = context;
  const {limit, offset} = pageQuery(url.searchParams);
  const rows = db.prepare(`WITH installation_devices AS (
    SELECT current_device_id AS device_id FROM auth_installations WHERE installation_id=?
    UNION SELECT device_id FROM admin_audit_events WHERE installation_id=? AND result='success'
      AND event_type IN ('DEVICE_BOUND','DEVICE_REBOUND','DEVICE_UNBOUND','DEVICE_REVOKED')
    UNION SELECT json_extract(before_json,'$.previousDeviceId') FROM admin_audit_events
      WHERE installation_id=? AND result='success' AND event_type IN ('DEVICE_REBOUND','DEVICE_UNBOUND','DEVICE_REVOKED')
  ) SELECT s.session_id,s.device_id,s.role,s.session_generation,s.expires_at,s.revoked_at,
    s.dataset_epoch,s.auth_generation,d.status AS device_status,
    (SELECT occurred_at FROM admin_audit_events WHERE target_type='device_session' AND target_id=s.session_id
      AND event_type='DEVICE_SESSION_CREATED' AND result='success' ORDER BY seq DESC LIMIT 1) AS created_at
  FROM device_sessions s JOIN devices d ON d.device_id=s.device_id
  WHERE s.device_id IN (SELECT device_id FROM installation_devices)
  ORDER BY s.expires_at DESC,s.session_id LIMIT ? OFFSET ?`).all(
    installation.installation_id, installation.installation_id, installation.installation_id, limit+1, offset);
  const at = now();
  const sessions = rows.slice(0, limit).map(row => {
    const invalidated = row.revoked_at !== null || row.device_status !== 'active' ||
      row.dataset_epoch !== publication.datasetEpoch || row.auth_generation !== publication.authGeneration;
    return {sessionId: row.session_id, deviceId: row.device_id, role: row.role, sessionGeneration: row.session_generation,
      createdAt: iso(row.created_at), expiresAt: iso(row.expires_at), revokedAt: iso(row.revoked_at),
      status: invalidated ? 'revoked' : row.expires_at <= at ? 'expired' : 'active'};
  });
  return {sessions, hasMore: rows.length > limit};
}

function validateCommand(action, body) {
  const keys = ['expectedBindingGeneration'];
  if (action === 'bind' || action === 'rebind') keys.push('targetRole');
  keys.push(action === 'bind' ? 'pairingCode' : 'confirmed');
  if (!body || typeof body !== 'object' || Array.isArray(body) || Object.keys(body).length !== keys.length ||
    keys.some(key => !Object.hasOwn(body, key)) || !Number.isSafeInteger(body.expectedBindingGeneration) ||
    body.expectedBindingGeneration < 0) fail(400, 'INVALID_DEVICE_REQUEST');
  if (keys.includes('targetRole') && !roles.includes(body.targetRole)) fail(403, 'FORBIDDEN');
  if (action === 'bind' ? typeof body.pairingCode !== 'string' || !/^\d{8}$/.test(body.pairingCode) : body.confirmed !== true) {
    fail(400, 'INVALID_DEVICE_REQUEST');
  }
}

function commandEvent(context, admin, action, installationId, {result, reasonCode, owner, deviceId, targetId}, at) {
  recordAdminEvent(context.db, context.publication, context.meta, {eventType: eventTypes[action], actor: admin.adminId,
    installationId, targetType: action === 'revoke-session' ? 'device_session' : 'installation',
    targetId: targetId ?? installationId, owner, deviceId, result, reasonCode}, at);
}

async function mutateDevice(context, admin, installationId, action, sessionId) {
  const {db, publication, req, now, json, assertGate, meta} = context;
  let result;
  try {
    const body = await json(req, 2048);
    assertGate();
    result = db.transaction(() => {
      const fresh = authenticateAdmin(context);
      authorizeAdminWrite(context, fresh);
      validateCommand(action, body);
      const installation = findInstallation(db, installationId);
      if (!installation) fail(404, 'INSTALLATION_NOT_FOUND');
      if (installation.binding_generation !== body.expectedBindingGeneration) fail(409, 'BINDING_CHANGED');
      const at = now();
      const before = projectInstallation(db, installation);
      if (action === 'revoke-session') {
        if (before.state !== 'bound') fail(409, 'INSTALLATION_NOT_BOUND');
        const row = db.prepare('SELECT role,revoked_at FROM device_sessions WHERE device_id=? AND session_id=?').get(before.deviceId, sessionId);
        if (!row) fail(404, 'DEVICE_SESSION_NOT_FOUND');
        if (row.revoked_at === null) {
          db.prepare('UPDATE device_sessions SET revoked_at=? WHERE session_id=?').run(at, sessionId);
          commandEvent(context, fresh, action, installationId, {result: 'success', owner: row.role,
            deviceId: before.deviceId, targetId: sessionId}, at);
        }
        return {revoked: true};
      }
      if (action === 'bind') {
        if (before.state === 'bound') fail(409, 'INSTALLATION_ALREADY_BOUND');
        const failure = checkInstallationPairing(db, installation, publication, at, body.pairingCode);
        if (failure) {
          commandEvent(context, fresh, action, installationId, {result: 'failure', reasonCode: failure.code,
            owner: body.targetRole}, at);
          return {failure};
        }
      }
      if (action === 'rebind') {
        if (before.state !== 'bound') fail(409, 'INSTALLATION_NOT_BOUND');
        if (before.role === body.targetRole) fail(409, 'INSTALLATION_ROLE_UNCHANGED');
      }
      if (action === 'revoke' && installation.state === 'revoked') fail(409, 'INSTALLATION_ALREADY_REVOKED');
      transitionInstallation(db, publication, installation, transitions[action], body.targetRole, at, fresh.adminId, meta);
      return {device: deviceView(db, publication, findInstallation(db, installationId), at, context.location)};
    }).immediate();
  } catch (error) {
    if (error.status && error.status < 500) {
      commandEvent(context, admin, action, installationId, {result: 'failure', reasonCode: error.code, targetId: sessionId}, now());
    }
    throw error;
  }
  if (result.failure) fail(result.failure.status, result.failure.code);
  return result;
}

export async function serveAdminDevices(context, admin) {
  const {db, publication, req, res, url, now, send} = context;
  const match = /^\/api\/admin\/v1\/devices(?:\/([A-Za-z0-9_-]{1,80})(?:\/(bind|rebind|revoke|reset-lock|sessions|history|location-primary)(?:\/([A-Za-z0-9_-]{1,80})\/revoke)?)?)?$/.exec(url.pathname);
  if (!match) return false;
  if (admin?.role !== 'admin') fail(403, 'FORBIDDEN');
  if (publication.schemaVersion < 20) fail(426, 'SCHEMA_UPGRADE_REQUIRED');
  const [, installationId, route, sessionId] = match;
  if (sessionId && (route !== 'sessions' || !idValid(sessionId))) fail(404, 'NOT_FOUND');
  const action = sessionId ? 'revoke-session' : route;
  const write = Object.hasOwn(eventTypes, action) || action === 'location-primary';
  if (req.method !== (write ? 'POST' : 'GET')) fail(405, 'METHOD_NOT_ALLOWED');
  let payload;
  if (action === 'location-primary') {
    if (!context.location) fail(426, 'SCHEMA_UPGRADE_REQUIRED');
    if (url.search) fail(400, 'INVALID_QUERY');
    const body = await context.json(req, 2048);
    const fresh = context.reauthorize();
    const at = now();
    context.location.setPrimary(installationId, body, at, event => recordAdminEvent(db, publication, context.meta,
      {eventType: 'LOCATION_PRIMARY_CHANGED', actor: fresh.adminId, owner: event.role, deviceId: event.deviceId,
        installationId, targetType: 'location_primary', targetId: event.role, result: 'success',
        before: event.before, after: event.after}, at));
    payload = {device: deviceView(db, publication, findInstallation(db, installationId), at, context.location)};
  } else if (write) {
    if (url.search) fail(400, 'INVALID_QUERY');
    payload = await mutateDevice(context, admin, installationId, action, sessionId);
  } else if (!installationId) payload = readDevices(context);
  else {
    const installation = findInstallation(db, installationId);
    if (!installation) fail(404, 'INSTALLATION_NOT_FOUND');
    if (action === 'sessions') payload = readSessions(context, installation);
    else if (action === 'history') payload = readAdminEvents(db, url.searchParams, {installationId, eventTypes: bindingHistory});
    else {
      if (url.search) fail(400, 'INVALID_QUERY');
      payload = {device: deviceView(db, publication, installation, now(), context.location)};
    }
  }
  send(res, 200, payload);
  return true;
}
