import {fail} from '../auth/authorize.mjs';
import {hash} from '../auth/devices.mjs';
import {readAvailableAndroidRelease} from '../updates/android.mjs';
import {locationAdminViewSchemaVersion} from '../db/migrations/023-location-admin-view.mjs';
import {authenticateAdmin, authorizeAdminWrite, serveAdminAuth} from './auth.mjs';
import {readAdminDeletions, readAdminEvents, recordAdminEvent, serveAdminDeletionDetails} from './audit.mjs';
import {serveAdminDevices} from './devices.mjs';
import {serveAdminHistory} from './history.mjs';
import {serveAdminRestore} from './restore.mjs';
import {serveAdminManagement} from './management.mjs';
import {serveAdminApkVersions} from './apk-versions.mjs';

async function dashboard(context) {
  const {db,config,publication} = context;
  const devices = {bound:0,pending:0,revoked:0,unbound:0};
  for (const row of db.prepare(`SELECT CASE WHEN i.state='bound' AND d.status IS NOT 'active' THEN 'revoked'
    ELSE i.state END state, count(*) count FROM auth_installations i LEFT JOIN devices d
    ON d.device_id=i.current_device_id GROUP BY 1`).all()) devices[row.state] = row.count;
  const accounts = db.prepare(`WITH roles(role) AS (VALUES ('peng'),('ping'))
    SELECT r.role, EXISTS (SELECT 1 FROM credentials c WHERE c.role=r.role) configured,
    (SELECT count(*) FROM auth_installations i JOIN devices d ON d.device_id=i.current_device_id
     WHERE i.state='bound' AND d.status='active' AND d.role=r.role) boundDevices FROM roles r`).all()
    .map(row => ({...row,configured:!!row.configured}));
  let stableAndroid = null;
  if (config.androidUpdatesDir || config.androidApkManagementDir) {
    try {
      const release = await readAvailableAndroidRelease(config);
      if (release) stableAndroid = {versionCode:release.versionCode,versionName:release.versionName};
    } catch {
      // Absence or an invalid artifact leaves the stable status unavailable.
    }
  }
  context.reauthorize();
  const latest = new URLSearchParams({limit:'5'});
  const instanceId = hash('heartdiary-data-instance:' + publication.datasetEpoch).slice(0,12);
  return {accounts,devices,stableAndroid,backup:null,backend:{status:'ready',schemaVersion:publication.schemaVersion,instanceId},
    recentLogins:readAdminEvents(db,latest,{eventTypes:['APP_LOGIN','ADMIN_LOGIN','DEVICE_LOGIN','DEVICE_AUTHENTICATED']}).events,
    recentDeletions:readAdminDeletions(db,latest,{summaries:false}).events,
    recentAdminEvents:readAdminEvents(db,latest,{actor:'admin'}).events};
}

export async function serveAdmin(context) {
  const {db,publication,req,res,url,config,send,meta} = context;
  res.setHeader('cache-control','no-store');
  res.setHeader('x-content-type-options','nosniff');
  res.setHeader('x-frame-options','DENY');
  res.setHeader('referrer-policy','no-referrer');
  res.setHeader('cross-origin-resource-policy','same-origin');
  res.setHeader('x-request-id',meta.requestId);
  if (!config.adminOrigin) fail(404,'NOT_FOUND');
  if (publication.schemaVersion<20) fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if (await serveAdminAuth(context)) return;

  const reauthorize = () => {
    context.assertGate();
    const admin = authenticateAdmin(context);
    if (!['GET','HEAD'].includes(req.method)) authorizeAdminWrite(context,admin);
    return admin;
  };
  const admin = reauthorize();
  context.reauthorize = reauthorize;
  const pathname = url.pathname;
  if (await serveAdminApkVersions(context)) return;
  if (pathname==='/api/admin/v1/backup-jobs'||pathname.startsWith('/api/admin/v1/backup-jobs/')) {
    if (!context.backupJobs) fail(503,'BACKUP_NOT_CONFIGURED');
    if (await context.backupJobs(context,admin)) return;
  }
  if (pathname === '/api/admin/v1/location/view') {
    if (req.method !== 'POST') fail(405, 'METHOD_NOT_ALLOWED');
    if (url.search) fail(400, 'INVALID_QUERY');
    if (!context.location || publication.schemaVersion < locationAdminViewSchemaVersion) fail(426, 'SCHEMA_UPGRADE_REQUIRED');
    const body = await context.json(req, 2048);
    const fresh = reauthorize();
    const at = context.now();
    const payload = context.location.setAdminView(fresh, body, at, role =>
      recordAdminEvent(db, publication, {requestId: meta.requestId}, {eventType: 'LOCATION_CURRENT_VIEWED', actor: fresh.adminId,
        owner: role, targetType: 'location_current', targetId: fresh.sessionId, result: 'success'}, at));
    send(res, 200, payload);
    return;
  }
  if (pathname==='/api/admin/v1/dashboard') {
    if (req.method!=='GET') fail(405,'METHOD_NOT_ALLOWED');
    if (url.search) fail(400,'INVALID_QUERY');
    send(res,200,await dashboard(context));
    return;
  }
  if (pathname==='/api/admin/v1/security-events' || pathname==='/api/admin/v1/deletions') {
    if (req.method!=='GET') fail(405,'METHOD_NOT_ALLOWED');
    const read = pathname.endsWith('/deletions') ? readAdminDeletions : readAdminEvents;
    send(res,200,read(db,url.searchParams));
    return;
  }
  if (await serveAdminDevices(context,admin)) return;
  if (serveAdminDeletionDetails(context,admin)) return;
  if (await serveAdminHistory(context,admin)) return;
  if (await serveAdminRestore(context,admin)) return;
  if (await serveAdminManagement(context)) return;
  fail(404,'NOT_FOUND');
}
