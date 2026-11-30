#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import {execFileSync} from 'node:child_process';
import {fileURLToPath} from 'node:url';
import {openDatabase} from '../../backend/src/db/worker.mjs';
import Database from '../../backend/src/db/sqlite.mjs';
import {seedCredentials} from '../../backend/src/auth/sessions.mjs';
import {inspectNasFiles} from '../../backend/src/ops/nas-preflight.mjs';
import {validateRoot} from '../../backend/src/restore/startup.mjs';
import {
  apkVersionFromName, maxApkBytes, updateApkName, validateAndroidManifest,
} from '../../backend/src/updates/android.mjs';
import {entryLocationSchemaVersion} from '../../backend/src/db/migrations/028-entry-locations.mjs';

export const DEFAULT_ROOT = '/instance';
export const schemaVersion = entryLocationSchemaVersion;
const serviceUid = 10001, serviceGid = 20000;
const marker = 'config/instance.json';
const hash = value => crypto.createHash('sha256').update(value).digest('hex');
const json = file => JSON.parse(fs.readFileSync(file,'utf8'));
const fail = code => { throw Error(code); };

export function checkedRoot(root) {
  if (typeof root !== 'string' || !path.isAbsolute(root) || path.normalize(root) !== root ||
      !/^\/[A-Za-z0-9_./-]+$/.test(root) || root === '/' ||
      ['/app','/runtime','/publication','/source','/vault','/updates','/configuration','/apk-management']
        .some(p => root === p || root.startsWith(p + '/'))) fail('DEDICATED_ABSOLUTE_ROOT_REQUIRED');
  let current = '/';
  for (const part of root.split('/').filter(Boolean)) {
    current = path.join(current,part);
    let stat;
    try { stat = fs.lstatSync(current); }
    catch(error) { if(error.code === 'ENOENT') continue; throw error; }
    if(stat.isSymbolicLink()) fail('SYMLINK_REJECTED');
    if(!stat.isDirectory()) fail('DIRECTORY_REQUIRED');
  }
  return root;
}

export function checkedOrigin(origin) {
  try {
    const url = new URL(origin);
    if(typeof origin !== 'string' || url.protocol !== 'https:' || url.origin !== origin ||
      url.username || url.password || !url.hostname) throw Error();
  } catch { fail('HTTPS_ORIGIN_REQUIRED'); }
  return origin;
}

export function checkInstance(info) {
  if(!info || info.format !== 1 || info.application !== 'heart-diary-community' || info.state !== 'ready' ||
      info.schemaVersion !== schemaVersion || !['container','local-test'].includes(info.executionProfile) ||
      !/^[a-f0-9]{12}$/.test(info.expectedInstance ?? '') || !validAgeRecipient(info.backupRecipient) ||
      !['externally-held','secrets/backup-identity.age'].includes(info.backupIdentity) ||
      !['dataRootId','datasetEpoch','authGeneration'].every(key => typeof info[key] === 'string' &&
        /^[A-Za-z0-9_-]{1,80}$/.test(info[key]))) fail('INSTANCE_CONFIGURATION_INVALID');
  checkedOrigin(info.origin);
  if(hash('heartdiary-data-instance:' + info.datasetEpoch).slice(0,12) !== info.expectedInstance)
    fail('INSTANCE_CONFIGURATION_INVALID');
  return info;
}

export function validAgeRecipient(value) {
  if (typeof value !== 'string' || !/^age1[023456789acdefghjklmnpqrstuvwxyz]{58}$/.test(value)) return false;
  const alphabet = 'qpzry9x8gf2tvdw0s3jn54khce6mua7l';
  if ((alphabet.indexOf(value[55]) & 15) !== 0) return false;
  const chars = [...'age'];
  const words = [...chars.map(c => c.charCodeAt(0) >> 5), 0,
    ...chars.map(c => c.charCodeAt(0) & 31), ...[...value.slice(4)].map(c => alphabet.indexOf(c))];
  let checksum = 1;
  const generators = [0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3];
  for (const word of words) {
    const high = checksum >>> 25;
    checksum = ((checksum & 0x1ffffff) << 5) ^ word;
    for (let i = 0; i < 5; i++) if ((high >>> i) & 1) checksum ^= generators[i];
  }
  return (checksum >>> 0) === 1;
}

function durable(file, bytes, mode = 0o600) {
  const fd = fs.openSync(file, 'wx', mode);
  try { fs.writeFileSync(fd, bytes); fs.fsyncSync(fd); } finally { fs.closeSync(fd); }
}
function writeJson(file, value, mode) { durable(file, JSON.stringify(value, null, 2) + '\n', mode); }
function syncDirectory(dir) {
  const fd = fs.openSync(dir, 'r');
  try { fs.fsyncSync(fd); } finally { fs.closeSync(fd); }
}
function setTree(dir, uid, gid, directoryMode, fileMode) {
  for (const entry of fs.readdirSync(dir, {withFileTypes: true})) {
    const file = path.join(dir, entry.name);
    if (entry.isSymbolicLink()) fail('SYMLINK_REJECTED');
    if (entry.isDirectory()) setTree(file, uid, gid, directoryMode, fileMode);
    else { fs.chmodSync(file, fileMode); fs.chownSync(file, uid, gid); }
  }
  fs.chmodSync(dir, directoryMode);
  fs.chownSync(dir, uid, gid);
  syncDirectory(dir);
}
function rejectSymlinks(dir) {
  for (const entry of fs.readdirSync(dir, {withFileTypes: true})) {
    if (entry.isSymbolicLink()) fail('SYMLINK_REJECTED');
    if (entry.isDirectory()) rejectSymlinks(path.join(dir, entry.name));
  }
}

function inspectAndroidUpdates(directory, origin) {
  const entries = fs.readdirSync(directory, {withFileTypes: true});
  const latest = 'latest.json';
  const maxManifestBytes = 32768;
  for (const entry of entries) {
    if (!entry.isFile() || (entry.name !== latest && !apkVersionFromName(entry.name))) fail('INVALID_RELEASE_FILE');
    const size = fs.lstatSync(path.join(directory, entry.name)).size;
    if (size < 1 || size > (entry.name === latest ? maxManifestBytes : maxApkBytes)) fail('INVALID_RELEASE_FILE');
  }
  if (!entries.some(entry => entry.name === latest)) return;

  const readFlags = fs.constants.O_RDONLY | fs.constants.O_NOFOLLOW | fs.constants.O_NONBLOCK;
  const manifest = validateAndroidManifest(JSON.parse(
    fs.readFileSync(path.join(directory, latest), {encoding: 'utf8', flag: readFlags}),
  ), origin);
  const fd = fs.openSync(path.join(directory, updateApkName(manifest.versionCode)), readFlags);
  try {
    const stat = fs.fstatSync(fd);
    if (!stat.isFile()) fail('INVALID_RELEASE_FILE');
    if (stat.size !== manifest.apkSizeBytes) fail('APK_SIZE_MISMATCH');
    const digest = crypto.createHash('sha256');
    const buffer = Buffer.allocUnsafe(1024 * 1024);
    let remaining = manifest.apkSizeBytes;
    while (remaining > 0) {
      const size = fs.readSync(fd, buffer, 0, Math.min(buffer.length, remaining), null);
      if (!size) fail('APK_SIZE_MISMATCH');
      digest.update(buffer.subarray(0, size));
      remaining -= size;
    }
    if (fs.fstatSync(fd).size !== manifest.apkSizeBytes) fail('APK_SIZE_MISMATCH');
    if (digest.digest('hex') !== manifest.sha256) fail('APK_SHA256_MISMATCH');
  } finally {
    fs.closeSync(fd);
  }
}

export function inspect(root, {production = false, checkDatabase = true} = {}) {
  checkedRoot(root);
  if(fs.existsSync(path.join(root,'.initializing')) || !fs.existsSync(path.join(root,marker)))
    fail('PREPARE_INCOMPLETE');
  rejectSymlinks(root);
  let info;
  try { info = checkInstance(json(path.join(root,marker))); }
  catch { fail('INSTANCE_CONFIGURATION_INVALID'); }
  if(production && info.executionProfile !== 'container') fail('LOCAL_TEST_DATA_NOT_DEPLOYABLE');
  const result = inspectNasFiles({runtime:path.join(root,'runtime'),publication:path.join(root,'publication'),
    updates:path.join(root,'updates'),expectedInstance:info.expectedInstance});
  const publication = result.publication;
  if(publication.schemaVersion !== info.schemaVersion) fail('INSTANCE_SCHEMA_MISMATCH');
  if(['datasetEpoch','authGeneration','dataRootId'].some(key => publication[key] !== info[key]))
    fail('PUBLICATION_IDENTITY_MISMATCH');
  const bytes = fs.readFileSync(path.join(root,'runtime/roots',publication.dataRootId,'root-manifest.json'));
  const manifest = JSON.parse(bytes);
  if(hash(bytes) !== publication.rootManifestSha256 || manifest.rootId !== publication.dataRootId ||
      ['schemaVersion','publicationId','datasetEpoch','authGeneration'].some(key => manifest[key] !== publication[key]))
    fail('ROOT_MANIFEST_MISMATCH');
  for(const directory of ['config','apk-management','secrets','vault'])
    if(!fs.statSync(path.join(root,directory)).isDirectory()) fail('INSTANCE_DIRECTORY_REQUIRED');
  if(info.backupIdentity !== 'externally-held' && !fs.statSync(path.join(root,info.backupIdentity)).isFile())
    fail('BACKUP_IDENTITY_MISSING');
  let sqliteVersion;
  if(checkDatabase) {
    // Read-only SQLite connections may create WAL/SHM sidecars. In particular,
    // a root check must not leave files that the service UID cannot update.
    const uid = process.getuid?.();
    if(uid === undefined || [result.database,path.dirname(result.database)]
      .some(file => fs.statSync(file).uid !== uid)) fail('DATABASE_CHECK_REQUIRES_DATA_OWNER');
    validateRoot(path.join(root,'runtime'),publication,{isolated:true});
    const db = new Database(result.database,{readonly:true,fileMustExist:true});
    try { sqliteVersion = db.prepare('SELECT sqlite_version() version').get().version; }
    finally { db.close(); }
  }
  inspectAndroidUpdates(path.join(root,'updates'),info.origin);
  return {...info,databaseChecked:checkDatabase,sqliteVersion};
}

export function prepare({root = DEFAULT_ROOT, origin, backupRecipient, localTest = false} = {}) {
  checkedRoot(root);
  if(origin !== undefined) checkedOrigin(origin);
  if(!localTest && process.getuid?.() !== 0) fail('ROOT_REQUIRED_FOR_CONTAINER_OWNERSHIP');
  if(fs.existsSync(path.join(root,'.initializing'))) fail('PREPARE_INCOMPLETE');
  if(fs.existsSync(path.join(root,marker))) {
    // The repeated command checks files only: root must never create root-owned
    // SQLite WAL/SHM files inside a running service's data directory.
    const info = inspect(root,{production:!localTest,checkDatabase:false});
    if((origin && origin !== info.origin) || (backupRecipient && backupRecipient !== info.backupRecipient))
      fail('EXISTING_CONFIGURATION_MISMATCH');
    return info;
  }
  if(fs.existsSync(root) && fs.readdirSync(root).length) fail('DESTINATION_NOT_EMPTY');
  checkedOrigin(origin);
  if(backupRecipient !== undefined && !validAgeRecipient(backupRecipient)) fail('BACKUP_RECIPIENT_INVALID');
  const oldMask = process.umask(0o077);
  try {
    fs.mkdirSync(root,{recursive:true,mode:0o700});
    fs.chmodSync(root,0o700);
    const stage = path.join(root,'.initializing');
    fs.mkdirSync(stage,{mode:0o700});
    const directories = ['runtime','publication','updates','apk-management','vault','secrets','config'];
    for(const dir of directories) fs.mkdirSync(path.join(stage,dir),{mode:0o700});
    let recipient = backupRecipient;
    if(!recipient) {
      const identity = path.join(stage,'secrets/backup-identity.age');
      try {
        execFileSync('age-keygen',['-o',identity],{stdio:['ignore','pipe','pipe'],timeout:10000});
        fs.chmodSync(identity,0o600);
        recipient = execFileSync('age-keygen',['-y',identity],
          {encoding:'utf8',stdio:['ignore','pipe','pipe'],timeout:10000}).trim();
      } catch { fail('AGE_KEYGEN_REQUIRED'); }
      if(!validAgeRecipient(recipient)) fail('BACKUP_RECIPIENT_INVALID');
    }
    const id = prefix => prefix + '-' + crypto.randomUUID();
    const dataRootId = id('root');
    const publication = {protocolVersion:1,publicationId:id('pub'),parentPublicationId:null,dataRootId,
      datasetEpoch:id('epoch'),authGeneration:id('auth'),dbRelativePath:`roots/${dataRootId}/db/main.sqlite`,
      mediaRelativePath:`roots/${dataRootId}/media`,schemaVersion,rootManifestSha256:'0'.repeat(64)};
    const runtime = path.join(stage,'runtime');
    fs.mkdirSync(path.join(runtime,publication.mediaRelativePath),{recursive:true,mode:0o700});
    const credentials = Object.fromEntries(['peng','ping','admin'].map(role => [role,crypto.randomBytes(32).toString('hex')]));
    const db = openDatabase(publication,runtime);
    let sqliteVersion;
    try {
      seedCredentials(db,credentials);
      sqliteVersion = db.prepare('SELECT sqlite_version() version').get().version;
      if(db.pragma('quick_check',{simple:true}) !== 'ok' || db.pragma('foreign_key_check').length)
        fail('DATABASE_INTEGRITY_FAILED');
      db.pragma('wal_checkpoint(TRUNCATE)');
    } finally { db.close(); }
    const database = fs.readFileSync(path.join(runtime,publication.dbRelativePath));
    const manifestPath = path.join(runtime,'roots',dataRootId,'root-manifest.json');
    writeJson(manifestPath,{rootId:dataRootId,schemaVersion,publicationId:publication.publicationId,
      datasetEpoch:publication.datasetEpoch,authGeneration:publication.authGeneration,source:'fresh-self-hosted',
      preparedDatabase:{bytes:database.length,sha256:hash(database)},media:[],rebuiltVariants:[]});
    publication.rootManifestSha256 = hash(fs.readFileSync(manifestPath));
    writeJson(path.join(stage,'publication/current.json'),publication);
    writeJson(path.join(stage,'publication/bootstrap.json'),credentials);
    validateRoot(runtime,publication,{isolated:true});
    const info = {format:1,application:'heart-diary-community',state:'ready',
      executionProfile:localTest?'local-test':'container',schemaVersion,origin,
      dataRootId,datasetEpoch:publication.datasetEpoch,authGeneration:publication.authGeneration,
      expectedInstance:hash('heartdiary-data-instance:' + publication.datasetEpoch).slice(0,12),
      backupRecipient:recipient,backupIdentity:backupRecipient?'externally-held':'secrets/backup-identity.age',
      initializedAt:new Date().toISOString(),sqliteVersion};
    writeJson(path.join(stage,marker),info);
    const uid = localTest ? process.getuid() : serviceUid;
    const gid = localTest ? process.getgid() : serviceGid;
    const owner = process.getuid();
    for(const name of directories.filter(name => name !== 'config'))
      fs.renameSync(path.join(stage,name),path.join(root,name));
    setTree(path.join(root,'runtime'),uid,gid,0o2750,0o640);
    setTree(path.join(root,'publication'),owner,gid,0o550,0o440);
    setTree(path.join(root,'updates'),owner,gid,0o550,0o440);
    setTree(path.join(root,'apk-management'),uid,gid,0o2750,0o640);
    setTree(path.join(root,'vault'),localTest?uid:10002,localTest?gid:10003,0o750,0o640);
    setTree(path.join(root,'secrets'),owner,process.getgid(),0o700,0o600);
    // Readiness is the final publication; interrupted runs retain every file
    // and require inspection. A retry never removes data or changes credentials.
    fs.renameSync(path.join(stage,'config'),path.join(root,'config'));
    setTree(path.join(root,'config'),owner,gid,0o550,0o440);
    fs.rmdirSync(stage);
    syncDirectory(root);
    return {...info,databaseChecked:true};
  } finally { process.umask(oldMask); }
}

function main(argv) {
  const command = argv.shift() ?? 'check';
  if(!['prepare','check'].includes(command)) fail('USAGE_PREPARE_OR_CHECK');
  const options = {};
  const names = {'--root':'root','--origin':'origin','--backup-recipient':'backupRecipient'};
  while(argv.length) {
    const argument = argv.shift();
    if(argument === '--local-test') { options.localTest = true; continue; }
    if(argument === '--files-only' && command === 'check') { options.filesOnly = true; continue; }
    const name = names[argument];
    if(!name || !argv.length || Object.hasOwn(options,name)) fail('INVALID_ARGUMENT');
    options[name] = argv.shift();
  }
  if(command === 'prepare') {
    options.origin ??= process.env.HEART_DIARY_ORIGIN;
    options.backupRecipient ??= process.env.HEART_DIARY_BACKUP_RECIPIENT || undefined;
  }
  const info = command === 'prepare' ? prepare(options) : inspect(options.root ?? DEFAULT_ROOT,
    {production:!options.localTest,checkDatabase:!options.filesOnly});
  console.log(JSON.stringify({state:info.state,databaseChecked:info.databaseChecked,
    schemaVersion:info.schemaVersion,expectedInstance:info.expectedInstance,
    executionProfile:info.executionProfile,sqliteVersion:info.sqliteVersion}));
}

if(process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try { main(process.argv.slice(2)); }
  catch(error) {
    console.error(JSON.stringify({ok:false,code:/^[A-Z][A-Z_]+$/.test(error.message)?error.message:'PREPARE_OR_CHECK_FAILED'}));
    process.exitCode = 1;
  }
}
