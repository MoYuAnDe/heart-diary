import assert from 'node:assert/strict';
import {mkdtempSync, rmSync, writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import test from 'node:test';
import {spawnSync} from 'node:child_process';
import {loadRuntimeConfig, readStartupJson, recoveryApiEnvironment} from '../src/config/runtime.mjs';

test('normal and recovery launch resolve the same options and filter the child environment', t => {
  const dir = mkdtempSync(join(tmpdir(),'arch04-updates-'));
  t.after(() => rmSync(dir,{recursive:true,force:true}));
  const env = {M1_PUBLICATION_MODE:'managed', M1_API_HOST:'0.0.0.0', M1_API_PORT:'8080',
    HEART_DIARY_REQUIRE_DEVICE_BINDING:'1', HEART_DIARY_ANDROID_UPDATES_DIR:dir, M1_TEST_MODE:'1',
    UNRELATED_SECRET:'synthetic-only'};
  const normal = loadRuntimeConfig(env);
  const manager = loadRuntimeConfig(env,{recoveryBase:'/runtime/experiments/test'});
  const childEnv = recoveryApiEnvironment(manager,env);
  assert.deepEqual(Object.keys(childEnv).sort(),['HEART_DIARY_ANDROID_UPDATES_DIR','HEART_DIARY_REQUIRE_DEVICE_BINDING',
    'M1_API_HOST','M1_API_PORT','M1_PUBLICATION_MODE','M1_RUNTIME_BASE','PATH','PYTHONPATH']);
  const restored = loadRuntimeConfig(childEnv);
  for (const key of ['apiHost','apiPort','androidUpdatesDir','requireDeviceBinding']) {
    assert.equal(restored[key],normal[key],key);
  }
  assert.equal(restored.base,'/runtime/experiments/test');
  assert.equal(restored.mode,'coordinated');
  assert.equal(restored.testMode,false);
  assert.equal(loadRuntimeConfig({}).apiPort,0);
  assert.equal(loadRuntimeConfig({}).requireDeviceBinding,false);
});

test('configuration failures identify the setting without exposing bootstrap content', t => {
  const dir = mkdtempSync(join(tmpdir(),'arch04-config-'));
  t.after(() => rmSync(dir,{recursive:true,force:true}));
  const bootstrap = join(dir,'bootstrap.json');
  writeFileSync(bootstrap,'invalid synthetic bootstrap secret');
  assert.throws(() => readStartupJson(bootstrap,'BOOTSTRAP'),{message:'BOOTSTRAP_REQUIRED_OR_INVALID'});
  for (const [key,value,code] of [
    ['M1_PUBLICATION_MODE','local','INVALID_PUBLICATION_MODE'],
    ['M1_API_HOST','::','INVALID_API_HOST'],
    ['M1_API_PORT','65536','INVALID_API_PORT'],
    ['HEART_DIARY_REQUIRE_DEVICE_BINDING','on','INVALID_HEART_DIARY_REQUIRE_DEVICE_BINDING'],
    ['HEART_DIARY_ANDROID_UPDATES_DIR','relative','INVALID_HEART_DIARY_ANDROID_UPDATES_DIR'],
    ['HEART_DIARY_ANDROID_UPDATES_DIR',bootstrap,'INVALID_HEART_DIARY_ANDROID_UPDATES_DIR'],
    ['HEART_DIARY_ANDROID_UPDATES_DIR',join(dir,'missing'),'INVALID_HEART_DIARY_ANDROID_UPDATES_DIR'],
  ]) assert.throws(() => loadRuntimeConfig({[key]:value}),{message:code});
  assert.throws(() => loadRuntimeConfig({M1_PUBLICATION_MODE:'coordinated'}),{message:'INVALID_RUNTIME_BASE'});
});

test('admin console requires one explicit HTTPS origin and preserves it in recovery startup', () => {
  const configured = 'https://localhost:4443';
  const config = loadRuntimeConfig({M1_ADMIN_ORIGIN:configured},{recoveryBase:'/runtime'});
  assert.equal(config.adminOrigin,configured);
  assert.equal(recoveryApiEnvironment(config).M1_ADMIN_ORIGIN,configured);
  assert.equal(loadRuntimeConfig({}).adminOrigin,undefined);
  for (const value of ['','*','http://localhost:4443','https://localhost:4443/admin/',
    'https://user@localhost:4443','https://localhost:4443?origin=other']) {
    assert.throws(() => loadRuntimeConfig({M1_ADMIN_ORIGIN:value}),{message:'INVALID_M1_ADMIN_ORIGIN'});
  }
});

test('bounded upload timeout survives recovery and rejects unlimited or malformed values', () => {
  assert.equal(loadRuntimeConfig({}).requestTimeoutMs,10000);
  const config=loadRuntimeConfig({HEART_DIARY_REQUEST_TIMEOUT_MS:'1800000'},{recoveryBase:'/runtime'});
  assert.equal(config.requestTimeoutMs,1800000);
  assert.equal(loadRuntimeConfig(recoveryApiEnvironment(config)).requestTimeoutMs,1800000);
  for(const value of ['0','9999','3600001','-1','1e6','abc','']) {
    assert.throws(()=>loadRuntimeConfig({HEART_DIARY_REQUEST_TIMEOUT_MS:value}),
      {message:'INVALID_HEART_DIARY_REQUEST_TIMEOUT_MS'});
  }
});

test('explicit package configuration isolates the update verifier and survives recovery startup', () => {
  const setting = 'HEART_DIARY_ANDROID_APK_PACKAGE_NAME';
  const qa = 'org.example.diary.test';
  const config = loadRuntimeConfig({[setting]: qa}, {recoveryBase: '/runtime'});
  assert.equal(recoveryApiEnvironment(config)[setting], qa);
  assert.throws(() => loadRuntimeConfig({[setting]: 'invalid-package'}), {
    message: 'INVALID_HEART_DIARY_ANDROID_APK_PACKAGE_NAME',
  });
  const module = new URL('../src/updates/android.mjs', import.meta.url);
  const child = spawnSync(process.execPath, ['--input-type=module', '-e', `
    import assert from 'node:assert/strict';
    import {validAndroidApkIdentity, androidSignerSha256} from ${JSON.stringify(module.href)};
    const identity = {versionCode:1090, versionName:'test', signerCertSha256:androidSignerSha256,
      sha256:'0'.repeat(64), apkSizeBytes:1};
    assert.equal(validAndroidApkIdentity({...identity, packageName:'org.example.diary.test'}), true);
    assert.equal(validAndroidApkIdentity({...identity, packageName:'cn.heartdiary.community'}), false);
  `], {env: {...process.env, [setting]: qa, HEART_DIARY_ANDROID_SIGNER_SHA256:'a'.repeat(64)}, encoding: 'utf8'});
  assert.equal(child.status, 0, child.stderr);
});
