import {randomUUID} from 'node:crypto';
import {closeSync} from 'node:fs';
import {link, open, readdir, rename, unlink} from 'node:fs/promises';
import {join} from 'node:path';
import {fail} from '../auth/authorize.mjs';
import {acquireCoordination} from '../backup/coordination.mjs';
import {
  androidManagementStateName, androidPackage, androidReleaseUrl, androidUpdatesDirectory, legacyAndroidSignerSha256,
  apkVersionFromName, maxAndroidManagementStateBytes, maxApkBytes, readAvailableAndroidRelease, readManagedAndroidVersions,
  updateApkName, validAndroidApkIdentity, validAndroidVersionCode, validManagedAndroidSettings,
} from '../updates/android.mjs';
import {describeApk, fingerprintApk} from '../updates/apk-verifier.mjs';

const base = '/api/admin/v1/apk-versions';
const item = /^\/api\/admin\/v1\/apk-versions\/([1-9][0-9]{0,9})(?:\/(publish|withdraw))?$/;
const settingsFields = ['releaseTitle','releaseNotes','minSupportedVersionCode','forceUpdate','requiresBackendUpdate'];
const inProcessLocks = new Set();

function versionView(version,origin) {
  return {...version,apkUrl:version.status === 'published' ? androidReleaseUrl(origin,version.versionCode) : null};
}

async function lockStore(directory,run) {
  if (inProcessLocks.has(directory)) fail(409,'APK_MANAGEMENT_BUSY');
  let descriptor;
  if (process.platform === 'linux') {
    try { descriptor = acquireCoordination(join(directory,'.apk-management.lock'),{exclusive:true}); }
    catch (error) { if (error.message === 'BACKUP_RECOVERY_LOCKED') fail(409,'APK_MANAGEMENT_BUSY'); throw error; }
  }
  inProcessLocks.add(directory);
  try { return await run(await readManagedAndroidVersions(directory)); }
  finally {
    inProcessLocks.delete(directory);
    if (descriptor !== undefined) closeSync(descriptor);
  }
}

async function syncDirectory(directory) {
  if (process.platform === 'win32') return;
  const handle = await open(directory,'r');
  try { await handle.sync(); }
  finally { await handle.close(); }
}

async function saveVersions(directory,versions,reauthorize) {
  const payload = JSON.stringify({schemaVersion:1,versions}) + '\n';
  if (Buffer.byteLength(payload) > maxAndroidManagementStateBytes) fail(503,'APK_MANAGEMENT_STORAGE_LIMIT');
  const stage = join(directory,`.versions-${randomUUID()}.json`);
  const handle = await open(stage,'wx',0o600);
  try {
    try { await handle.writeFile(payload,'utf8'); await handle.sync(); }
    finally { await handle.close(); }
    reauthorize();
    await rename(stage,join(directory,androidManagementStateName));
    await syncDirectory(directory);
  } finally { await unlink(stage).catch(() => {}); }
}

async function streamApk(req,stage) {
  const declared = req.headers['content-length'];
  const length = declared === undefined ? undefined : Number(declared);
  if (length > maxApkBytes) { req.resume(); fail(413,'REQUEST_TOO_LARGE'); }
  if (req.headers['content-type'] !== 'application/octet-stream') { req.resume(); fail(415,'APK_CONTENT_TYPE_INVALID'); }
  if (length !== undefined && (!/^[0-9]+$/.test(declared) || !Number.isSafeInteger(length) || length < 1)) {
    req.resume(); fail(400,'INVALID_APK_UPLOAD');
  }
  const file = await open(stage,'wx',0o600);
  try {
    let received = 0;
    for await (const chunk of req.iterator({destroyOnReturn:false})) {
      received += chunk.length;
      if (received > maxApkBytes) { req.resume(); fail(413,'REQUEST_TOO_LARGE'); }
      if (length !== undefined && received > length) { req.resume(); fail(400,'INVALID_APK_UPLOAD'); }
      await file.writeFile(chunk);
    }
    if (!received || length !== undefined && received !== length) fail(400,'INVALID_APK_UPLOAD');
    await file.sync();
  } finally { await file.close(); }
}

async function highestLegacyVersion(configured) {
  if (!configured) return 0;
  const names = await readdir(await androidUpdatesDirectory(configured));
  return names.reduce((highest,name) => Math.max(highest,apkVersionFromName(name) ?? 0),0);
}

async function checkStoredApk(path,version) {
  const {apkSizeBytes,sha256} = await fingerprintApk(path);
  if (apkSizeBytes !== version.apkSizeBytes || sha256 !== version.sha256) fail(409,'APK_VERSION_CONFLICT');
}

async function uploadVersion(context,directory) {
  const {req,config,now,reauthorize} = context;
  const stage = join(directory,`.apk-${randomUUID()}.part.apk`);
  try {
    await streamApk(req,stage);
    reauthorize();
    const candidate = await describeApk(stage,config.androidBuildToolsDir);
    const identity = {...candidate,packageName:androidPackage};
    if (!validAndroidApkIdentity(identity)) fail(422,'APK_METADATA_INVALID');
    return await lockStore(directory,async versions => {
      const {versionCode,versionName} = identity;
      const legacyMaximum = await highestLegacyVersion(config.androidUpdatesDir);
      if (versionCode <= legacyMaximum || versions.some(version => version.versionCode === versionCode)) {
        fail(409,'APK_VERSION_CONFLICT');
      }
      const version = {...identity,revision:1,status:'draft',uploadedAt:new Date(now()).toISOString(),
        publishedAt:null,publishedBy:null,releaseTitle:versionName,releaseNotes:'',
        minSupportedVersionCode:null,forceUpdate:false,requiresBackendUpdate:false};
      const destination = join(directory,updateApkName(versionCode));
      reauthorize();
      try { await link(stage,destination); }
      catch (error) {
        if (error.code !== 'EEXIST') throw error;
        // A crash before committing the index can leave a private APK to reuse on an exact retry.
        await checkStoredApk(destination,version);
      }
      await syncDirectory(directory);
      await saveVersions(directory,[...versions,version],reauthorize);
      return version;
    });
  } finally { await unlink(stage).catch(() => {}); }
}

async function changeVersion(context,directory,versionCode,action) {
  const {req,json,now,config,reauthorize} = context;
  const fields = action ? ['revision'] : ['revision',...settingsFields];
  const input = await json(req,32768);
  if (!input || typeof input !== 'object' || Array.isArray(input) || Object.keys(input).length !== fields.length ||
      fields.some(field => !Object.hasOwn(input,field)) || !Number.isSafeInteger(input.revision) || input.revision < 1 ||
      !action && !validManagedAndroidSettings(input,versionCode)) fail(400,'INVALID_APK_SETTINGS');
  return lockStore(directory,async versions => {
    const index = versions.findIndex(version => version.versionCode === versionCode);
    if (index === -1) fail(404,'APK_NOT_FOUND');
    const current = versions[index];
    if (current.revision !== input.revision) fail(409,'APK_REVISION_CONFLICT');
    if (current.status !== (action === 'withdraw' ? 'published' : 'draft')) fail(409,'APK_STATUS_CONFLICT');
    let next = {...current,revision:current.revision+1};
    if (action === 'withdraw') next.status = 'withdrawn';
    else if (action === 'publish') {
      if (current.requiresBackendUpdate) fail(409,'APK_BACKEND_UPDATE_REQUIRED');
      const legacyMaximum = await highestLegacyVersion(config.androidUpdatesDir);
      if (versionCode <= legacyMaximum || versions.some(version => version.publishedAt && version.versionCode >= versionCode)) {
        fail(409,'APK_VERSION_CONFLICT');
      }
      await checkStoredApk(join(directory,updateApkName(versionCode)),current);
      const admin = reauthorize();
      next = {...next,status:'published',publishedAt:new Date(now()).toISOString(),publishedBy:admin.adminId};
    } else {
      for (const field of settingsFields) next[field] = input[field];
    }
    versions[index] = next;
    await saveVersions(directory,versions,reauthorize);
    return next;
  });
}

export async function serveAdminApkVersions(context) {
  const {req,res,url,config,send,reauthorize} = context;
  const match = item.exec(url.pathname);
  if (url.pathname !== base && !match) return false;
  if (url.search) fail(400,'INVALID_QUERY');
  const directory = config.androidApkManagementDir;
  try {
    if (!match && req.method === 'GET') {
      const versions = await readManagedAndroidVersions(directory);
      const latest = await readAvailableAndroidRelease(config,versions) ??
        await readAvailableAndroidRelease(config,versions,legacyAndroidSignerSha256);
      reauthorize();
      send(res,200,{versions:versions.map(version => versionView(version,config.adminOrigin)),latest,enabled:!!directory});
      return true;
    }
    const upload = !match && req.method === 'POST';
    if (!upload && (!match || req.method !== (match[2] ? 'POST' : 'PATCH'))) fail(405,'METHOD_NOT_ALLOWED');
    if (!directory) fail(503,'APK_MANAGEMENT_DISABLED');
    const versionCode = match ? Number(match[1]) : null;
    if (!upload && !validAndroidVersionCode(versionCode)) fail(404,'APK_NOT_FOUND');
    const version = await (upload ? uploadVersion(context,directory) : changeVersion(context,directory,versionCode,match[2]));
    send(res,upload ? 201 : 200,{version:versionView(version,config.adminOrigin)});
    return true;
  } catch (error) {
    if (error.status) throw error;
    if (error.releaseCode) fail(error.releaseCode === 'APK_VERIFIER_UNAVAILABLE' ? 503 : 422,error.releaseCode);
    fail(503,'APK_MANAGEMENT_UNAVAILABLE');
  }
}
