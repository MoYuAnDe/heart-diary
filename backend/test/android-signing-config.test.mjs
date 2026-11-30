import assert from 'node:assert/strict';
import {execFileSync} from 'node:child_process';
import test from 'node:test';

test('Configured signer rotation retains old-signer history and serves each client only its signer', () => {
  const script = `
    import assert from 'node:assert/strict';
    import {mkdtemp,writeFile,rm} from 'node:fs/promises';
    import {join} from 'node:path';
    import {tmpdir} from 'node:os';
    import {androidSignerSha256,legacyAndroidSignerSha256,validAndroidApkIdentity,readAvailableAndroidRelease} from './src/updates/android.mjs';
    import {contractHttp} from './test/support/arch-01-http.mjs';
    const root=await mkdtemp(join(tmpdir(),'configured-signing-'));
    const cleanup=[];
    try {
      assert.notEqual(androidSignerSha256,legacyAndroidSignerSha256);
      const make=(versionCode,signerCertSha256)=>({versionCode,versionName:'qa-'+versionCode,
        packageName:'org.example.diary.test',signerCertSha256,sha256:'a'.repeat(64),apkSizeBytes:1,
        status:'published',revision:1,publishedAt:'2026-11-26T00:00:00.000Z',uploadedAt:'2026-11-26T00:00:00.000Z',
        publishedBy:'admin',releaseTitle:'QA',releaseNotes:'',minSupportedVersionCode:null,forceUpdate:false,requiresBackendUpdate:false});
      const versions=[make(1095,androidSignerSha256),make(1094,androidSignerSha256),make(1093,legacyAndroidSignerSha256)];
      for(const v of versions){assert.ok(validAndroidApkIdentity(v));await writeFile(join(root,'heart-diary-'+v.versionCode+'.apk'),'x');}
      assert.equal(validAndroidApkIdentity({...versions[0],signerCertSha256:'0'.repeat(64)}),false);
      await writeFile(join(root,'versions.json'),JSON.stringify({schemaVersion:1,versions}));
      const config={androidApkManagementDir:root,adminOrigin:'https://admin.test'};
      assert.equal((await readAvailableAndroidRelease(config)).versionCode,1095);
      assert.equal((await readAvailableAndroidRelease(config,undefined,legacyAndroidSignerSha256)).versionCode,1093);
      const {request}=contractHttp({after:f=>cleanup.push(f)},{schemaVersion:20,services:{config}});
      const path='/updates/android/stable/';
      const old=await request('GET',path+'latest.json');
      assert.equal(old.status,200);assert.equal(old.body.versionCode,1093);
      const headers={'x-android-signer-sha256':androidSignerSha256};
      const fresh=await request('GET',path+'latest.json',{headers});
      assert.equal(fresh.status,200);assert.equal(fresh.body.versionCode,1095);
      assert.equal((await request('POST',path+'ticket/heart-diary-1095.apk')).status,404);
      assert.equal((await request('POST',path+'ticket/heart-diary-1095.apk',{headers})).status,200);
      assert.equal((await request('GET',path+'latest.json',{headers:{'x-android-signer-sha256':'0'.repeat(64)}})).status,400);
      assert.equal((await request('GET',path+'latest.json',{device:null,headers})).status,401);
    } finally {for(const f of cleanup.reverse())await f();await rm(root,{recursive:true,force:true});}
  `;
  execFileSync(process.execPath,['--input-type=module','-e',script],{
    cwd:new URL('..',import.meta.url),env:{...process.env,HEART_DIARY_ANDROID_APK_PACKAGE_NAME:'org.example.diary.test',HEART_DIARY_ANDROID_SIGNER_SHA256:'a'.repeat(64),HEART_DIARY_ANDROID_LEGACY_SIGNER_SHA256:'b'.repeat(64)},
    windowsHide:true,stdio:'pipe',timeout:30000,
  });
});
