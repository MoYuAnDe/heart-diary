import './support/android-test-env.mjs';
import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {mkdtemp, rm, writeFile} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import test from 'node:test';
import http from 'node:http';

import {contractHttp} from './support/arch-01-http.mjs';
import {androidPackage,androidSignerSha256,legacyAndroidSignerSha256} from '../src/updates/android.mjs';
const prefix='/updates/android/stable/';
const name='heart-diary-1070.apk';
const ticketPath=prefix+'ticket/'+name;
async function fixture(t){
  const directory=await mkdtemp(join(tmpdir(),'heart-diary-bound-release-'));
  t.after(()=>rm(directory,{recursive:true,force:true}));
  const bytes=Buffer.from('isolated transport fixture');
  await writeFile(join(directory,name),bytes);
  await writeFile(join(directory,'latest.json'),JSON.stringify({
    schemaVersion:1,packageName:'cn.heartdiary.community',channel:'stable',versionCode:1070,
    versionName:'isolated',releaseTitle:'isolated test',releaseNotes:'',
    apkUrl:'https://admin.example'+prefix+name,apkSizeBytes:bytes.length,sha256:createHash('sha256').update(bytes).digest('hex'),
    signerCertSha256:'2222222222222222222222222222222222222222222222222222222222222222',
    publishedAt:'2026-11-22T12:00:00.000Z',minSupportedVersionCode:null,
  }));
  let time=Date.UTC(2026,10,22,12);
  const {request,handler,db}=contractHttp(t,{schemaVersion:20,now:()=>time,
    services:{config:{androidUpdatesDir:directory,adminOrigin:'https://admin.example'}}});
  const server=http.createServer(handler);
  await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
  t.after(()=>new Promise(resolve=>{server.close(resolve);server.closeAllConnections()}));
  return {request,db,bytes,advance:ms=>{time+=ms},fetch:(path,options)=>fetch(`http://127.0.0.1:${server.address().port}${path}`,options)};
}

test('update files require a bound device before reading the manifest or bytes',async t=>{
  const {request,db}=await fixture(t);
  const manifest=await request('GET',prefix+'latest.json',{device:null});
  const apk=await request('HEAD',prefix+name,{device:null});
  assert.deepEqual([manifest.status,apk.status],[401,401]);
  assert.equal((await request('POST',ticketPath,{device:null})).status,401);
  assert.equal((await request('GET',prefix+'latest.json',{device:'device-admin'})).status,403);
  assert.equal((await request('GET',prefix+'latest.json',{device:'device-a'})).status,200);
  db.prepare("UPDATE auth_installations SET current_device_id=NULL,state='pending' WHERE current_device_id='device-a'").run();
  assert.equal((await request('GET',prefix+'latest.json',{device:'device-a'})).body.code,'DEVICE_BINDING_REQUIRED');
});

test('the APK ticket is session-bound, single-use, and renewable across byte ranges',async t=>{
  const fixtureData=await fixture(t);
  const {request,bytes,db}=fixtureData;
  const download=(ticket,token,range)=>fixtureData.fetch(prefix+name,{headers:{
    authorization:`Bearer ${token.repeat(64)}`,'x-apk-download-ticket':ticket,range,
  }});
  const issued=await request('POST',ticketPath);
  assert.equal(issued.status,200);
  const {ticket}=issued.body;
  for(const token of ['b','c']) assert.equal((await download(ticket,token,'bytes=0-2')).status,403);
  const response=await download(ticket,'a','bytes=0-2');
  assert.equal(response.status,206);
  assert.equal(response.headers.get('cache-control'),'private, no-store');
  assert.deepEqual(Buffer.from(await response.arrayBuffer()),bytes.subarray(0,3));
  assert.equal((await download(ticket,'a','bytes=3-')).status,403);
  const retry=(await request('POST',ticketPath)).body.ticket;
  const resumed=await download(retry,'a','bytes=3-');
  assert.equal(resumed.status,206);
  assert.deepEqual(Buffer.from(await resumed.arrayBuffer()),bytes.subarray(3));
  const revoked=(await request('POST',ticketPath)).body.ticket;
  db.prepare("UPDATE device_sessions SET revoked_at=1 WHERE device_id='device-a'").run();
  assert.equal((await download(revoked,'a','bytes=0-')).status,401);
});

test('expired tickets fail and ticket issue is rate limited per device',async t=>{
  const {request,advance}=await fixture(t);
  const first=await request('POST',ticketPath);
  for(let count=1;count<12;count++) assert.equal((await request('POST',ticketPath)).status,200);
  const limited=await request('POST',ticketPath);
  assert.equal(limited.status,429);
  assert.equal(limited.headers['retry-after'],'60');
  assert.equal((await request('POST',ticketPath,{device:'device-c'})).status,200);
  advance(60_000);
  assert.equal((await request('HEAD',prefix+name,{headers:{'x-apk-download-ticket':first.body.ticket}})).status,403);
  assert.equal((await request('POST',ticketPath)).status,200);
});

test('the original production client only sees releases signed with its existing certificate',async t=>{
  const dir=await mkdtemp(join(tmpdir(),'heart-diary-production-signers-'));
  t.after(()=>rm(dir,{recursive:true,force:true}));
  const bytes=Buffer.from('synthetic update transport test');
  const make=(versionCode,signerCertSha256)=>({
    versionCode,versionName:'isolated-'+versionCode,packageName:androidPackage,signerCertSha256,
    sha256:createHash('sha256').update(bytes).digest('hex'),apkSizeBytes:bytes.length,
    revision:1,status:'published',publishedAt:'2026-11-27T00:00:00.000Z',
    uploadedAt:'2026-11-27T00:00:00.000Z',publishedBy:'admin',releaseTitle:'Isolated',releaseNotes:'',
    minSupportedVersionCode:null,forceUpdate:false,requiresBackendUpdate:false,
  });
  const versions=[make(1080,legacyAndroidSignerSha256),make(1081,androidSignerSha256),make(1082,androidSignerSha256)];
  for(const row of versions) await writeFile(join(dir,'heart-diary-'+row.versionCode+'.apk'),bytes);
  await writeFile(join(dir,'versions.json'),JSON.stringify({schemaVersion:1,versions}));
  const {request}=contractHttp(t,{schemaVersion:20,services:{config:{
    androidApkManagementDir:dir,adminOrigin:'https://admin.example',
  }}});
  const headers={'x-android-signer-sha256':androidSignerSha256};
  const oldClient=await request('GET',prefix+'latest.json');
  const newClient=await request('GET',prefix+'latest.json',{headers});
  assert.deepEqual([oldClient.status,oldClient.body.versionCode,oldClient.body.signerCertSha256],[200,1080,legacyAndroidSignerSha256]);
  assert.deepEqual([newClient.status,newClient.body.versionCode,newClient.body.signerCertSha256],[200,1082,androidSignerSha256]);
  const newTicket=prefix+'ticket/heart-diary-1082.apk';
  assert.equal((await request('POST',newTicket)).status,404);
  assert.equal((await request('POST',newTicket,{headers})).status,200);
  assert.equal((await request('POST',newTicket,{headers,device:null})).status,401);
});
