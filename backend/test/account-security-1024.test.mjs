import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import crypto from 'node:crypto';
import http from 'node:http';
import {spawnSync} from 'node:child_process';
import {startBusiness as startBusinessLab,publication,uid,evidence} from './support/business-lab.mjs';
import {query,command as entryCommand,put as putEntry} from './support/entry-v2.mjs';

const base='/api/v2/account-security',roles=['peng','ping','admin'];
const startBusiness=()=>startBusinessLab({managed:true});
const passwords=JSON.parse(fs.readFileSync('/publication/bootstrap.json'));
const fresh=()=>crypto.randomBytes(28).toString('hex');
async function createEntry(l,s){const envelope=entryCommand(s),r=await putEntry(l,s,envelope);assert.equal(r.status,200);return {...r,id:envelope.payload.entryId,envelope}}
async function uploaded(l,s){const generated=spawnSync('python3',['-c',"import io,sys;from PIL import Image;b=io.BytesIO();Image.new('RGB',(24,16),(75,120,190)).save(b,format='PNG');sys.stdout.buffer.write(b.getvalue())"],{env:{PATH:process.env.PATH,PYTHONPATH:'/opt/python'}});assert.equal(generated.status,0);const content=generated.stdout,assetId=uid('security-asset'),stamp={deviceId:s.deviceId,datasetEpoch:s.datasetEpoch};const started=await l.request('POST','/api/v1/uploads',{...stamp,assetId,sha256:crypto.createHash('sha256').update(content).digest('hex'),bytes:content.length,mime:'image/png'},s);assert.equal(started.status,200);const sent=await l.raw('PUT','/api/v1/uploads/'+started.data.uploadId+'/content',content,s,{'x-m1-device-id':s.deviceId,'x-m1-dataset-epoch':s.datasetEpoch});assert.equal(sent.status,200);assert.equal((await l.request('POST','/api/v1/uploads/'+started.data.uploadId+'/complete',stamp,s)).status,200);return {assetId}}
const post=(l,path,body,s)=>l.request('POST',base+path,body,s);
const list=(l,s,role=s.role)=>l.request('GET',base+'/devices?role='+role,undefined,s);
async function signIn(l,role,password=passwords[role],device,deviceName){const r=await l.request('POST','/api/v1/login',{role,password,...(device?{deviceId:device.deviceId,deviceCredential:device.deviceCredential}:{}),...(deviceName===undefined?{}:{deviceName})});return r.status===200?{...r,data:{...r.data,role,...(device?.deviceCredential?{deviceCredential:device.deviceCredential}:{})}}:r}
async function session(l,role='peng',device,deviceName){const r=await signIn(l,role,passwords[role],device,deviceName);assert.equal(r.status,200);return r.data}
async function expectError(p,status,code){const r=await p;assert.equal(r.status,status);assert.deepEqual(r.data,{code});return r}
async function restorePassword(l,role,password){const s=(await signIn(l,role,password)).data;assert.equal((await post(l,'/password',{currentPassword:password,newPassword:passwords[role],confirmPassword:passwords[role]},s)).status,200)}

test('security endpoints authenticate before parsing invalid or sensitive bodies',async()=>{
 const l=await startBusiness();try{for(const path of ['/password','/reset-password','/revoke-device','/revoke-others']){const r=await l.raw('POST',base+path,Buffer.from('{bad'),undefined,{'content-type':'application/json'});assert.equal(r.status,401);assert.deepEqual(await r.json(),{code:'UNAUTHENTICATED'})}await expectError(list(l,{role:'peng',token:'0'.repeat(64)}),401,'UNAUTHENTICATED')}finally{await l.stop()}
});

test('three roles atomically change their password and invalidate all old tokens across reads writes media and receipts',async()=>{
 const l=await startBusiness();try{for(const role of roles){const old=await session(l,role),other=await session(l,role),unrelated=await session(l,role==='ping'?'peng':'ping'),newPassword='  Mixed 密码 '+fresh()+'  ';let changed=false;try{
  const entry=role==='admin'?null:await createEntry(l,old);const asset=role==='admin'?null:await uploaded(l,old);
  if(entry){assert.equal((await l.request('GET','/api/v1/operations/'+entry.envelope.operationId,undefined,old)).status,200);assert.equal((await l.raw('GET','/api/v1/media/'+asset.assetId+'/original',undefined,old)).status,200)}
  const r=await post(l,'/password',{currentPassword:passwords[role],newPassword,confirmPassword:newPassword},old);assert.equal(r.status,200);changed=true;assert.equal(r.data.changed,true);assert.equal(r.data.targetRole,role);assert.equal(r.data.reauthenticationRequired,true);assert.ok(r.data.revokedSessionCount>=2);
  for(const s of [old,other]){await expectError(l.request('GET','/api/v1/entries',undefined,s),401,'UNAUTHENTICATED');await expectError(post(l,'/revoke-others',{targetRole:role,keepDeviceId:s.deviceId},s),401,'UNAUTHENTICATED');if(entry){await expectError(l.request('PUT','/api/v2/entries/'+entry.id,entry.envelope,s),401,'UNAUTHENTICATED');await expectError(l.request('GET','/api/v1/operations/'+entry.envelope.operationId,undefined,s),401,'UNAUTHENTICATED');const media=await l.raw('GET','/api/v1/media/'+asset.assetId+'/original',undefined,s);assert.equal(media.status,401)}}
  assert.equal((await l.request('GET','/api/v1/entries',undefined,unrelated)).status,200);await expectError(signIn(l,role),401,'INVALID_LOGIN');const next=await signIn(l,role,newPassword,old);assert.equal(next.status,200);assert.equal(next.data.deviceId,old.deviceId);assert.equal((await l.request('GET','/api/v1/entries',undefined,next.data)).status,200);
 }finally{if(changed)await restorePassword(l,role,newPassword)}}}finally{await l.stop()}
});

test('password validation preserves exact strings and rejects mismatch reused values and unauthorized reset',async()=>{
 const l=await startBusiness();try{const p=await session(l),a=await session(l,'admin'),newPassword=fresh();
 for(const [body,code]of [[{currentPassword:'wrong',newPassword,confirmPassword:newPassword},'CURRENT_PASSWORD_INVALID'],[{currentPassword:passwords.peng,newPassword:'a'.repeat(7),confirmPassword:'a'.repeat(7)},'INVALID_NEW_PASSWORD'],[{currentPassword:passwords.peng,newPassword:'😀'.repeat(129),confirmPassword:'😀'.repeat(129)},'INVALID_NEW_PASSWORD'],[{currentPassword:passwords.peng,newPassword,confirmPassword:'other'},'PASSWORD_MISMATCH'],[{currentPassword:passwords.peng,newPassword:passwords.ping,confirmPassword:passwords.ping},'PASSWORD_REUSED'],[{currentPassword:passwords.peng,newPassword:passwords.peng,confirmPassword:passwords.peng},'PASSWORD_REUSED'],[{currentPassword:passwords.peng,newPassword,confirmPassword:newPassword,operationId:'must-not-persist'},'INVALID_SECURITY_REQUEST']])await expectError(post(l,'/password',body,p),code==='CURRENT_PASSWORD_INVALID'?403:400,code);
 await expectError(post(l,'/reset-password',{targetRole:'ping',adminPassword:passwords.admin,newPassword,confirmPassword:newPassword},p),403,'FORBIDDEN');await expectError(post(l,'/reset-password',{targetRole:'admin',adminPassword:passwords.admin,newPassword,confirmPassword:newPassword},a),403,'FORBIDDEN');
 await expectError(post(l,'/reset-password',{targetRole:'peng',adminPassword:'wrong',newPassword,confirmPassword:newPassword},a),403,'ADMIN_PASSWORD_INVALID');assert.equal((await l.request('GET','/api/v1/entries',undefined,p)).status,200);
 }finally{await l.stop()}
});

test('password validation accepts exact UTF16 boundaries without trimming spaces or changing case',async()=>{
 const l=await startBusiness();try{for(const next of ['  A😀BC ','😀'.repeat(128)]){const p=await session(l);let changed=false;try{const r=await post(l,'/password',{currentPassword:passwords.peng,newPassword:next,confirmPassword:next},p);assert.equal(r.status,200);changed=true;assert.equal((await signIn(l,'peng',next,p)).status,200);if(next!==next.trim())await expectError(signIn(l,'peng',next.trim(),p),401,'INVALID_LOGIN')}finally{if(changed)await restorePassword(l,'peng',next)}}}finally{await l.stop()}
});

test('administrator resets only selected couple account while own and other account tokens remain valid',async()=>{
 const l=await startBusiness();try{const a=await session(l,'admin');for(const role of ['peng','ping']){const p=await session(l,role),p2=await session(l,role),other=await session(l,role==='peng'?'ping':'peng'),newPassword=fresh();let changed=false;try{const r=await post(l,'/reset-password',{targetRole:role,adminPassword:passwords.admin,newPassword,confirmPassword:newPassword},a);assert.equal(r.status,200);changed=true;assert.equal(r.data.reset,true);assert.equal(r.data.reauthenticationRequired,false);for(const s of [p,p2])await expectError(l.request('GET','/api/v1/entries',undefined,s),401,'UNAUTHENTICATED');for(const s of [a,other])assert.equal((await l.request('GET','/api/v1/entries',undefined,s)).status,200);await expectError(signIn(l,role),401,'INVALID_LOGIN');assert.equal((await signIn(l,role,newPassword,p)).status,200)}finally{if(changed)await restorePassword(l,role,newPassword)}}}finally{await l.stop()}
});

test('password and session revocations roll back together on transaction failure',async()=>{
 const l=await startBusiness();try{const p=await session(l),p2=await session(l),next=fresh();await l.control('failTransaction');await expectError(post(l,'/password',{currentPassword:passwords.peng,newPassword:next,confirmPassword:next},p),503,'INTERNAL_FAILURE');for(const s of [p,p2])assert.equal((await l.request('GET','/api/v1/entries',undefined,s)).status,200);assert.equal((await signIn(l,'peng')).status,200);await expectError(signIn(l,'peng',next),401,'INVALID_LOGIN')
 }finally{await l.stop()}
});

test('security password proofs share account throttle across devices and routes while failures preserve credentials and sessions',async()=>{
 const l=await startBusiness(),pengNext=fresh(),pingNext=fresh();let pengChanged=false,pingChanged=false;
 try{
  const p=await session(l),p2=await session(l),q=await session(l,'ping'),a=await session(l,'admin'),a2=await session(l,'admin');
  const self=(currentPassword,newPassword=pengNext)=>({currentPassword,newPassword,confirmPassword:newPassword});
  const reset=(targetRole,adminPassword,newPassword=pingNext)=>({targetRole,adminPassword,newPassword,confirmPassword:newPassword});
  const attempts=role=>query('SELECT count FROM login_attempts WHERE key=?',[role])[0]?.count??0;
  const credentialDigest=()=>crypto.createHash('sha256').update(JSON.stringify(query('SELECT * FROM credentials ORDER BY role'))).digest('hex');
  const before=credentialDigest(),businessBefore=Object.fromEntries(['operation_receipts','change_log','notifications','entity_history'].map(t=>[t,query('SELECT count(*) n FROM '+t)[0].n]));
  await expectError(post(l,'/reset-password',reset('ping','incorrect'),p),403,'FORBIDDEN');
  await expectError(post(l,'/reset-password',reset('admin','incorrect'),a),403,'FORBIDDEN');
  await expectError(post(l,'/password',self('incorrect'),undefined),401,'UNAUTHENTICATED');
  await expectError(post(l,'/password',{...self('incorrect'),unexpected:true},p),400,'INVALID_SECURITY_REQUEST');
  assert.equal(attempts('peng'),0);assert.equal(attempts('admin'),0);
  for(let i=0;i<5;i++)await expectError(post(l,'/password',self('incorrect'),i%2?p:p2),403,'CURRENT_PASSWORD_INVALID');
  assert.equal(attempts('peng'),5,'failed proof transactions must not roll back their attempt counters');
  await expectError(post(l,'/password',self(passwords.peng),p),429,'LOGIN_THROTTLED');
  await expectError(signIn(l,'peng'),429,'LOGIN_THROTTLED');
  // A different role has its own budget. Login and both admin proof routes
  // share the administrator budget; changing target accounts cannot bypass it.
  await expectError(post(l,'/password',self('incorrect',fresh()),q),403,'CURRENT_PASSWORD_INVALID');
  await expectError(signIn(l,'admin','incorrect'),401,'INVALID_LOGIN');
  for(let i=0;i<4;i++)if(i%2)await expectError(post(l,'/password',self('incorrect',fresh()),a2),403,'CURRENT_PASSWORD_INVALID');else await expectError(post(l,'/reset-password',reset(i===0?'peng':'ping','incorrect'),a),403,'ADMIN_PASSWORD_INVALID');
  assert.equal(attempts('admin'),5);
  await expectError(post(l,'/reset-password',reset('ping',passwords.admin),a),429,'LOGIN_THROTTLED');
  await expectError(post(l,'/password',self(passwords.admin,fresh()),a2),429,'LOGIN_THROTTLED');
  assert.equal(credentialDigest(),before);for(const s of [p,p2,q,a,a2])assert.equal((await l.request('GET','/api/v1/entries',undefined,s)).status,200);
  for(const [t,n]of Object.entries(businessBefore))assert.equal(query('SELECT count(*) n FROM '+t)[0].n,n);
  await l.control('advanceClock',{ms:60001});
  assert.equal((await post(l,'/reset-password',reset('ping',passwords.admin),a)).status,200);pingChanged=true;
  assert.equal((await post(l,'/password',self(passwords.peng),p)).status,200);pengChanged=true;
  assert.equal(attempts('admin'),0);assert.equal(attempts('peng'),0);
  for(const s of [p,p2,q])await expectError(l.request('GET','/api/v1/entries',undefined,s),401,'UNAUTHENTICATED');
  assert.equal((await l.request('GET','/api/v1/entries',undefined,a)).status,200);
  evidence('security-proof-throttle',{accountScoped:true,sharedWithLogin:true,sharedAdminRoutes:true,failedTransactionCounterPersisted:true,forbiddenAndMalformedAttemptsIgnored:true,credentialsAndSessionsPreservedOnFailure:true,afterWindowValidProofCommitted:true,businessReceiptCountUnchanged:true});
 }finally{if(pengChanged)await restorePassword(l,'peng',pengNext);if(pingChanged)await restorePassword(l,'ping',pingNext);await l.stop()}
});

test('device list exposes real nullable metadata and account scopes without hashes tokens or physical-device claims',async()=>{
 const l=await startBusiness();try{const p=await session(l),q=await session(l,'ping'),a=await session(l,'admin');const first=await list(l,p);assert.equal(first.status,200);const row=first.data.devices.find(d=>d.deviceId===p.deviceId);assert.ok(row);assert.equal(row.name,null);assert.ok(Date.parse(row.registeredAt));assert.ok(Date.parse(row.loginAt));assert.ok(Date.parse(row.lastActiveAt));assert.equal(row.activeSessionCount,1);assert.equal(row.status,'active');assert.equal(row.current,true);assert.equal(first.data.currentDeviceId,p.deviceId);assert.equal(first.data.targetRole,'peng');
 const forbidden=await list(l,q,'peng');assert.equal(forbidden.status,403);const admin=await list(l,a,'peng');assert.equal(admin.status,200);assert.equal(admin.data.currentDeviceId,null);assert.ok(admin.data.devices.every(d=>!d.current));assert.equal(JSON.stringify(admin.data).includes(p.token),false);assert.ok(admin.data.devices.every(d=>Object.keys(d).sort().join(',')==='activeSessionCount,current,deviceId,lastActiveAt,loginAt,name,registeredAt,status'));
 const renamed=await session(l,'peng',p,'Android · 合成设备');assert.equal((await list(l,renamed)).data.devices.find(d=>d.deviceId===p.deviceId).name,'Android · 合成设备');await expectError(signIn(l,'peng',passwords.peng,renamed,'a'.repeat(121)),401,'INVALID_LOGIN');
 query('DELETE FROM auth_device_activity WHERE device_id=?',[q.deviceId]);const legacy=(await list(l,a,'ping')).data.devices.find(d=>d.deviceId===q.deviceId);assert.equal(legacy.name,null);assert.equal(legacy.loginAt,null);assert.equal(legacy.lastActiveAt,null);
 await l.control('advanceClock',{ms:2000});const later=await list(l,renamed);assert.ok(Date.parse(later.data.devices.find(d=>d.deviceId===renamed.deviceId).lastActiveAt)>Date.parse(row.lastActiveAt));
 await expectError(l.request('GET',base+'/devices?role=peng&role=ping',undefined,a),400,'INVALID_QUERY');await expectError(l.request('GET',base+'/devices?role=other',undefined,a),400,'INVALID_QUERY');
 }finally{await l.stop()}
});

test('revoke target and other sessions is repeatable scoped and preserves device credentials',async()=>{
 const l=await startBusiness();try{const p=await session(l),other=await session(l),q=await session(l,'ping'),a=await session(l,'admin');
 await expectError(post(l,'/revoke-device',{targetRole:'ping',deviceId:q.deviceId},p),403,'FORBIDDEN');await expectError(post(l,'/revoke-device',{targetRole:'peng',deviceId:q.deviceId},a),404,'DEVICE_NOT_FOUND');await expectError(post(l,'/revoke-device',{targetRole:'peng',deviceId:uid('absent')},a),404,'DEVICE_NOT_FOUND');await expectError(post(l,'/revoke-others',{targetRole:'peng',keepDeviceId:other.deviceId},p),403,'FORBIDDEN');
 const r=await post(l,'/revoke-device',{targetRole:'peng',deviceId:other.deviceId},p);assert.equal(r.status,200);assert.equal(r.data.currentSessionRevoked,false);assert.equal((await post(l,'/revoke-device',{targetRole:'peng',deviceId:other.deviceId},p)).data.revokedSessionCount,0);await expectError(l.request('GET','/api/v1/entries',undefined,other),401,'UNAUTHENTICATED');const again=await session(l,'peng',other);assert.equal(again.deviceId,other.deviceId);
 const many=await post(l,'/revoke-others',{targetRole:'peng',keepDeviceId:p.deviceId},p);assert.equal(many.status,200);assert.ok(many.data.revokedSessionCount>=1);assert.equal((await post(l,'/revoke-others',{targetRole:'peng',keepDeviceId:p.deviceId},p)).data.revokedSessionCount,0);assert.equal((await l.request('GET','/api/v1/entries',undefined,q)).status,200);const kept=await session(l,'peng',other);await expectError(post(l,'/revoke-others',{targetRole:'peng',keepDeviceId:q.deviceId},a),404,'DEVICE_NOT_FOUND');assert.equal((await post(l,'/revoke-others',{targetRole:'peng',keepDeviceId:kept.deviceId},a)).status,200);await expectError(l.request('GET','/api/v1/entries',undefined,p),401,'UNAUTHENTICATED');assert.equal((await l.request('GET','/api/v1/entries',undefined,kept)).status,200);
 const self=await post(l,'/revoke-device',{targetRole:'peng',deviceId:kept.deviceId},kept);assert.equal(self.status,200);assert.equal(self.data.currentSessionRevoked,true);await expectError(list(l,kept),401,'UNAUTHENTICATED');assert.equal((await session(l,'peng',other)).deviceId,other.deviceId);
 }finally{await l.stop()}
});

test('signed out and expired bindings remain listed with actual session state',async()=>{
 const l=await startBusiness();try{const p=await session(l),q=await session(l,'ping');assert.equal((await l.request('POST','/api/v1/logout',{},p)).status,200);let a=await session(l,'admin');let row=(await list(l,a,'peng')).data.devices.find(d=>d.deviceId===p.deviceId);assert.equal(row.status,'signed_out');assert.equal(row.activeSessionCount,0);await l.control('advanceClock',{ms:3600001});a=await session(l,'admin');row=(await list(l,a,'ping')).data.devices.find(d=>d.deviceId===q.deviceId);assert.equal(row.status,'expired');assert.equal(row.activeSessionCount,0)}finally{await l.stop()}
});

// Delayed body is a real request admitted with a valid token before another
// transaction changes credentials. Completion must revalidate that session.
async function heldBody(l,path,body,s){let release;const waiting=new Promise(r=>release=r);const response=new Promise((resolve,reject)=>{const bytes=Buffer.from(JSON.stringify(body));const req=http.request(l.baseUrl+base+path,{method:'POST',headers:{authorization:'Bearer '+s.token,'content-type':'application/json','content-length':bytes.length,expect:'100-continue'}},res=>{const chunks=[];res.on('data',c=>chunks.push(c));res.on('end',()=>resolve({status:res.statusCode,data:JSON.parse(Buffer.concat(chunks))}))});req.once('error',reject);req.once('continue',()=>release(()=>req.end(bytes)));req.flushHeaders()});return {finish:await waiting,response}}

test('password transaction rejects stale self/admin sessions admitted before a reset',async()=>{
 const l=await startBusiness();let next;try{const p=await session(l),a=await session(l,'admin'),a2=await session(l,'admin');next=fresh();const held=await heldBody(l,'/password',{currentPassword:passwords.peng,newPassword:fresh(),confirmPassword:'mismatch'},p);assert.equal((await post(l,'/reset-password',{targetRole:'peng',adminPassword:passwords.admin,newPassword:next,confirmPassword:next},a)).status,200);held.finish();await expectError(held.response,401,'UNAUTHENTICATED');await restorePassword(l,'peng',next);next=undefined;
 const heldAdmin=await heldBody(l,'/reset-password',{targetRole:'ping',adminPassword:passwords.admin,newPassword:fresh(),confirmPassword:'mismatch'},a);assert.equal((await post(l,'/revoke-device',{targetRole:'admin',deviceId:a.deviceId},a2)).status,200);heldAdmin.finish();await expectError(heldAdmin.response,401,'UNAUTHENTICATED');
 }finally{if(next)await restorePassword(l,'peng',next);await l.stop()}
});

test('password reset fences a login that verified the old password before acquiring its write lock',async()=>{
 const l=await startBusiness();const next=fresh();let changed=false;try{const p=await session(l),a=await session(l,'admin');await l.pauseAt('login.verified');const hit=l.waitFor('login.verified'),pending=signIn(l,'peng',passwords.peng,p);await hit;const r=await post(l,'/reset-password',{targetRole:'peng',adminPassword:passwords.admin,newPassword:next,confirmPassword:next},a);assert.equal(r.status,200);changed=true;await l.release('login.verified');await expectError(pending,401,'INVALID_LOGIN');await expectError(l.request('GET','/api/v1/entries',undefined,p),401,'UNAUTHENTICATED');assert.equal((await signIn(l,'peng',next,p)).status,200);evidence('security-login-race',{oldPasswordVerifiedBeforeReset:true,oldPasswordSessionRejected:true,newPasswordLogin:true})}finally{if(changed)await restorePassword(l,'peng',next);await l.stop()}
});

test('password commit survives a lost response and does not persist sensitive payloads into business tables',async()=>{
 const l=await startBusiness();const newPassword=fresh();let changed=false;try{const p=await session(l),a=await session(l,'admin'),before=Object.fromEntries(['operation_receipts','change_log','notifications','entity_history'].map(t=>[t,query('SELECT count(*) n FROM '+t)[0].n]));
 await l.pauseAt('response.held');const hit=l.waitFor('response.held');const request=post(l,'/password',{currentPassword:passwords.peng,newPassword,confirmPassword:newPassword},p).catch(()=>null);await hit;changed=true;await expectError(l.request('GET','/api/v1/entries',undefined,p),401,'UNAUTHENTICATED');assert.equal((await signIn(l,'peng',newPassword,p)).status,200);await l.kill();await request;await l.restart();assert.equal((await signIn(l,'peng',newPassword,p)).status,200);assert.equal((await l.request('GET','/api/v1/entries',undefined,a)).status,200);
 for(const [t,n]of Object.entries(before)){assert.equal(query('SELECT count(*) n FROM '+t)[0].n,n);assert.equal(JSON.stringify(query('SELECT * FROM '+t)).includes(newPassword),false)}evidence('security-lost-response',{committed:true,oldTokenRejected:true,newPasswordLogin:true,businessPayloadPersisted:false});
 }finally{if(changed)await restorePassword(l,'peng',newPassword);await l.stop()}
});
