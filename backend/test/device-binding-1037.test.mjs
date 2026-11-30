import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import Database from 'better-sqlite3';
import {login, seedCredentials, authenticate} from '../src/auth/sessions.mjs';

const pub={schemaVersion:17,datasetEpoch:'isolated-epoch',authGeneration:'isolated-auth'};
const passwords={peng:'isolated-peng-password',ping:'isolated-ping-password',admin:'isolated-admin-password'};
const req=session=>({headers:{authorization:'Bearer '+session.token}});
const key=()=>{const pair=crypto.generateKeyPairSync('ec',{namedCurve:'prime256v1'});return {...pair,encoded:pair.publicKey.export({type:'spki',format:'der'}).toString('base64')};};
async function setup(){
 const api=await import('../src/auth/device-binding.mjs');const db=new Database(':memory:');db.pragma('foreign_keys=ON');db.exec(fs.readFileSync(new URL('../src/db/schema.sql',import.meta.url),'utf8'));seedCredentials(db,passwords);
 const admin=login(db,{role:'admin',password:passwords.admin},pub,1000);
 return {api,db,admin,now:1000};
}
function proof(api,db,pair,installationId,purpose='register',now=1000,publication=pub){
 const c=api.createDeviceChallenge(db,{installationId,purpose,...(purpose==='register'?{publicKey:pair.encoded,deviceName:'Isolated Android'}:{})},publication,now);
 return {challenge:c,input:{challengeId:c.challengeId,signature:crypto.sign('sha256',Buffer.from(c.payload,'base64'),pair.privateKey).toString('base64')}};
}
function register(f,pair=key(),installationId=crypto.randomUUID()){
 const p=proof(f.api,f.db,pair,installationId);const result=f.api.completeDeviceAuth(f.db,p.input,pub,1000);return {pair,installationId,result};
}
function command(f,body,action='bind-installation',session=f.admin){return f.api.executeInstallationCommand(f.db,req(session),pub,{adminPassword:passwords.admin,...body},action,1000);}

test('production schema supports pending installations without adding private content to registration',async()=>{
 const db=new Database(':memory:');try{db.exec(fs.readFileSync(new URL('../src/db/schema.sql',import.meta.url),'utf8'));assert.ok(db.prepare("SELECT 1 FROM sqlite_master WHERE name='auth_installations'").get(),'device identity schema is missing');}finally{db.close();}
 const f=await setup();try{const d=register(f);assert.equal(d.result.state,'pending');assert.equal(d.result.role,null);assert.match(d.result.registrationNumber,/^HD-[A-F0-9]{6}-[A-F0-9]{6}$/);assert.equal(d.result.token,undefined);assert.equal(d.result.deviceCredential,undefined);assert.throws(()=>authenticate(f.db,req({token:'a'.repeat(64)}),pub,1000),/UNAUTHENTICATED/);}finally{f.db.close();}
});

test('only authenticated administrator proof can bind; device sessions derive their role on the server',async()=>{
 const f=await setup();try{const d=register(f),body={installationId:d.installationId,targetRole:'peng',expectedBindingGeneration:0};
 const ordinary=login(f.db,{role:'ping',password:passwords.ping},pub,1000);
 assert.throws(()=>command(f,body,'bind-installation',ordinary),/FORBIDDEN/);
 assert.throws(()=>f.api.executeInstallationCommand(f.db,req(f.admin),pub,{...body,adminPassword:'wrong'},'bind-installation',1000),/ADMIN_PASSWORD_INVALID/);
 assert.throws(()=>command(f,{...body,targetRole:'admin'}),/FORBIDDEN/);
 const bound=command(f,body);assert.equal(bound.role,'peng');assert.equal(bound.bindingGeneration,1);
 const p=proof(f.api,f.db,d.pair,d.installationId,'session');const session=f.api.completeDeviceAuth(f.db,p.input,pub,1000);
 assert.equal(session.role,'peng');assert.equal(session.deviceCredential,undefined);assert.equal(authenticate(f.db,req(session),pub,1000).role,'peng');
 assert.throws(()=>f.api.createDeviceChallenge(f.db,{installationId:d.installationId,purpose:'session',role:'ping'},pub,1000),/INVALID_DEVICE_REQUEST/);
 assert.equal(f.api.readInstallations(f.db,{role:'admin'}).installations.length,1);assert.throws(()=>f.api.readInstallations(f.db,{role:'peng'}),/FORBIDDEN/);
 }finally{f.db.close();}
});

test('signatures, immutable P256 keys, challenge expiry/replay and publication generation fail closed',async()=>{
 const f=await setup();try{const d=register(f);let p=proof(f.api,f.db,d.pair,d.installationId,'session');
 assert.throws(()=>f.api.completeDeviceAuth(f.db,{...p.input,signature:crypto.sign('sha256',Buffer.from(p.challenge.payload,'base64'),key().privateKey).toString('base64')},pub,1000),/INVALID_DEVICE_PROOF/);
 assert.throws(()=>f.api.completeDeviceAuth(f.db,p.input,pub,1000),/INVALID_DEVICE_PROOF/,'failed signatures consume their challenge');
 p=proof(f.api,f.db,d.pair,d.installationId,'session');assert.throws(()=>f.api.completeDeviceAuth(f.db,p.input,pub,p.challenge.expiresAt),/INVALID_DEVICE_PROOF/);
 p=proof(f.api,f.db,d.pair,d.installationId,'session');assert.throws(()=>f.api.completeDeviceAuth(f.db,p.input,{...pub,authGeneration:'restored-auth'},1000),/INVALID_DEVICE_PROOF/);
 p=proof(f.api,f.db,d.pair,d.installationId,'session');f.api.completeDeviceAuth(f.db,p.input,pub,1000);assert.throws(()=>f.api.completeDeviceAuth(f.db,p.input,pub,1000),/INVALID_DEVICE_PROOF/,'successful proofs cannot replay');
 assert.throws(()=>proof(f.api,f.db,key(),d.installationId),/INSTALLATION_KEY_MISMATCH/);
 const rsa=crypto.generateKeyPairSync('rsa',{modulusLength:2048});assert.throws(()=>f.api.createDeviceChallenge(f.db,{installationId:crypto.randomUUID(),purpose:'register',publicKey:rsa.publicKey.export({type:'spki',format:'der'}).toString('base64')},pub,1000),/INVALID_DEVICE_KEY/);
 }finally{f.db.close();}
});

test('rebind and revoke invalidate old tokens and pending challenges while leaving business rows intact',async()=>{
 const f=await setup();try{const d=register(f);command(f,{installationId:d.installationId,targetRole:'peng',expectedBindingGeneration:0});
 let p=proof(f.api,f.db,d.pair,d.installationId,'session');const old=f.api.completeDeviceAuth(f.db,p.input,pub,1000);const pending=proof(f.api,f.db,d.pair,d.installationId,'session');
 f.db.prepare('INSERT INTO diary VALUES (?,?,?)').run('preserved',JSON.stringify({entries:[{text:'isolated private record'}]}),1);
 command(f,{installationId:d.installationId,targetRole:'ping',expectedBindingGeneration:1});
 assert.throws(()=>authenticate(f.db,req(old),pub,1000),/UNAUTHENTICATED/);assert.throws(()=>f.api.completeDeviceAuth(f.db,pending.input,pub,1000),/INVALID_DEVICE_PROOF/);
 p=proof(f.api,f.db,d.pair,d.installationId,'session');const next=f.api.completeDeviceAuth(f.db,p.input,pub,1000);assert.equal(next.role,'ping');assert.notEqual(next.deviceId,old.deviceId);
 assert.throws(()=>command(f,{installationId:d.installationId,targetRole:'peng',expectedBindingGeneration:1}),/BINDING_CHANGED/);
 command(f,{installationId:d.installationId,expectedBindingGeneration:2},'revoke-installation');assert.throws(()=>authenticate(f.db,req(next),pub,1000),/UNAUTHENTICATED/);
 p=proof(f.api,f.db,d.pair,d.installationId,'session');const revoked=f.api.completeDeviceAuth(f.db,p.input,pub,1000);assert.equal(revoked.state,'revoked');assert.equal(revoked.token,undefined);assert.equal(revoked.role,null);
 assert.equal(f.db.prepare('SELECT version FROM diary WHERE id=?').get('preserved').version,1);
 }finally{f.db.close();}
});

test('application lock reset needs an administrator grant and fresh device possession proof',async()=>{
 const f=await setup();try{const d=register(f);command(f,{installationId:d.installationId,targetRole:'peng',expectedBindingGeneration:0});
 let p=proof(f.api,f.db,d.pair,d.installationId,'lock-reset');assert.throws(()=>f.api.completeDeviceAuth(f.db,p.input,pub,1000),/LOCK_RESET_NOT_AUTHORIZED/);
 const grant=command(f,{installationId:d.installationId,expectedBindingGeneration:1},'reset-app-lock');assert.equal(grant.lockResetGeneration,1);
 p=proof(f.api,f.db,d.pair,d.installationId,'session');assert.equal(f.api.completeDeviceAuth(f.db,p.input,pub,1000).lockResetAuthorized,undefined);
 p=proof(f.api,f.db,d.pair,d.installationId,'lock-reset');const reset=f.api.completeDeviceAuth(f.db,p.input,pub,1000);assert.equal(reset.lockResetAuthorized,true);assert.equal(reset.lockResetGeneration,1);assert.equal(reset.token,undefined);
 p=proof(f.api,f.db,d.pair,d.installationId,'lock-reset');assert.throws(()=>f.api.completeDeviceAuth(f.db,p.input,pub,1000),/LOCK_RESET_NOT_AUTHORIZED/);
 command(f,{installationId:d.installationId,expectedBindingGeneration:1},'reset-app-lock');p=proof(f.api,f.db,d.pair,d.installationId,'lock-reset',601000);assert.throws(()=>f.api.completeDeviceAuth(f.db,p.input,pub,601000),/LOCK_RESET_NOT_AUTHORIZED/,'expired administrator grants cannot reset');
 }finally{f.db.close();}
});

test('unbinding pauses identity without erasing content and resetting the lock preserves existing sessions',async()=>{
 const f=await setup();try{const d=register(f);command(f,{installationId:d.installationId,targetRole:'peng',expectedBindingGeneration:0});
 let p=proof(f.api,f.db,d.pair,d.installationId,'session');const session=f.api.completeDeviceAuth(f.db,p.input,pub,1000);
 command(f,{installationId:d.installationId,expectedBindingGeneration:1},'reset-app-lock');assert.equal(authenticate(f.db,req(session),pub,1000).role,'peng');
 const unbound=command(f,{installationId:d.installationId,expectedBindingGeneration:1},'unbind-installation');assert.equal(unbound.state,'unbound');assert.equal(unbound.bindingGeneration,2);assert.equal(unbound.role,null);
 p=proof(f.api,f.db,d.pair,d.installationId,'session');assert.equal(f.api.completeDeviceAuth(f.db,p.input,pub,1000).token,undefined);
 p=proof(f.api,f.db,d.pair,d.installationId,'lock-reset');assert.throws(()=>f.api.completeDeviceAuth(f.db,p.input,pub,1000),/LOCK_RESET_NOT_AUTHORIZED/);
 command(f,{installationId:d.installationId,targetRole:'peng',expectedBindingGeneration:2});p=proof(f.api,f.db,d.pair,d.installationId,'session');assert.equal(f.api.completeDeviceAuth(f.db,p.input,pub,1000).role,'peng');
 }finally{f.db.close();}
});

test('challenge counts, request budgets and admin proof failures stay bounded across failed requests',async()=>{
 const f=await setup();try{const d=register(f);for(let n=0;n<8;n++)proof(f.api,f.db,d.pair,d.installationId,'session');assert.throws(()=>proof(f.api,f.db,d.pair,d.installationId,'session'),/DEVICE_CHALLENGE_THROTTLED/);
 assert.equal(f.db.prepare('SELECT count(*) n FROM auth_device_challenges').get().n,8);
 proof(f.api,f.db,d.pair,d.installationId,'session',61000);assert.equal(f.db.prepare('SELECT count(*) n FROM auth_device_challenges').get().n,1);
 const limit=f.api.deviceAuthRateLimiter();for(let n=0;n<120;n++)limit('isolated-loopback',1000);assert.throws(()=>limit('isolated-loopback',1000),/DEVICE_CHALLENGE_THROTTLED/);limit('isolated-loopback',61000);
 const body={installationId:d.installationId,targetRole:'peng',expectedBindingGeneration:0,adminPassword:'wrong'};
 for(let n=0;n<5;n++)assert.throws(()=>f.api.executeInstallationCommand(f.db,req(f.admin),pub,body,'bind-installation',1000),/ADMIN_PASSWORD_INVALID/);
 assert.throws(()=>command(f,{installationId:d.installationId,targetRole:'peng',expectedBindingGeneration:0}),/LOGIN_THROTTLED/);assert.equal(f.db.prepare("SELECT count FROM login_attempts WHERE key='admin'").get().count,5);
 }finally{f.db.close();}
});

test('migration is additive and rollback preserves existing credentials and diary rows',async()=>{
 const {migrateDeviceBinding,rollbackDeviceBinding}=await import('../src/db/migrations/016-device-binding.mjs');const db=new Database(':memory:');
 // sqlite_master preserves checkout line endings while migration template literals use LF.
 const readSchema=path=>fs.readFileSync(new URL(path,import.meta.url),'utf8').replaceAll('\r\n','\n');
 try{db.pragma('foreign_keys=ON');db.exec(readSchema('../src/backup/schemas/m2-security-1024.sql'));seedCredentials(db,passwords);db.prepare('INSERT INTO diary VALUES (?,?,?)').run('preserved','{"entries":[]}',3);
 const before=db.prepare('SELECT * FROM credentials ORDER BY role').all();db.transaction(()=>migrateDeviceBinding(db))();migrateDeviceBinding(db);assert.ok(db.prepare("SELECT 1 FROM sqlite_master WHERE name='auth_installations'").get());
 const canonical=new Database(':memory:');try{canonical.exec(readSchema('../src/db/schema.sql'));assert.deepEqual(db.prepare('SELECT type,name,sql FROM sqlite_master ORDER BY type,name').all(),canonical.prepare('SELECT type,name,sql FROM sqlite_master ORDER BY type,name').all(),'incremental migration must match the canonical static DDL exactly');}finally{canonical.close();}
 db.transaction(()=>rollbackDeviceBinding(db))();assert.deepEqual(db.prepare('SELECT * FROM credentials ORDER BY role').all(),before);assert.equal(db.prepare('SELECT version FROM diary').get().version,3);
 }finally{db.close();}
});

test('enabling mandatory binding rejects previously issued ordinary bearer sessions',async(t)=>{
 const f=await setup();
 try{
  const old=login(f.db,{role:'peng',password:passwords.peng},pub,f.now);
  assert.equal(authenticate(f.db,req(old),pub,f.now).role,'peng');
  const prior=process.env.HEART_DIARY_REQUIRE_DEVICE_BINDING;
  t.after(()=>{if(prior===undefined)delete process.env.HEART_DIARY_REQUIRE_DEVICE_BINDING;else process.env.HEART_DIARY_REQUIRE_DEVICE_BINDING=prior;});
  process.env.HEART_DIARY_REQUIRE_DEVICE_BINDING='1';
  assert.throws(()=>authenticate(f.db,req(old),pub,f.now),{status:401,code:'DEVICE_BINDING_REQUIRED'});
  assert.equal(authenticate(f.db,req(f.admin),pub,f.now).role,'admin');
 }finally{f.db.close();}
});
