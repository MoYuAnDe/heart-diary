import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import {startBusiness,publication,uid} from './support/business-lab.mjs';

// Run only against an owned fresh synthetic schema17 fixture. This suite never
// uses a configured phone/NAS endpoint and never prints credentials or tokens.
test('1037 actual HTTP registration, admin assignment, role change, reset and revocation',async()=>{
 assert.equal(publication.schemaVersion,17,'fresh isolated schema17 publication required');
 const l=await startBusiness();try{
  const privateKey=crypto.generateKeyPairSync('ec',{namedCurve:'prime256v1'}),installationId=uid('install');
  const publicKey=privateKey.publicKey.export({type:'spki',format:'der'}).toString('base64');
  async function device(purpose='session'){
   const challenge=await l.request('POST','/api/v2/device-auth/challenge',{installationId,purpose,...(purpose==='register'?{publicKey,deviceName:'1037 isolated Android'}:{})});assert.equal(challenge.status,200);
   const signature=crypto.sign('sha256',Buffer.from(challenge.data.payload,'base64'),privateKey.privateKey).toString('base64');
   return l.request('POST','/api/v2/device-auth/complete',{challengeId:challenge.data.challengeId,signature});
  }
  assert.equal((await l.request('GET','/api/v2/home')).status,401);
  const pending=await device('register');assert.equal(pending.status,200);assert.equal(pending.data.state,'pending');assert.equal(pending.data.token,undefined);
  const admin=await l.login('admin'),ordinary=await l.login('peng');
  const adminPassword=JSON.parse(fs.readFileSync('/publication/bootstrap.json')).admin;
  const body={installationId,targetRole:'peng',expectedBindingGeneration:0,adminPassword};
  assert.equal((await l.request('POST','/api/v2/account-security/bind-installation',body,ordinary)).status,403);
  assert.equal((await l.request('POST','/api/v2/account-security/bind-installation',{...body,adminPassword:'wrong'},admin)).status,403);
  assert.equal((await l.request('POST','/api/v2/account-security/bind-installation',body,admin)).status,200);
  const first=await device();assert.equal(first.status,200);assert.equal(first.data.role,'peng');assert.equal((await l.request('GET','/api/v2/home',undefined,first.data)).status,200);
  const resetBody={installationId,expectedBindingGeneration:1,adminPassword};assert.equal((await l.request('POST','/api/v2/account-security/reset-app-lock',resetBody,admin)).status,200);
  const reset=await device('lock-reset');assert.equal(reset.status,200);assert.equal(reset.data.lockResetAuthorized,true);assert.equal((await device('lock-reset')).status,403);
  assert.equal((await l.request('POST','/api/v2/account-security/bind-installation',{...body,targetRole:'ping',expectedBindingGeneration:1},admin)).status,200);
  assert.equal((await l.request('GET','/api/v2/home',undefined,first.data)).status,401);
  const second=await device();assert.equal(second.data.role,'ping');assert.notEqual(second.data.deviceId,first.data.deviceId);
  assert.equal((await l.request('POST','/api/v2/account-security/unbind-installation',{...resetBody,expectedBindingGeneration:2},admin)).status,200);assert.equal((await device()).data.state,'unbound');
  assert.equal((await l.request('POST','/api/v2/account-security/bind-installation',{...body,expectedBindingGeneration:3},admin)).status,200);
  const third=await device();assert.equal((await l.request('POST','/api/v2/account-security/revoke-installation',{...resetBody,expectedBindingGeneration:4},admin)).status,200);
  assert.equal((await l.request('GET','/api/v2/home',undefined,third.data)).status,401);assert.equal((await device()).data.state,'revoked');
  assert.equal((await l.request('GET','/api/v2/account-security/installations',undefined,ordinary)).status,403);
  const list=await l.request('GET','/api/v2/account-security/installations',undefined,admin);assert.equal(list.status,200);assert.ok(list.data.installations.some(i=>i.installationId===installationId&&i.state==='revoked'));
 }finally{await l.stop();}
});
