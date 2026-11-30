import './support/android-test-env.mjs';
import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {mkdir, mkdtemp, rm, writeFile} from 'node:fs/promises';
import http from 'node:http';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import test from 'node:test';
import {serveAndroidUpdates} from '../src/updates/android.mjs';
import {androidUpdateAccess} from '../src/updates/device-access.mjs';

const prefix='/updates/android/stable/';
const apkPath=prefix+'heart-diary-1042.apk';
const latest=prefix+'latest.json';
const bytes=Buffer.from('1041 transport fixture; this file is not an installable APK');
const manifest={
 schemaVersion:1,packageName:'cn.heartdiary.community',channel:'stable',versionCode:1042,versionName:'1042-test',
 releaseTitle:'隔离更新验证',releaseNotes:'显示版本和大小',
 apkUrl:'https://diary.example.com'+apkPath,apkSizeBytes:bytes.length,
 sha256:createHash('sha256').update(bytes).digest('hex'),
 signerCertSha256:'2222222222222222222222222222222222222222222222222222222222222222',
 publishedAt:'2026-11-09T11:00:00.000Z',minSupportedVersionCode:null
};

async function fixture(t){
 const root=await mkdtemp(join(tmpdir(),'heart-diary-1041-route-'));
 t.after(()=>rm(root,{recursive:true,force:true}));
 const directory=join(root,'updates');
 await mkdir(directory);
 let current=directory;
 const device={deviceId:'test',sessionId:'session',sessionGeneration:1,datasetEpoch:'epoch',authGeneration:'auth'};
 const security={access:androidUpdateAccess(Date.now,()=>{}),authorize:()=>device};
 const server=http.createServer(async(req,res)=>{
  if(await serveAndroidUpdates(req,res,current,{},security))return;
  res.writeHead(401,{'content-type':'application/json'});
  res.end(JSON.stringify({code:'UNAUTHENTICATED'}));
 });
 await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
 t.after(()=>new Promise(resolve=>{server.close(resolve);server.closeAllConnections()}));
 const base='http://127.0.0.1:'+server.address().port;
 return {directory,request:async (path,options)=>{
  if(path!==apkPath)return fetch(base+path,options);
  const issue=await fetch(base+prefix+'ticket/'+apkPath.slice(prefix.length),{method:'POST'});
  if(!issue.ok)return issue;
  return fetch(base+path,{...options,headers:{...options?.headers,'x-apk-download-ticket':(await issue.json()).ticket}});
 },config:value=>{current=value}};
}

test('empty stable, missing storage, and unrelated business route stay distinct',async t=>{
 const f=await fixture(t);
 let response=await f.request(latest);
 assert.equal(response.status,404);
 assert.deepEqual(await response.json(),{code:'NO_STABLE_RELEASE'});
 response=await f.request(latest,{method:'POST'});
 assert.equal(response.status,405);
 assert.equal(response.headers.get('allow'),'GET, HEAD');
 response=await f.request('/api/v2/home');
 assert.equal(response.status,401);
 assert.deepEqual(await response.json(),{code:'UNAUTHENTICATED'});
 f.config(undefined);
 response=await f.request(latest);
 assert.equal(response.status,503);
 assert.deepEqual(await response.json(),{code:'UPDATES_UNAVAILABLE'});
 f.config(join(f.directory,'does-not-exist'));
 response=await f.request(latest);
 assert.equal(response.status,503);
});

test('valid manifest stays uncached; complete versioned APK supports HEAD and single-byte ranges',async t=>{
 const f=await fixture(t);
 await writeFile(join(f.directory,'heart-diary-1042.apk'),bytes);
 await writeFile(join(f.directory,'latest.json'),JSON.stringify(manifest));
 let response=await f.request(latest);
 assert.equal(response.status,200);
 assert.equal(response.headers.get('cache-control'),'no-store');
 assert.deepEqual(await response.json(),manifest);
 response=await f.request(apkPath,{method:'HEAD'});
 assert.equal(response.status,200);
 assert.equal(response.headers.get('content-length'),String(bytes.length));
 assert.equal(response.headers.get('accept-ranges'),'bytes');
 assert.equal((await response.arrayBuffer()).byteLength,0);
 response=await f.request(apkPath);
 assert.equal(response.status,200);
 assert.equal(response.headers.get('content-type'),'application/vnd.android.package-archive');
 assert.equal(response.headers.get('cache-control'),'private, no-store');
 assert.deepEqual(Buffer.from(await response.arrayBuffer()),bytes);
 response=await f.request(apkPath,{headers:{Range:'bytes=12-'}});
 assert.equal(response.status,206);
 assert.equal(response.headers.get('content-length'),String(bytes.length-12));
 assert.equal(response.headers.get('content-range'),`bytes 12-${bytes.length-1}/${bytes.length}`);
 assert.deepEqual(Buffer.from(await response.arrayBuffer()),bytes.subarray(12));
 response=await f.request(apkPath,{headers:{Range:'bytes=-3'}});
 assert.equal(response.status,206);
 assert.deepEqual(Buffer.from(await response.arrayBuffer()),bytes.subarray(-3));
 response=await f.request(apkPath,{headers:{Range:'bytes=999-,0-1'}});
 assert.equal(response.status,416);
 assert.equal(response.headers.get('content-range'),`bytes */${bytes.length}`);
});

test('missing or mismatched APK rejects latest; unrelated files and staging artifacts are not served',async t=>{
 const f=await fixture(t);
 await writeFile(join(f.directory,'latest.json'),JSON.stringify(manifest));
 assert.equal((await f.request(latest)).status,503);
 await writeFile(join(f.directory,'heart-diary-1042.apk'),bytes.subarray(0,-1));
 assert.equal((await f.request(latest)).status,503);
 await writeFile(join(f.directory,'heart-diary-1042.apk'),bytes);
 for(const changed of [{apkUrl:'https://unexpected.example/private.apk'},{signerCertSha256:'0'.repeat(64)},{releaseNotes:'a',privateDiaryContent:'never serve'}]){
  await writeFile(join(f.directory,'latest.json'),JSON.stringify({...manifest,...changed}));
  assert.equal((await f.request(latest)).status,503);
 }
 await writeFile(join(f.directory,'secrets.json'),'not update data');
 for(const url of [prefix+'secrets.json',prefix+'.publish.apk.part',prefix+'heart-diary-1042.apk?path=secrets.json',prefix+'%68eart-diary-1042.apk']){
  assert.ok([400,404].includes((await f.request(url)).status),url);
 }
});
