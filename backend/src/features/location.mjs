import {randomUUID} from 'node:crypto';
import {adminSessionActive} from '../admin/auth.mjs';
import {fail, idValid} from '../auth/authorize.mjs';
import {requestHash} from '../commands/canonical.mjs';

const roles = ['peng', 'ping'];
const peerOf = role => role === 'peng' ? 'ping' : 'peng';
const viewerLeaseMs = 60_000;
const maxAdminViewTabs = 8;
const maxClosedAdminViews = 32;
const futureToleranceMs = 5_000;
const emptyRole = Object.freeze({primary_device_id: null, revision: 0, generation: 0, enabled: 0,
  disabled_at: null, session_id: null, last_sequence: 0, last_captured_at: null});
const isInteger = (value, min, max = Number.MAX_SAFE_INTEGER) => Number.isSafeInteger(value) && value >= min && value <= max;
const inRange = (value, min, max) => Number.isFinite(value) && value >= min && value <= max;
function exactFields(body, required, optional = []) {
  return !!body && typeof body === 'object' && !Array.isArray(body) &&
    required.every(key => Object.hasOwn(body, key)) &&
    Object.keys(body).every(key => required.includes(key) || optional.includes(key));
}

export function createLocationService(db, {ttlSeconds = 86400} = {}) {
  const ttlMs = ttlSeconds * 1000;
  // Schemas 22–24 retain their original in-memory location policy.
  const points = new Map();
  const viewers = new Map();
  const adminViewers = new Map();
  const adminViewSupported = db.pragma('table_info(location_role_state)').some(column => column.name === 'admin_view_allowed');
  const getState = db.prepare('SELECT * FROM location_role_state WHERE role=?');
  const ensureState = db.prepare('INSERT OR IGNORE INTO location_role_state(role) VALUES (?)');
  const persistent = !!db.prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name='location_last_points'").get();
  // Keep legacy revocations and invalidated grants effective across the policy change.
  const adminPermission = control => !!(control.admin_view_allowed || persistent && !control.last_admin_view_operation_id);
  const adminAllowed = (control, primary) =>
    !!(control.enabled && control.session_id && primary?.consented && adminPermission(control));
  const getPoint = persistent ? db.prepare(`SELECT generation, session_id AS sessionId, sequence, latitude, longitude,
    coordinate_system AS coordinateSystem, accuracy, captured_at AS capturedAt, received_at AS receivedAt,
    interval_seconds AS intervalSeconds FROM location_last_points WHERE role=?`) : null;
  const setPoint = persistent ? db.prepare(`INSERT INTO location_last_points
    (role,device_id,session_id,generation,sequence,latitude,longitude,coordinate_system,accuracy,captured_at,received_at,interval_seconds)
    VALUES (?,?,?,?,?,?,?,'WGS84',?,?,?,?) ON CONFLICT(role) DO UPDATE SET
    device_id=excluded.device_id,session_id=excluded.session_id,generation=excluded.generation,sequence=excluded.sequence,
    latitude=excluded.latitude,longitude=excluded.longitude,coordinate_system=excluded.coordinate_system,
    accuracy=excluded.accuracy,captured_at=excluded.captured_at,received_at=excluded.received_at,
    interval_seconds=excluded.interval_seconds`) : null;
  const latestPoint = role => persistent ? getPoint.get(role) : points.get(role);
  const deviceQuery = `SELECT i.installation_id, i.binding_generation, i.device_name,
    NULLIF(MAX(COALESCE(i.last_active_at,0),COALESCE(a.last_active_at,0)),0) AS last_active_at,
    d.device_id, d.role, p.device_model, l.consented, l.last_close_operation_id FROM auth_installations i
    JOIN devices d ON d.device_id=i.current_device_id AND d.status='active'
    LEFT JOIN location_device_state l ON l.device_id=d.device_id
    LEFT JOIN auth_device_activity a ON a.device_id=d.device_id
    LEFT JOIN admin_device_pairing p ON p.installation_id=i.installation_id
    WHERE i.state='bound' AND `;
  const installation = db.prepare(`${deviceQuery}i.installation_id=?`);
  const boundDevice = db.prepare(`${deviceQuery}d.device_id=? AND d.role=?`);
  const viewerSession = db.prepare(`SELECT 1 FROM device_sessions s
    JOIN devices d ON d.device_id=s.device_id AND d.role=s.role AND d.status='active'
    JOIN auth_installations i ON i.current_device_id=d.device_id AND i.state='bound'
    WHERE s.session_id=? AND s.role=? AND s.dataset_epoch=? AND s.auth_generation=?
    AND s.revoked_at IS NULL AND s.expires_at>?`);
  const state = role => getState.get(role) ?? emptyRole;

  function forgetPoint(role) {
    clearTimeout(points.get(role)?.expires);
    points.delete(role);
  }

  function requireBound(ctx) {
    if (!roles.includes(ctx.role)) fail(403, 'FORBIDDEN');
    const device = boundDevice.get(ctx.deviceId, ctx.role);
    if (!device) fail(401, 'DEVICE_BINDING_REQUIRED');
    return device;
  }

  function prune(at) {
    for (const [role, point] of points) {
      const control = state(role);
      if (at - point.capturedAt >= ttlMs || at - point.receivedAt >= ttlMs ||
          !control.enabled || control.session_id !== point.sessionId) forgetPoint(role);
    }
    for (const [id, viewer] of viewers) {
      if (viewer.until <= at || !viewerSession.get(id, viewer.role, viewer.datasetEpoch, viewer.authGeneration, at)) viewers.delete(id);
    }
    for (const [id, viewer] of adminViewers) {
      for (const [tabId, until] of viewer.tabs) {
        if (until <= at) viewer.tabs.delete(tabId);
      }
      for (const [tabId, until] of viewer.closed) {
        if (until <= at) viewer.closed.delete(tabId);
      }
      if (!viewer.tabs.size) viewer.revisions.clear();
      if ((!viewer.tabs.size && !viewer.closed.size) || !adminSessionActive(db, viewer.admin, at)) adminViewers.delete(id);
    }
  }

  function viewPoint(role, control, at) {
    if (!control.enabled) return {state: control.disabled_at === null ? 'waiting' : 'disabled', point: null};
    const record = latestPoint(role);
    if (!record || record.sessionId !== control.session_id || !boundDevice.get(control.primary_device_id, role)?.consented) {
      return {state: 'waiting', point: null};
    }
    const {capturedAt, receivedAt, latitude, longitude, accuracy, intervalSeconds} = record;
    const stale = at - capturedAt > Math.max(60_000, intervalSeconds * 3000);
    return {state: stale ? 'stale' : 'fresh', point: {capturedAt, receivedAt, latitude, longitude,
      accuracy, intervalSeconds, coordinateSystem: record.coordinateSystem ?? 'WGS84'}};
  }

  function snapshot(ctx, at) {
    prune(at);
    const control = state(ctx.role);
    const main = boundDevice.get(control.primary_device_id, ctx.role);
    const device = boundDevice.get(ctx.deviceId, ctx.role);
    const primary = main?.device_id === ctx.deviceId;
    const peerRole = peerOf(ctx.role);
    const own = viewPoint(ctx.role, control, at);
    const adminViewAllowed = adminAllowed(control, main);
    const adminViewing = adminViewAllowed &&
      [...adminViewers.values()].some(viewer => viewer.revisions.get(ctx.role) === control.revision);
    return {serverTime: at, pointRetentionSeconds: ttlSeconds, ...(persistent ? {persistentLastPoint:true} : {}), own: {primary,
      primaryDeviceName: main?.device_name ?? main?.device_model ?? null,
      ...(persistent ? {canClaimPrimary:control.primary_device_id===null&&control.disabled_at===null} : {}),
      enabled: !!control.enabled, consented: !!device?.consented, revision: control.revision, generation: control.generation,
      ...(adminViewSupported ? {adminViewAllowed} : {}),
      sessionId: primary ? control.session_id : null, lastSequence: primary ? control.last_sequence : 0,
      viewerActive: control.enabled === 1 && (adminViewing || [...viewers.values()].some(viewer => viewer.role === peerRole)),
      pointState: own.state, point: own.point}, peer: viewPoint(peerRole, state(peerRole), at)};
  }

  function read(ctx, at) {
    const device = requireBound(ctx);
    if (device.consented === null) db.prepare('INSERT OR IGNORE INTO location_device_state(device_id) VALUES (?)').run(ctx.deviceId);
    return snapshot(ctx, at);
  }

  function setConsent(ctx, body, at) {
    if (!exactFields(body, ['enabled'], ['expectedRevision','operationId',...(persistent ? ['claimPrimary'] : [])]) ||
        (Object.hasOwn(body,'claimPrimary') && (body.claimPrimary !== true || !body.enabled)) || typeof body.enabled !== 'boolean' ||
        ((body.enabled || Object.hasOwn(body, 'expectedRevision')) && !isInteger(body.expectedRevision, 0)) ||
        (body.enabled ? Object.hasOwn(body, 'operationId') : !idValid(body.operationId))) {
      fail(400, 'INVALID_LOCATION_CONSENT');
    }
    const changed = db.transaction(() => {
      const device = requireBound(ctx);
      const control = state(ctx.role);
      if (!body.enabled) {
        if (device.last_close_operation_id === body.operationId) return false;
        db.prepare(`INSERT INTO location_device_state(device_id,last_close_operation_id) VALUES (?,?)
          ON CONFLICT(device_id) DO UPDATE SET last_close_operation_id=excluded.last_close_operation_id`)
          .run(ctx.deviceId, body.operationId);
        if (!control.enabled && control.disabled_at !== null) return false;
        ensureState.run(ctx.role);
        db.prepare(`UPDATE location_role_state SET enabled=0, disabled_at=?, revision=revision+1,
          session_id=NULL, last_sequence=0, last_captured_at=NULL WHERE role=?`).run(at, ctx.role);
        db.prepare('UPDATE location_device_state SET consented=0 WHERE device_id IN (SELECT device_id FROM devices WHERE role=?)').run(ctx.role);
        return true;
      }
      const claim = persistent && body.claimPrimary === true && control.primary_device_id === null && control.disabled_at === null;
      if ((!claim && ctx.deviceId !== control.primary_device_id) || device.consented === null) fail(403, 'LOCATION_PRIMARY_REQUIRED');
      if (control.revision !== body.expectedRevision) fail(409, 'LOCATION_REVISION_CHANGED');
      if (claim) {
        ensureState.run(ctx.role);
        db.prepare('UPDATE location_role_state SET primary_device_id=?, generation=generation+1 WHERE role=?').run(ctx.deviceId,ctx.role);
      }
      if (control.enabled && device.consented && control.session_id) return false;
      db.prepare('UPDATE location_device_state SET consented=1 WHERE device_id=?').run(ctx.deviceId);
      db.prepare(`UPDATE location_role_state SET enabled=1, disabled_at=NULL, revision=revision+1,
        session_id=?, last_sequence=0, last_captured_at=NULL WHERE role=?`).run(randomUUID(), ctx.role);
      return true;
    }).immediate();
    if (changed) forgetPoint(ctx.role);
    return {...snapshot(ctx, at), ...(!body.enabled ? {closeOperationId: body.operationId} : {})};
  }

  function setView(ctx, body, at) {
    requireBound(ctx);
    if (!exactFields(body, ['active']) || typeof body.active !== 'boolean') fail(400, 'INVALID_LOCATION_VIEW');
    if (body.active) viewers.set(ctx.sessionId, {until: at + viewerLeaseMs, role: ctx.role,
      datasetEpoch: ctx.datasetEpoch, authGeneration: ctx.authGeneration});
    else viewers.delete(ctx.sessionId);
    return snapshot(ctx, at);
  }

  function setAdminViewConsent(ctx, body, at) {
    if (!adminViewSupported) fail(426, 'SCHEMA_UPGRADE_REQUIRED');
    if (!exactFields(body, ['enabled', 'expectedRevision', 'operationId']) || typeof body.enabled !== 'boolean' ||
        !isInteger(body.expectedRevision, 0) || !idValid(body.operationId)) fail(400, 'INVALID_LOCATION_ADMIN_CONSENT');
    db.transaction(() => {
      const device = requireBound(ctx);
      const control = state(ctx.role);
      const digest = requestHash('POST', '/api/v2/location/admin-view-consent',
        {deviceId: ctx.deviceId, datasetEpoch: ctx.datasetEpoch, authGeneration: ctx.authGeneration, body});
      if (control.last_admin_view_operation_id === body.operationId) {
        if (control.last_admin_view_operation_hash !== digest) fail(409, 'IDEMPOTENCY_MISMATCH');
        return;
      }
      if (control.revision !== body.expectedRevision) fail(409, 'LOCATION_REVISION_CHANGED');
      if (body.enabled) {
        if (control.primary_device_id !== ctx.deviceId) fail(403, 'LOCATION_PRIMARY_REQUIRED');
        if (!control.enabled || !device.consented || !control.session_id) fail(409, 'LOCATION_SESSION_CHANGED');
      }
      ensureState.run(ctx.role);
      db.prepare(`UPDATE location_role_state SET admin_view_allowed=?, revision=revision+?,
        last_admin_view_operation_id=?, last_admin_view_operation_hash=? WHERE role=?`)
        .run(Number(body.enabled), Number(body.enabled !== adminPermission(control)), body.operationId, digest, ctx.role);
    }).immediate();
    return snapshot(ctx, at);
  }

  function adminCard(role, control, main, allowed, at) {
    const card = {role, primaryDeviceName: main?.device_name ?? main?.device_model ?? null,
      primaryDeviceLastActiveAt: main?.last_active_at ?? null, enabled: !!control.enabled, adminViewAllowed: allowed,
      pointState: persistent && adminPermission(control) ? 'waiting' : 'ungranted', point: null, lastCapturedAt: null};
    if (!control.enabled && control.disabled_at !== null) card.pointState = 'disabled';
    else if (!main && control.generation > 0) card.pointState = 'unavailable';
    else if (allowed) {
      const {state: pointState, point} = viewPoint(role, control, at);
      const capturedAt = control.last_captured_at;
      const retained = capturedAt !== null && (persistent || at - capturedAt < ttlMs);
      card.lastCapturedAt = retained ? capturedAt : null;
      card.pointState = capturedAt === null || point ? pointState : retained ? 'unavailable' : 'stale';
      if (pointState === 'fresh' || persistent && pointState === 'stale') card.point = point;
    }
    return card;
  }

  function setAdminView(admin, body, at, recordAudit) {
    if (!adminViewSupported) fail(426, 'SCHEMA_UPGRADE_REQUIRED');
    if (!exactFields(body, ['active', 'viewId']) || typeof body.active !== 'boolean' || !idValid(body.viewId)) {
      fail(400, 'INVALID_LOCATION_VIEW');
    }
    const {sessionId, role, datasetEpoch, authGeneration} = admin;
    if (!adminSessionActive(db, admin, at)) fail(401, 'ADMIN_UNAUTHENTICATED');
    prune(at);
    const viewer = adminViewers.get(sessionId) ?? {admin: {sessionId, role, datasetEpoch, authGeneration},
      tabs: new Map(), closed: new Map(), revisions: new Map()};
    if (!body.active) {
      viewer.tabs.delete(body.viewId);
      if (!viewer.tabs.size) viewer.revisions.clear();
      viewer.closed.delete(body.viewId);
      viewer.closed.set(body.viewId, at + viewerLeaseMs);
      if (viewer.closed.size > maxClosedAdminViews) viewer.closed.delete(viewer.closed.keys().next().value);
      adminViewers.set(sessionId, viewer);
      return {cancelled: true};
    }
    if (viewer.closed.has(body.viewId)) fail(409, 'LOCATION_VIEW_CLOSED');
    if (!viewer.tabs.has(body.viewId) && viewer.tabs.size >= maxAdminViewTabs) fail(429, 'LOCATION_VIEW_LIMIT');

    const revisions = new Map();
    const cards = db.transaction(() => {
      if (!adminSessionActive(db, admin, at)) fail(401, 'ADMIN_UNAUTHENTICATED');
      return roles.map(role => {
        const control = state(role);
        const main = boundDevice.get(control.primary_device_id, role);
        const allowed = adminAllowed(control, main);
        if (allowed) {
          if (viewer.revisions.get(role) !== control.revision) recordAudit(role);
          revisions.set(role, control.revision);
        }
        return adminCard(role, control, main, allowed, at);
      });
    }).immediate();
    viewer.tabs.set(body.viewId, at + viewerLeaseMs);
    viewer.revisions = revisions;
    adminViewers.set(sessionId, viewer);
    return {serverTime: at, roles: cards};
  }

  function upload(ctx, body, at) {
    const fields = ['generation','sessionId','sequence','capturedAt','latitude','longitude','accuracy','intervalSeconds'];
    if (!exactFields(body, fields) || !isInteger(body.generation, 0) || !idValid(body.sessionId) ||
        !isInteger(body.sequence, 1) || !isInteger(body.capturedAt, 1) || body.capturedAt > at + futureToleranceMs ||
        at - body.capturedAt >= ttlMs || !inRange(body.latitude, -90, 90) || !inRange(body.longitude, -180, 180) ||
        !inRange(body.accuracy, 0, 100_000) || !isInteger(body.intervalSeconds, 15, 900)) fail(400, 'INVALID_LOCATION_POINT');
    const accepted = db.transaction(() => {
      const device = requireBound(ctx);
      const control = state(ctx.role);
      if (control.primary_device_id !== ctx.deviceId) fail(403, 'LOCATION_PRIMARY_REQUIRED');
      if (!control.enabled || !device.consented || control.generation !== body.generation ||
          control.session_id !== body.sessionId) fail(409, 'LOCATION_SESSION_CHANGED');
      const current = latestPoint(ctx.role);
      if (body.sequence === control.last_sequence && current && fields.every(key => body[key] === current[key])) return false;
      if (body.sequence <= control.last_sequence || body.capturedAt <= control.last_captured_at) fail(409, 'LOCATION_POINT_OUT_OF_ORDER');
      db.prepare('UPDATE location_role_state SET last_sequence=?, last_captured_at=? WHERE role=?').run(body.sequence, body.capturedAt, ctx.role);
      setPoint?.run(ctx.role,ctx.deviceId,body.sessionId,body.generation,body.sequence,body.latitude,body.longitude,
        body.accuracy,body.capturedAt,at,body.intervalSeconds);
      return true;
    }).immediate();
    if (accepted && !persistent) {
      forgetPoint(ctx.role);
      const expires = setTimeout(() => points.delete(ctx.role), ttlMs - Math.max(0, at - body.capturedAt)).unref();
      points.set(ctx.role, {...body, receivedAt: at, expires});
    }
    return snapshot(ctx, at);
  }

  function setPrimary(installationId, body, at, recordAudit) {
    if (!exactFields(body, ['role','expectedBindingGeneration','expectedRevision']) || !roles.includes(body.role) ||
        !isInteger(body.expectedBindingGeneration, 0) || !isInteger(body.expectedRevision, 0)) fail(400, 'INVALID_LOCATION_PRIMARY');
    const {changed, deviceId} = db.transaction(() => {
      const target = installation.get(installationId);
      if (!target || target.role !== body.role || target.consented === null) fail(409, 'LOCATION_DEVICE_INELIGIBLE');
      if (target.binding_generation !== body.expectedBindingGeneration) fail(409, 'BINDING_CHANGED');
      const control = state(target.role);
      if (control.revision !== body.expectedRevision) fail(409, 'LOCATION_REVISION_CHANGED');
      if (control.primary_device_id === target.device_id) return {changed: false, deviceId: target.device_id};
      ensureState.run(target.role);
      db.prepare(`UPDATE location_role_state SET primary_device_id=?, revision=revision+1, generation=generation+1,
        session_id=?, last_sequence=0, last_captured_at=NULL WHERE role=?`)
        .run(target.device_id, control.enabled && target.consented ? randomUUID() : null, target.role);
      recordAudit?.({role: target.role, deviceId: target.device_id,
        before: {deviceId: control.primary_device_id, revision: control.revision},
        after: {deviceId: target.device_id, revision: control.revision + 1}});
      return {changed: true, deviceId: target.device_id};
    }).immediate();
    if (changed) forgetPoint(body.role);
    return adminStatus({deviceId, role: body.role}, at);
  }

  function adminStatus(device, at) {
    const bound = boundDevice.get(device.deviceId, device.role);
    const control = state(device.role);
    const primary = !!bound && control.primary_device_id === device.deviceId;
    const last = primary ? control.last_captured_at : null;
    return {supported: !!bound && bound.consented !== null, primary, enabled: !!control.enabled,
      disabled: control.disabled_at !== null,
      consented: !!bound?.consented, revision: control.revision,
      lastUpdatedAt: last !== null && at - last < ttlMs ? new Date(last).toISOString() : null};
  }

  return {read, setConsent, setView, setAdminViewConsent, setAdminView, upload, setPrimary, adminStatus, prune};
}
