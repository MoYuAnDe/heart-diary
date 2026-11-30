import assert from 'node:assert/strict';
import {spawnSync} from 'node:child_process';
import test from 'node:test';
import {loadRuntimeConfig, recoveryApiEnvironment} from '../src/config/runtime.mjs';

test('self-hosted package configuration accepts an explicit Android package and survives recovery', () => {
  const env = {HEART_DIARY_ANDROID_APK_PACKAGE_NAME:'org.example.diary',
    HEART_DIARY_ANDROID_SIGNER_SHA256:'a'.repeat(64),
    HEART_DIARY_ANDROID_LEGACY_SIGNER_SHA256:'b'.repeat(64)};
  const config = loadRuntimeConfig(env, {recoveryBase:'/runtime'});
  const recovered = loadRuntimeConfig(recoveryApiEnvironment(config, env));
  assert.equal(config.androidApkPackageName, 'org.example.diary');
  assert.equal(recovered.androidApkPackageName, 'org.example.diary');
  assert.equal(recovered.androidSignerSha256, 'a'.repeat(64));
  assert.equal(recovered.androidLegacySignerSha256, 'b'.repeat(64));
  for (const name of ['', 'one', 'com..diary', 'com.7diary', '../diary', 'com.example\nBAD']) {
    assert.throws(() => loadRuntimeConfig({HEART_DIARY_ANDROID_APK_PACKAGE_NAME:name}),
      {message:'INVALID_HEART_DIARY_ANDROID_APK_PACKAGE_NAME'});
  }
});

test('invalid signer configuration is rejected before release validation', () => {
  for (const value of ['not-a-digest','a'.repeat(63),'A'.repeat(64),'a'.repeat(64)+'\n']) {
    assert.throws(() => loadRuntimeConfig({HEART_DIARY_ANDROID_SIGNER_SHA256:value}),
      {message:'INVALID_HEART_DIARY_ANDROID_SIGNER_SHA256'});
  }
  assert.throws(() => loadRuntimeConfig({HEART_DIARY_ANDROID_LEGACY_SIGNER_SHA256:'b'.repeat(64)}),
    {message:'ANDROID_PRIMARY_SIGNER_REQUIRED'});
});

function evaluate(env, assertions) {
  const childEnv = {...process.env};
  for (const key of ['HEART_DIARY_ANDROID_APK_PACKAGE_NAME','HEART_DIARY_ANDROID_SIGNER_SHA256',
    'HEART_DIARY_ANDROID_LEGACY_SIGNER_SHA256']) delete childEnv[key];
  Object.assign(childEnv, env);
  const module = new URL('../src/updates/android.mjs', import.meta.url);
  const child = spawnSync(process.execPath, ['--input-type=module','-e',
    `import assert from 'node:assert/strict'; import * as updates from ${JSON.stringify(module.href)}; ${assertions}`],
    {env:childEnv,encoding:'utf8'});
  assert.equal(child.status, 0, child.stderr);
}

test('unconfigured installs trust no APK certificate', () => {
  evaluate({}, `
    assert.equal(updates.androidPackage, 'cn.heartdiary.community');
    assert.equal(updates.validAndroidSigner('a'.repeat(64)), false);
    assert.equal(updates.validAndroidSigner(undefined), false);
    assert.equal(updates.validAndroidApkIdentity({packageName:updates.androidPackage,
      versionCode:1,versionName:'1',sha256:'c'.repeat(64),apkSizeBytes:1}), false);
  `);
});

test('APK identity validation requires the configured package and configured signing certificate', () => {
  evaluate({HEART_DIARY_ANDROID_APK_PACKAGE_NAME:'org.example.diary',
    HEART_DIARY_ANDROID_SIGNER_SHA256:'a'.repeat(64),HEART_DIARY_ANDROID_LEGACY_SIGNER_SHA256:'b'.repeat(64)}, `
    const identity={packageName:'org.example.diary',signerCertSha256:'a'.repeat(64),
      versionCode:1,versionName:'1',sha256:'c'.repeat(64),apkSizeBytes:1};
    assert.equal(updates.validAndroidApkIdentity(identity), true);
    assert.equal(updates.validAndroidApkIdentity({...identity,packageName:'org.example.other'}), false);
    assert.equal(updates.validAndroidApkIdentity({...identity,signerCertSha256:'d'.repeat(64)}), false);
    assert.equal(updates.validAndroidSigner('b'.repeat(64)), true);
  `);
});
