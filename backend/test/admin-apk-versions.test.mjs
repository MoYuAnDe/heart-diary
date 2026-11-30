import './support/android-test-env.mjs';
import assert from 'node:assert/strict';
import {execFileSync} from 'node:child_process';
import {createHash} from 'node:crypto';
import {mkdir, mkdtemp, readFile, readdir, rm, writeFile} from 'node:fs/promises';
import http from 'node:http';
import {tmpdir} from 'node:os';
import {dirname, join} from 'node:path';
import test from 'node:test';
import {setTimeout as delay} from 'node:timers/promises';
import {seedCredentials} from '../src/auth/sessions.mjs';
import {loadRuntimeConfig, recoveryApiEnvironment} from '../src/config/runtime.mjs';
import {contractHttp, roleDevice} from './support/arch-01-http.mjs';

const origin = 'https://admin.test';
const versions = '/api/admin/v1/apk-versions';
const stable = '/updates/android/stable/';
const passwords = {admin:'synthetic-admin-password',peng:'synthetic-peng-password',ping:'synthetic-ping-password'};
const fingerprint = bytes => createHash('sha256').update(bytes).digest('hex');
const older = process.env.M1_TEST_APK_OLDER;
const newer = process.env.M1_TEST_APK_NEWER;
const buildTools = process.env.M1_TEST_ANDROID_BUILD_TOOLS;
const wrongPackage = process.env.M1_TEST_APK_WRONG_PACKAGE;

async function fixture(t, enabled) {
  const root = await mkdtemp(join(tmpdir(),'heart-diary-admin-apk-'));
  t.after(() => rm(root,{recursive:true,force:true}));
  const androidUpdatesDir = join(root,'legacy');
  const androidApkManagementDir = join(root,'apk-store');
  await Promise.all([mkdir(androidUpdatesDir),mkdir(androidApkManagementDir)]);
  const baseline = Buffer.from('synthetic legacy reference');
  const legacy = {schemaVersion:1,packageName:'cn.heartdiary.community',channel:'stable',versionCode:1066,
    versionName:'legacy-version',releaseTitle:'Legacy',releaseNotes:'',apkUrl:origin+stable+'heart-diary-1066.apk',
    apkSizeBytes:baseline.length,sha256:fingerprint(baseline),
    signerCertSha256:'2222222222222222222222222222222222222222222222222222222222222222',
    publishedAt:'2026-11-20T12:00:00.000Z',minSupportedVersionCode:null};
  await Promise.all([writeFile(join(androidUpdatesDir,'latest.json'),JSON.stringify(legacy)),
    writeFile(join(androidUpdatesDir,'heart-diary-1066.apk'),baseline)]);
  const config = {adminOrigin:origin,androidUpdatesDir,
    ...(enabled ? {androidApkManagementDir,androidBuildToolsDir:buildTools} : {})};
  const {db,handler,request} = contractHttp(t,{schemaVersion:20,services:{config}});
  seedCredentials(db,passwords);
  const login = await request('POST','/api/admin/v1/login',{device:null,body:{password:passwords.admin},headers:{origin}});
  assert.equal(login.status,200);
  const cookie = login.headers['set-cookie'].split(';',1)[0];
  const writeHeaders = {cookie,origin,'x-admin-csrf':login.body.csrfToken};
  const admin = (method,path,body,headers = {}) => request(method,path,{device:null,body,
    headers:{...writeHeaders,...(Buffer.isBuffer(body) ? {'content-type':'application/octet-stream'} : {}),...headers}});
  return {db,config,handler,request,admin,cookie,writeHeaders,legacy,androidUpdatesDir,androidApkManagementDir};
}

async function listen(t,handler) {
  const server = http.createServer(handler);
  await new Promise(resolve => server.listen(0,'127.0.0.1',resolve));
  t.after(() => new Promise(resolve => {server.close(resolve);server.closeAllConnections();}));
  return `http://127.0.0.1:${server.address().port}`;
}

test('admin APK opt-in requires a dedicated directory and verifier configuration', async t => {
  const {androidUpdatesDir,androidApkManagementDir} = await fixture(t,false);
  const tools = join(dirname(androidApkManagementDir),'tools');
  await mkdir(tools);
  const env = {M1_ADMIN_ORIGIN:origin,HEART_DIARY_ANDROID_UPDATES_DIR:androidUpdatesDir,
    HEART_DIARY_ANDROID_APK_MANAGEMENT_DIR:androidApkManagementDir,
    HEART_DIARY_ANDROID_BUILD_TOOLS_DIR:tools};
  const config = loadRuntimeConfig(env);
  assert.equal(config.androidApkManagementDir,androidApkManagementDir);
  assert.equal(recoveryApiEnvironment(config,env).HEART_DIARY_ANDROID_APK_MANAGEMENT_DIR,androidApkManagementDir);
  assert.throws(() => loadRuntimeConfig({...env,HEART_DIARY_ANDROID_APK_MANAGEMENT_DIR:androidUpdatesDir}),
    {message:'INVALID_HEART_DIARY_ANDROID_APK_MANAGEMENT_DIR'});
  assert.throws(() => loadRuntimeConfig({...env,HEART_DIARY_ANDROID_BUILD_TOOLS_DIR:undefined}),
    {message:'INVALID_HEART_DIARY_ANDROID_BUILD_TOOLS_DIR'});
});

test('management requires the administrator cookie, same Origin, and CSRF before upload', async t => {
  const {request,admin,cookie,legacy,androidApkManagementDir} = await fixture(t,false);
  assert.equal((await request('GET',versions,{device:null})).status,401);
  assert.equal((await request('GET',versions,{device:roleDevice('admin'),headers:{cookie}})).body.code,'FORBIDDEN');
  const result = await admin('GET',versions);
  assert.equal(result.status,200);
  assert.deepEqual(result.body,{versions:[],latest:legacy,enabled:false});
  assert.equal((await admin('POST',versions,Buffer.from('not an APK'),{origin:'https://elsewhere.test'})).body.code,
    'ADMIN_ORIGIN_FORBIDDEN');
  assert.equal((await admin('POST',versions,Buffer.from('not an APK'),{'x-admin-csrf':'0'.repeat(64)})).body.code,
    'ADMIN_CSRF_INVALID');
  assert.equal((await admin('POST',versions,Buffer.from('not an APK'))).body.code,'APK_MANAGEMENT_DISABLED');
  assert.deepEqual(await readdir(androidApkManagementDir),[]);
});

test('a session revoked mid-upload cannot verify or persist an APK', async t => {
  const {db,handler,writeHeaders,androidApkManagementDir} = await fixture(t,true);
  const baseUrl = await listen(t,handler);
  let upload;
  const result = new Promise((resolve,reject) => {
    upload = http.request(baseUrl+versions,{method:'POST',headers:{...writeHeaders,
      'content-type':'application/octet-stream','content-length':'2'}},response => {
      const chunks = [];
      response.on('data',chunk => chunks.push(chunk));
      response.on('end',() => resolve({status:response.statusCode,code:JSON.parse(Buffer.concat(chunks)).code}));
    });
    upload.once('error',reject);
    upload.write('x');
  });
  const deadline = Date.now()+3000;
  while (!(await readdir(androidApkManagementDir)).some(name => name.endsWith('.part.apk'))) {
    assert.ok(Date.now() < deadline,'the authorized upload never began');
    await delay(10);
  }
  db.prepare('UPDATE admin_web_sessions SET revoked_at=?').run(Date.now());
  upload.end('y');
  assert.deepEqual(await result,{status:401,code:'ADMIN_UNAUTHENTICATED'});
  assert.deepEqual(await readdir(androidApkManagementDir),[]);
});

test('APK upload rejects a cryptographically valid signature from a different signing key', {
  skip:!(older && buildTools) && 'set M1_TEST_APK_OLDER and M1_TEST_ANDROID_BUILD_TOOLS',
  timeout:60000,
}, async t => {
  const {admin,androidApkManagementDir} = await fixture(t,true);
  const scratch = dirname(androidApkManagementDir);
  const keystore = join(scratch,'untrusted.jks');
  const candidate = join(scratch,'untrusted.apk');
  const javaTool = name => {
    const command = process.platform === 'win32' ? name+'.exe' : name;
    return process.env.JAVA_HOME ? join(process.env.JAVA_HOME,'bin',command) : command;
  };
  execFileSync(javaTool('keytool'),['-genkeypair','-alias','fixture','-keyalg','RSA','-keysize','2048','-dname','CN=Test',
    '-storepass','fixture-only','-keypass','fixture-only','-keystore',keystore],{windowsHide:true,stdio:'ignore'});
  execFileSync(javaTool('java'),['-jar',join(buildTools,'lib','apksigner.jar'),'sign','--ks',keystore,
    '--ks-pass','pass:fixture-only','--key-pass','pass:fixture-only','--out',candidate,older],{windowsHide:true,stdio:'ignore'});
  assert.deepEqual((await admin('POST',versions,await readFile(candidate))).body,{code:'APK_SIGNER_MISMATCH'});
  assert.deepEqual(await readdir(androidApkManagementDir),[]);
});

test('APK upload rejects an APK signed by the pinned certificate for a different Android package', {
  skip:!(wrongPackage && buildTools) && 'set M1_TEST_APK_WRONG_PACKAGE and M1_TEST_ANDROID_BUILD_TOOLS',
  timeout:60000,
}, async t => {
  const {admin,androidApkManagementDir} = await fixture(t,true);
  assert.deepEqual((await admin('POST',versions,await readFile(wrongPackage))).body,{code:'APK_METADATA_INVALID'});
  assert.deepEqual(await readdir(androidApkManagementDir),[]);
});

test('real signed APK releases advance atomically, retain archives, and restore eligible published targets', {
  skip:!(older && newer && buildTools) && 'set M1_TEST_APK_OLDER, M1_TEST_APK_NEWER, M1_TEST_ANDROID_BUILD_TOOLS',
  timeout:180000,
}, async t => {
  const {handler,admin,legacy,androidApkManagementDir,androidUpdatesDir} = await fixture(t,true);
  const baseUrl = await listen(t,handler);
  const authorization='Bearer '+'a'.repeat(64);
  const publicGet = async (path,options) => {
    const headers = {authorization,...options?.headers};
    if (path.endsWith('.apk')) {
      const issue = await fetch(baseUrl+stable+'ticket/'+path.slice(stable.length),{method:'POST',headers:{authorization}});
      if (!issue.ok) return issue;
      headers['x-apk-download-ticket'] = (await issue.json()).ticket;
    }
    return fetch(baseUrl+path,{...options,headers});
  };
  assert.equal((await admin('POST',versions,Buffer.from('not an APK'))).status,422);
  assert.deepEqual(await readdir(androidApkManagementDir),[]);
  assert.equal((await admin('POST',versions,Buffer.from('x'),{'content-length':String(256*1024*1024+1)})).status,413);

  const bytes = await readFile(older);
  const created = await admin('POST',versions,bytes);
  assert.equal(created.status,201,JSON.stringify(created.body));
  const {versionCode,revision} = created.body.version;
  const base = `${versions}/${versionCode}`;
  const path = stable+`heart-diary-${versionCode}.apk`;
  assert.equal(created.body.version.status,'draft');
  assert.equal(created.body.version.apkUrl,null);
  assert.equal(created.body.version.sha256,fingerprint(bytes));
  assert.equal((await admin('POST',versions,bytes)).body.code,'APK_VERSION_CONFLICT');
  assert.equal((await publicGet(path)).status,404);
  assert.deepEqual(await (await publicGet(stable+'latest.json')).json(),legacy);

  const settings = {revision,releaseTitle:'隔离发布',releaseNotes:'第一行\n第二行',minSupportedVersionCode:1066,
    forceUpdate:true,requiresBackendUpdate:true};
  assert.equal((await admin('PATCH',base,{...settings,minSupportedVersionCode:versionCode+1})).body.code,'INVALID_APK_SETTINGS');
  const edit = await admin('PATCH',base,settings);
  assert.equal(edit.status,200,JSON.stringify(edit.body));
  assert.equal((await admin('PATCH',base,settings)).body.code,'APK_REVISION_CONFLICT');
  const editedRevision = edit.body.version.revision;
  assert.equal((await admin('POST',base+'/publish',{revision:editedRevision})).body.code,'APK_BACKEND_UPDATE_REQUIRED');
  assert.deepEqual(await (await publicGet(stable+'latest.json')).json(),legacy);
  const pure = await admin('PATCH',base,{...settings,revision:editedRevision,requiresBackendUpdate:false});
  const published = await admin('POST',base+'/publish',{revision:pure.body.version.revision});
  assert.equal(published.status,200,JSON.stringify(published.body));
  assert.equal(published.body.version.status,'published');
  assert.equal(published.body.version.publishedBy,'admin');
  const latest = await (await publicGet(stable+'latest.json')).json();
  assert.equal(latest.minSupportedVersionCode,versionCode);
  assert.equal(latest.apkUrl,origin+path);
  assert.equal(latest.sha256,fingerprint(bytes));
  const response = await publicGet(path,{headers:{Range:'bytes=1-3'}});
  assert.equal(response.status,206);
  assert.equal(response.headers.get('cache-control'),'private, no-store');
  assert.deepEqual(Buffer.from(await response.arrayBuffer()),bytes.subarray(1,4));

  const next = await admin('POST',versions,await readFile(newer));
  assert.equal(next.status,201,JSON.stringify(next.body));
  const nextBase = `${versions}/${next.body.version.versionCode}`;
  const minimum = await admin('PATCH',nextBase,{...settings,revision:next.body.version.revision,
    forceUpdate:false,requiresBackendUpdate:false});
  assert.equal(minimum.status,200,JSON.stringify(minimum.body));
  const competing = await Promise.all(Array.from({length:2},() =>
    admin('POST',nextBase+'/publish',{revision:minimum.body.version.revision})));
  assert.deepEqual(competing.map(result => result.status).sort(),[200,409]);
  const nextPublished = competing.find(result => result.status === 200);
  assert.equal(nextPublished.status,200,JSON.stringify(nextPublished.body));
  const latestWithoutForce = await (await publicGet(stable+'latest.json')).json();
  assert.equal(latestWithoutForce.versionCode,next.body.version.versionCode);
  assert.equal(latestWithoutForce.minSupportedVersionCode,1066);
  const nextWithdrawn = await admin('POST',nextBase+'/withdraw',{revision:nextPublished.body.version.revision});
  assert.equal(nextWithdrawn.status,200,JSON.stringify(nextWithdrawn.body));
  assert.equal((await publicGet(stable+`heart-diary-${next.body.version.versionCode}.apk`)).status,404);
  assert.equal((await (await publicGet(stable+'latest.json')).json()).versionCode,versionCode);
  assert.equal((await admin('POST',nextBase+'/publish',{revision:nextWithdrawn.body.version.revision})).body.code,'APK_STATUS_CONFLICT');
  const withdrawn = await admin('POST',base+'/withdraw',{revision:published.body.version.revision});
  assert.equal(withdrawn.body.version.status,'withdrawn');
  assert.equal(withdrawn.body.version.apkUrl,null);
  assert.equal((await publicGet(path)).status,404);
  assert.deepEqual(await (await publicGet(stable+'latest.json')).json(),legacy);
  assert.deepEqual(JSON.parse(await readFile(join(androidUpdatesDir,'latest.json'),'utf8')),legacy);
  assert.deepEqual(await readFile(join(androidApkManagementDir,`heart-diary-${versionCode}.apk`)),bytes);
});

test('withdrawing a version does not reset the high-water mark for new publications', {
  skip:!(older && newer && buildTools) && 'set M1_TEST_APK_OLDER, M1_TEST_APK_NEWER, M1_TEST_ANDROID_BUILD_TOOLS',
  timeout:60000,
}, async t => {
  const {admin} = await fixture(t,true);
  const earlier = (await admin('POST',versions,await readFile(older))).body.version;
  const latest = (await admin('POST',versions,await readFile(newer))).body.version;
  const path = `${versions}/${latest.versionCode}`;
  const released = (await admin('POST',path+'/publish',{revision:latest.revision})).body.version;
  assert.equal((await admin('POST',path+'/withdraw',{revision:released.revision})).status,200);
  assert.equal((await admin('POST',`${versions}/${earlier.versionCode}/publish`,{revision:earlier.revision})).body.code,
    'APK_VERSION_CONFLICT');
});
