/* Synthetic integration fixture. Run only in a new isolated Linux container. */
import assert from 'node:assert/strict';
import {fork, spawnSync} from 'node:child_process';
import {createHash, generateKeyPairSync, randomBytes, randomUUID, sign} from 'node:crypto';
import {once} from 'node:events';
import fs from 'node:fs';
import {fileURLToPath} from 'node:url';
import Database from '../../src/db/sqlite.mjs';
import {checkSchema, digests} from '../../src/backup/policy.mjs';
import {verifyBundle} from '../../src/backup/verify.mjs';
import {RecoveryManager} from '../../src/restore/manager.mjs';
import {importAlbumPhotos} from '../../src/db/migrations/012-album.mjs';
import {androidSignerSha256} from '../../src/updates/android.mjs';

const source = name => fileURLToPath(new URL('../../src/'+name, import.meta.url));
const sha = value => createHash('sha256').update(value).digest('hex');
const json = path => JSON.parse(fs.readFileSync(path, 'utf8'));
const write = (path,value,mode=0o640) => fs.writeFileSync(path,JSON.stringify(value),{flag:'wx',mode});
const release = '/updates/android/stable/';
const apk = Buffer.from('ARCH-04 synthetic update transport bytes');
const draftBytes = Buffer.from('ARCH-04 synthetic draft attachment bytes');
const draftHash = sha(draftBytes);
const draftList = '/api/v2/private-drafts';
const draft = draftList + '/diary/arch04-draft';
const draftFile = '/api/v2/private-draft-files/' + draftHash;
const mediaRoute = '/api/v1/media/arch04-original/';
const entryId = 'arch04-entry';
const entryComments = '/api/v2/entries/' + entryId + '/comments';
const albumComments = '/api/v2/album/arch04-album/comments';
const bundle = '/input/completed/arch04-portable';
const date = '2026-11-10';
const port = 47904;
const baseUrl = 'http://127.0.0.1:' + port;
const apiEnvironment = {PATH:process.env.PATH, M1_API_PORT:String(port), M1_PUBLICATION_MODE:'managed',
  HEART_DIARY_REQUIRE_DEVICE_BINDING:'1', HEART_DIARY_ANDROID_UPDATES_DIR:'/updates'};
const pub = {protocolVersion:1,publicationId:'arch04-origin',parentPublicationId:null,dataRootId:'arch04-origin',
  datasetEpoch:'arch04-epoch',authGeneration:'arch04-auth',schemaVersion:19,
  dbRelativePath:'roots/arch04-origin/db/main.sqlite',mediaRelativePath:'roots/arch04-origin/media',
  rootManifestSha256:'a'.repeat(64)};

async function request(method, route, {body, bytes, token, headers, status=200}={}) {
  const response = await fetch(baseUrl+route,{method, headers:{...(body===undefined?{}:{'content-type':'application/json'}),
    ...(token?{authorization:'Bearer '+token}:{}),...headers}, body:body===undefined?bytes:JSON.stringify(body)});
  const data = Buffer.from(await response.arrayBuffer());
  assert.equal(response.status,status,method+' '+route+' '+(response.status===status?'':data.toString()));
  return response.headers.get('content-type')?.includes('json') && data.length ? JSON.parse(data) : data;
}
const get = (route,token) => request('GET',route,{token});
const post = (route,body,token) => request('POST',route,{body,token});
const command = (ctx,payload,expectedRevision=null) => ({
  operationId:randomUUID(),deviceId:ctx.deviceId,datasetEpoch:ctx.datasetEpoch,expectedRevision,payload,
});

async function pair(passwords, role='peng') {
  const blocked = await request('POST','/api/v1/login',{body:{role,password:passwords[role]},status:401});
  assert.equal(blocked.code,'DEVICE_BINDING_REQUIRED');
  const admin = await post('/api/v1/login',{role:'admin',password:passwords.admin});
  const {privateKey,publicKey} = generateKeyPairSync('ec',{namedCurve:'prime256v1'});
  const installationId = randomUUID();
  async function prove(purpose) {
    const challenge = await post('/api/v2/device-auth/challenge',{purpose,installationId,
      ...(purpose==='register'?{publicKey:publicKey.export({type:'spki',format:'der'}).toString('base64')}:{})});
    const signature = sign('sha256',Buffer.from(challenge.payload,'base64'),privateKey).toString('base64');
    return post('/api/v2/device-auth/complete',{challengeId:challenge.challengeId,signature});
  }
  assert.equal((await prove('register')).state,'pending');
  await post('/api/v2/account-security/bind-installation',{installationId,targetRole:role,
    expectedBindingGeneration:0,adminPassword:passwords.admin},admin.token);
  const session = await prove('session');
  assert.equal((await get('/api/v2/device-auth/session',session.token)).role,role);
  return session;
}

async function verifyHttp(ctx, mediaSha) {
  const {token} = ctx;
  for (const route of ['/api/v2/entries','/api/v3/entries']) {
    assert.ok((await get(route,token)).entries.some(entry=>entry.id===entryId),route);
  }
  assert.ok(JSON.stringify(await get('/api/v3/entry-days?month=2026-11',token)).includes(date));
  assert.equal((await get(entryComments,token)).comments.length,1);
  assert.equal((await get(albumComments,token)).comments.length,1);
  assert.equal((await get(draftList,token)).rows[0].mutationId,'second');
  const history = (await get(draft+'/revisions',token)).rows;
  assert.equal(history.length,2);
  assert.deepEqual(history.find(row=>row.mutationId==='first').attachments,[draftHash]);
  assert.equal(sha(await get(draftFile,token)),draftHash);
  assert.equal(sha(await get(mediaRoute+'original',token)),mediaSha);
  assert.ok((await get(mediaRoute+'thumb',token)).length>0);
  const latest = await get(release+'latest.json');
  assert.equal(latest.sha256,sha(apk));
  assert.equal(sha(await get(new URL(latest.apkUrl).pathname)),latest.sha256);
}

function setupDirectory(path,uid,gid,mode) {
  fs.mkdirSync(path,{recursive:true});
  fs.chownSync(path,uid,gid);
  fs.chmodSync(path,mode);
}

function inspectDb(publication) {
  const db = new Database('/runtime/'+publication.dbRelativePath,{readonly:true,fileMustExist:true});
  try {
    assert.equal(checkSchema(db),19);
    assert.equal(db.pragma('integrity_check',{simple:true}),'ok');
    assert.deepEqual(db.pragma('foreign_key_check'),[]);
    assert.equal(db.pragma('journal_mode',{simple:true}),'wal');
    return {digests:digests(db),devices:db.prepare('SELECT count(*) FROM auth_installations').pluck().get()};
  } finally {db.close()}
}

async function producer() {
  assert.deepEqual(fs.readdirSync('/runtime'),[]);
  assert.deepEqual(fs.readdirSync('/publication'),[]);
  assert.deepEqual(fs.readdirSync('/updates'),[]);
  setupDirectory('/runtime/roots',0,20000,0o2750);
  setupDirectory('/runtime/roots/arch04-origin',10001,20000,0o2750);
  setupDirectory('/runtime/roots/arch04-origin/db',10001,20000,0o2750);
  setupDirectory('/vault',10002,10003,0o750);
  const passwords = Object.fromEntries(['peng','ping','admin'].map(role=>[role,randomBytes(32).toString('hex')]));
  write('/publication/current.json',pub);
  write('/publication/bootstrap.json',passwords);
  fs.chownSync('/publication/current.json',0,20000);
  fs.chownSync('/publication/bootstrap.json',0,20000);
  fs.writeFileSync('/updates/heart-diary-999999.apk',apk,{flag:'wx',mode:0o644});
  write('/updates/latest.json',{schemaVersion:1,packageName:'cn.heartdiary.community',channel:'stable',
    versionCode:999999,versionName:'arch04-synthetic',releaseTitle:'Synthetic',releaseNotes:'',
    apkUrl:'https://arch04.invalid'+release+'heart-diary-999999.apk',apkSizeBytes:apk.length,sha256:sha(apk),
    signerCertSha256:androidSignerSha256,publishedAt:'2026-11-10T00:00:00.000Z',minSupportedVersionCode:null},0o644);
  const child = fork(source('restore/run-as.mjs'),['10001','20000',source('server.mjs')],
    {cwd:'/tmp',env:apiEnvironment,stdio:['ignore','inherit','inherit','ipc']});
  try {
    const [ready] = await Promise.race([once(child,'message'),once(child,'exit').then(()=>{throw Error('API_EXIT')})]);
    assert.equal(ready.baseUrl,baseUrl);
    assert.equal(ready.uid,10001);
    const ctx = await pair(passwords), {token,deviceId,datasetEpoch} = ctx;
    const image = spawnSync('python3',['-c','from PIL import Image; import sys; Image.new("RGB", (16,16), "red").save(sys.stdout.buffer,"PNG")'],
      {env:{PATH:process.env.PATH,PYTHONPATH:'/opt/python'}});
    assert.equal(image.status,0,image.stderr.toString());
    const mediaSha=sha(image.stdout), assetId='arch04-original';
    const {uploadId} = await post('/api/v1/uploads',{deviceId,datasetEpoch,assetId,sha256:mediaSha,bytes:image.stdout.length,mime:'image/png'},token);
    const upload = '/api/v1/uploads/'+uploadId;
    await request('PUT',upload+'/content',{token,bytes:image.stdout,headers:{'x-m1-device-id':deviceId,'x-m1-dataset-epoch':datasetEpoch}});
    await post(upload+'/complete',{deviceId,datasetEpoch},token);
    await request('PUT','/api/v2/entries/'+entryId,{token,body:{apiVersion:2,...command(ctx,{entryId,date,time:null,
      text:'synthetic ARCH-04',why:'',mood:null,moodOptionId:null,stickerId:null,favorite:false,memorial:false,photos:[],expectedOrderRevision:0})}});
    await post(entryComments,command(ctx,{entryId,commentId:randomUUID(),content:'synthetic diary comment',stickerId:null,moodOptionId:null}),token);
    const db = new Database('/runtime/'+pub.dbRelativePath);
    try {
      const photo = {id:'arch04-album',fileKey:'synthetic/original.png',caption:'synthetic album'};
      assert.equal(importAlbumPhotos(db,{albumPhotos:[photo]},
        {keyMap:{[photo.fileKey]:{assetId,hasOriginal:true}}}).imported,1);
    } finally {db.close()}
    await post(albumComments,command(ctx,{commentId:randomUUID(),content:'synthetic album comment'}),token);
    await request('PUT',draftFile,{token,bytes:draftBytes});
    const editedAt=Date.now();
    for (const [mutationId,parentMutationId,attachments] of [['first',null,[draftHash]],['second','first',[]]]) {
      await request('PUT',draft,{token,body:{mutationId,parentMutationId,attachments,targetId:'arch04-draft',state:'active',
        editedAt:editedAt+(parentMutationId?1:0),content:{body:{text:'synthetic',date},fileMimes:attachments.map(()=> 'image/png')}}});
    }
    await verifyHttp(ctx,mediaSha);
    assert.equal(inspectDb(pub).devices,1);
    const gate='/publication/backup-gate.json', config='/publication/arch04-backup.json';
    write(gate,{id:'arch04-gate',publicationId:pub.publicationId,dataRootId:pub.dataRootId,state:'BACKUP'});
    write(config,{backupId:'arch04-portable',sourceRoot:'/source',publication:pub});
    for (const path of [gate,config]) fs.chownSync(path,0,20000);
    try {
      const result = spawnSync(process.execPath,[source('restore/run-as.mjs'),'10002','10003',source('backup/worker.mjs'),config],
        {encoding:'utf8',timeout:20000});
      assert.equal(result.status,0,result.stdout+result.stderr);
      const report=JSON.parse(result.stdout);
      assert.equal(report.sourceWriteDenied,true);
      assert.equal(report.sourceUnchanged,true);
      const checked=verifyBundle(report.bundle,{canaries:[...Object.values(passwords),token]});
      assert.deepEqual(checked.manifest.businessDigests,inspectDb(pub).digests);
      assert.deepEqual(checked.scanFiles.map(file=>file.path).sort(),
        ['COMPLETE','business.sqlite','manifest.json',...checked.manifest.media.map(file=>file.relativePath)].sort());
      console.log(JSON.stringify({mode:'managed',uid:ready.uid,port,schema:19,sourceInstallations:1,
        snapshot:{sourceWriteDenied:true,sourceUnchanged:true,authRows:checked.authRows,
          files:checked.scanFiles,digests:checked.manifest.businessDigests},http:'device binding, v2/v3, calendar, comments, drafts, media, stable and APK'}));
    } finally {fs.unlinkSync(gate)}
  } finally {
    if (child.exitCode===null) {
      const exit=once(child,'exit');child.kill('SIGTERM');assert.deepEqual(await exit,[0,null]);
      console.log('managed SIGTERM exit 0');
    }
  }
}

async function consumer() {
  assert.deepEqual(fs.readdirSync('/runtime/roots'),[]);
  assert.equal(fs.existsSync('/runtime/control/current.json'),false);
  setupDirectory('/vault',10002,10003,0o750);
  const expected=verifyBundle(bundle), mediaSha=expected.assets[0].sha256;
  const manager = new RecoveryManager('/runtime');
  try {
    const empty=await manager.start();
    assert.equal(empty.healthy,false);
    assert.equal((await request('GET','/api/v2/entries',{status:503})).code,'MAINTENANCE');
    assert.equal((await get(release+'latest.json')).sha256,sha(apk));
    const {publication} = await manager.initialize({bundle});
    assert.equal(manager.status.baseUrl,baseUrl);
    assert.equal(manager.status.uid,10001);
    assert.notEqual(publication.dataRootId,pub.dataRootId);
    assert.notEqual(publication.datasetEpoch,pub.datasetEpoch);
    assert.notEqual(publication.authGeneration,pub.authGeneration);
    assert.deepEqual(inspectDb(publication),{digests:expected.manifest.businessDigests,devices:0});
    const credentials = publication => json('/runtime/secrets/'+publication.publicationId+'.json');
    const ctx=await pair(credentials(publication));
    await verifyHttp(ctx,mediaSha);
    const ping=await pair(credentials(publication),'ping');
    assert.deepEqual((await get(draftList,ping.token)).rows,[]);
    assert.equal((await request('GET',draftFile,{token:ping.token,status:404})).code,'NOT_FOUND');
    const damaged='/tmp/arch04-damaged';
    fs.cpSync(bundle,damaged,{recursive:true});
    fs.appendFileSync(damaged+'/business.sqlite','tampered');
    await assert.rejects(manager.restore({bundle:damaged}),/BUNDLE_INTEGRITY_FAILURE/);
    assert.deepEqual(json('/runtime/control/current.json'),publication);
    await verifyHttp(ctx,mediaSha);
    const replacement=(await manager.restore({bundle})).publication;
    assert.equal(replacement.parentPublicationId,publication.publicationId);
    const target=json('/runtime/control/rollback-target.json');
    assert.equal(target.parentPublicationId,publication.publicationId);
    assert.deepEqual(verifyBundle(target.bundle).manifest.businessDigests,expected.manifest.businessDigests);
    assert.deepEqual(inspectDb(replacement),{digests:expected.manifest.businessDigests,devices:0});
    await request('GET','/api/v2/entries',{token:ctx.token,status:401});
    const repaired=await pair(credentials(replacement));
    await verifyHttp(repaired,mediaSha);
    const oldProcess=manager.api;
    await manager.finish();
    assert.equal(oldProcess.exitCode,0);
    await verifyHttp(repaired,mediaSha);
    const review=await manager.reviewRollback();
    const rolled=(await manager.rollback({protectionId:review.protectionId,reviewedDiffHash:review.diffHash})).publication;
    assert.equal(rolled.parentPublicationId,replacement.publicationId);
    assert.deepEqual(inspectDb(rolled),{digests:expected.manifest.businessDigests,devices:0});
    await verifyHttp(await pair(credentials(rolled)),mediaSha);
    console.log(JSON.stringify({mode:'coordinated',schema:19,port,uid:manager.status.uid,reviewedRollback:true,
      initialGate:503,tamperRejected:true,currentUnchangedOnTamper:true,atomicSwitch:true,protectionBundleVerified:true,
      deviceRegistrationsReset:true,repairedDevice:true,oldSessionRejected:true,draftRoleIsolation:true,
      draftsAndRevisionsPreserved:true,mediaSha,draftHash,apkSha:sha(apk),restartExit:oldProcess.exitCode}));
  } finally {
    const child=manager.api;
    await manager.stop();
    if(child) assert.equal(child.exitCode,0);
    console.log('recovery child SIGTERM exit 0');
  }
}

assert.equal(process.getuid(),0);
assert.equal(fs.existsSync('/lab/tools/runtime/database.mjs'),false);
assert.equal(fs.existsSync('/app/tools'),false);
if(process.argv[2]==='producer')await producer();
else if(process.argv[2]==='consumer')await consumer();
else if(process.argv[2]==='missing-release') {
  const manager=new RecoveryManager('/runtime');
  try {
    await assert.rejects(manager.start(),{message:'CONFIGURED_STABLE_RELEASE_UNAVAILABLE'});
    await assert.rejects(manager.control('drain'),{message:'API_UNAVAILABLE'});
    assert.equal(fs.existsSync('/runtime/control/current.json'),false);
    assert.equal(fs.existsSync('/runtime/control/maintenance.json'),false);
    console.log('Configured empty release rejected before publication or maintenance');
  } finally {await manager.stop()}
} else throw Error('FIXTURE_MODE_REQUIRED');
