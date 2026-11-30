import {accessSync, constants, readFileSync, realpathSync, statSync} from 'node:fs';
import {isAbsolute, join, parse, relative, sep} from 'node:path';

export const mounts = Object.freeze({runtime:'/runtime', publication:'/publication', source:'/source', vault:'/vault'});
const defaultPath = '/usr/local/bin:/usr/bin:/bin';

export function runtimeBase(base) {
  if (base !== mounts.runtime && !/^\/runtime\/experiments\/[A-Za-z0-9_-]{1,80}$/.test(base)) {
    throw Error('INVALID_RUNTIME_BASE');
  }
  return base;
}

export function backupSourceRoot(base) {
  return mounts.source + runtimeBase(base).slice(mounts.runtime.length);
}

export function validBackupSource(source) {
  return source === mounts.source || /^\/source\/experiments\/[A-Za-z0-9_-]{1,80}$/.test(source);
}

export function publicationMode(env = process.env) {
  const mode = env.M1_PUBLICATION_MODE || 'legacy';
  if (!['legacy', 'managed', 'coordinated'].includes(mode)) throw Error('INVALID_PUBLICATION_MODE');
  return mode;
}

export const deviceBindingRequired = (env = process.env) => env.HEART_DIARY_REQUIRE_DEVICE_BINDING === '1';
export const androidUpdatesSetting = (env = process.env) => env.HEART_DIARY_ANDROID_UPDATES_DIR;
const defaultAndroidApkPackage = 'cn.heartdiary.community';
export function androidApkPackageSetting(env = process.env) {
  const name = env.HEART_DIARY_ANDROID_APK_PACKAGE_NAME ?? defaultAndroidApkPackage;
  if (typeof name !== 'string' || name.length > 255 || !/^[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+$/.test(name)) {
    throw Error('INVALID_HEART_DIARY_ANDROID_APK_PACKAGE_NAME');
  }
  return name;
}
export function androidSignerSettings(env = process.env) {
  const values = ['HEART_DIARY_ANDROID_SIGNER_SHA256','HEART_DIARY_ANDROID_LEGACY_SIGNER_SHA256'].map(key => {
    const value = env[key];
    if (value === undefined || value === '') return undefined;
    if (typeof value !== 'string' || !/^[a-f0-9]{64}$/.test(value)) throw Error('INVALID_' + key);
    return value;
  });
  const [androidSignerSha256,androidLegacySignerSha256] = values;
  if (androidLegacySignerSha256 && !androidSignerSha256) throw Error('ANDROID_PRIMARY_SIGNER_REQUIRED');
  return {androidSignerSha256,androidLegacySignerSha256};
}
export const executableEnvironment = (env = process.env) => ({PATH:env.PATH || defaultPath});
export const pythonEnvironment = (env = process.env) => ({...executableEnvironment(env), PYTHONPATH:'/opt/python'});

export function androidUpdatesDirectory(configured) {
  if (typeof configured !== 'string' || !isAbsolute(configured)) throw Error('UPDATES_UNAVAILABLE');
  try {
    const directory = realpathSync(configured);
    if (directory === parse(directory).root || Object.values(mounts).some(root =>
      directory === root || directory.startsWith(root + sep)) || !statSync(directory).isDirectory()) {
      throw Error('UPDATES_UNAVAILABLE');
    }
    accessSync(directory, constants.R_OK | (process.platform === 'win32' ? 0 : constants.X_OK));
    return directory;
  } catch {
    throw Error('UPDATES_UNAVAILABLE');
  }
}

function within(parent, child) {
  const path = relative(parent, child);
  return path === '' || !isAbsolute(path) && path !== '..' && !path.startsWith('..' + sep);
}

function apkManagementConfig(env, updates, adminOrigin) {
  const managed = env.HEART_DIARY_ANDROID_APK_MANAGEMENT_DIR;
  if (managed === undefined) return {};
  let androidApkManagementDir;
  try {
    androidApkManagementDir = androidUpdatesDirectory(managed);
    const legacy = updates === undefined ? undefined : androidUpdatesDirectory(updates);
    const reserved = ['/updates',...Object.values(mounts),legacy].filter(Boolean);
    if (!adminOrigin || reserved.some(path => within(path, androidApkManagementDir) || within(androidApkManagementDir, path))) throw Error();
    accessSync(androidApkManagementDir, constants.W_OK);
  } catch { throw Error('INVALID_HEART_DIARY_ANDROID_APK_MANAGEMENT_DIR'); }
  const tools = env.HEART_DIARY_ANDROID_BUILD_TOOLS_DIR;
  try {
    if (typeof tools !== 'string' || !isAbsolute(tools)) throw Error();
    const androidBuildToolsDir = realpathSync(tools);
    if (!statSync(androidBuildToolsDir).isDirectory() || within(androidApkManagementDir, androidBuildToolsDir)) throw Error();
    return {androidApkManagementDir,androidBuildToolsDir};
  } catch { throw Error('INVALID_HEART_DIARY_ANDROID_BUILD_TOOLS_DIR'); }
}

export function loadRuntimeConfig(env = process.env, {recoveryBase} = {}) {
  const mode = recoveryBase === undefined ? publicationMode(env) : 'coordinated';
  const base = mode === 'coordinated' ? runtimeBase(recoveryBase ?? env.M1_RUNTIME_BASE) : mounts.runtime;
  const apiHost = env.M1_API_HOST ?? '127.0.0.1';
  if (!['127.0.0.1', '0.0.0.0'].includes(apiHost)) throw Error('INVALID_API_HOST');
  const port = env.M1_API_PORT ?? '0';
  if (!/^(0|[1-9][0-9]{0,4})$/.test(port) || Number(port) > 65535) throw Error('INVALID_API_PORT');
  const binding = env.HEART_DIARY_REQUIRE_DEVICE_BINDING;
  if (binding !== undefined && !['0', '1', ''].includes(binding)) {
    throw Error('INVALID_HEART_DIARY_REQUIRE_DEVICE_BINDING');
  }
  const updates = androidUpdatesSetting(env);
  const timeout = env.HEART_DIARY_REQUEST_TIMEOUT_MS;
  if (timeout !== undefined && (!/^[1-9][0-9]{4,6}$/.test(timeout) || Number(timeout) < 10000 || Number(timeout) > 3600000)) {
    throw Error('INVALID_HEART_DIARY_REQUEST_TIMEOUT_MS');
  }
  const locationTtl = env.HEART_DIARY_LOCATION_TTL_SECONDS;
  if (locationTtl !== undefined && (!/^[1-9][0-9]{1,4}$/.test(locationTtl) || Number(locationTtl) < 60 || Number(locationTtl) > 86400)) {
    throw Error('INVALID_HEART_DIARY_LOCATION_TTL_SECONDS');
  }
  const adminOrigin = env.M1_ADMIN_ORIGIN;
  const backupRecipient = env.HEART_DIARY_BACKUP_RECIPIENT;
  const backupIdentity = env.HEART_DIARY_BACKUP_IDENTITY;
  if (backupIdentity !== undefined && (!isAbsolute(backupIdentity) || backupIdentity === parse(backupIdentity).root))
    throw Error('INVALID_BACKUP_IDENTITY_PATH');
  if (adminOrigin !== undefined) {
    try {
      const origin = new URL(adminOrigin);
      if (origin.protocol !== 'https:' || origin.origin !== adminOrigin) throw Error();
    } catch { throw Error('INVALID_M1_ADMIN_ORIGIN'); }
  }
  if (updates !== undefined) {
    try { androidUpdatesDirectory(updates); }
    catch { throw Error('INVALID_HEART_DIARY_ANDROID_UPDATES_DIR'); }
  }
  return Object.freeze({
    mode, base, apiHost, apiPort:Number(port), requestTimeoutMs:timeout === undefined ? 10000 : Number(timeout), androidUpdatesDir:updates, adminOrigin, backupRecipient, backupIdentity, locationTtlSeconds:locationTtl === undefined ? undefined : Number(locationTtl),
    ...apkManagementConfig(env, updates, adminOrigin),
    androidApkPackageName:androidApkPackageSetting(env),
    ...androidSignerSettings(env),
    requireDeviceBinding:deviceBindingRequired(env), testMode:recoveryBase === undefined && env.M1_TEST_MODE === '1',
    publicationFile:join(mounts.publication,'current.json'),
    bootstrapFile:join(mounts.publication,'bootstrap.json'),
    maintenanceFile:join(mounts.publication,'maintenance.json'),
    backupGateFile:join(mounts.publication,'backup-gate.json'),
  });
}

export function readStartupJson(file, name) {
  try { return JSON.parse(readFileSync(file, 'utf8')); }
  catch { throw Error(name + '_REQUIRED_OR_INVALID'); }
}

export function recoveryApiEnvironment(config, env = process.env) {
  return {
    ...pythonEnvironment(env),
    M1_RUNTIME_BASE:config.base,
    M1_PUBLICATION_MODE:'coordinated',
    M1_API_HOST:config.apiHost,
    M1_API_PORT:String(config.apiPort),
    ...(config.requestTimeoutMs === 10000 ? {} : {HEART_DIARY_REQUEST_TIMEOUT_MS:String(config.requestTimeoutMs)}),
    HEART_DIARY_REQUIRE_DEVICE_BINDING:config.requireDeviceBinding ? '1' : '0',
    ...(config.adminOrigin === undefined ? {} : {M1_ADMIN_ORIGIN:config.adminOrigin}),
    ...(config.backupRecipient === undefined ? {} : {HEART_DIARY_BACKUP_RECIPIENT:config.backupRecipient}),
    ...(config.backupIdentity === undefined ? {} : {HEART_DIARY_BACKUP_IDENTITY:config.backupIdentity}),
    ...(env.M1_BACKUP_RESTORE_ENABLED === '1' ? {M1_BACKUP_RESTORE_ENABLED:'1'} : {}),
    ...(config.androidUpdatesDir === undefined ? {} : {HEART_DIARY_ANDROID_UPDATES_DIR:config.androidUpdatesDir}),
    ...(config.androidApkPackageName === undefined || config.androidApkPackageName === defaultAndroidApkPackage ?
      {} : {HEART_DIARY_ANDROID_APK_PACKAGE_NAME:config.androidApkPackageName}),
    ...(config.androidSignerSha256 === undefined ? {} : {HEART_DIARY_ANDROID_SIGNER_SHA256:config.androidSignerSha256}),
    ...(config.androidLegacySignerSha256 === undefined ? {} : {HEART_DIARY_ANDROID_LEGACY_SIGNER_SHA256:config.androidLegacySignerSha256}),
    ...(config.androidApkManagementDir === undefined ? {} : {
      HEART_DIARY_ANDROID_APK_MANAGEMENT_DIR:config.androidApkManagementDir,
      HEART_DIARY_ANDROID_BUILD_TOOLS_DIR:config.androidBuildToolsDir,
      ...(env.JAVA_HOME === undefined ? {} : {JAVA_HOME:env.JAVA_HOME}),
    }),
    ...(config.locationTtlSeconds === undefined ? {} : {HEART_DIARY_LOCATION_TTL_SECONDS:String(config.locationTtlSeconds)}),
  };
}
