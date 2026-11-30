import test from 'node:test';import assert from 'node:assert/strict';
import fs from 'node:fs';
import {startBusiness,createEntry,uid} from './support/business-lab.mjs';
test('malformed login fields fail deterministically without sessions or credential echo',async()=>{
 const l=await startBusiness();try{const password=JSON.parse(fs.readFileSync('/publication/bootstrap.json')).peng;
 for(const fields of [{deviceId:{}},{deviceId:[]},{deviceId:8},{deviceId:''},{deviceCredential:{}},{deviceCredential:['bad']},{deviceId:'known-device',deviceCredential:8}]){
  const r=await l.request('POST','/api/v1/login',{role:'peng',password,...fields});assert.equal(r.status,401);assert.equal(r.data.code,'INVALID_LOGIN');assert.equal(JSON.stringify(r.data).includes(password),false);
 }
 assert.equal((await l.request('GET','/api/v1/entries')).status,401);
 }finally{await l.stop()}
});
test('anonymous and forged headers cannot read or elevate; role/device/author come from session',async()=>{
 const l=await startBusiness();try{
  assert.equal((await l.request('GET','/api/v1/entries')).status,401);
  const p=await l.login(),q=await l.login('ping'),a=await l.login('admin');const e=await createEntry(l,p);assert.equal(e.status,200);
  assert.equal((await l.request('PUT','/api/v1/entries/'+e.id,l.command(q,{entryId:e.id,date:'2026-10-21',text:'synthetic'},1),q,{'oai-role':'admin','cf-access-authenticated-user-email':'admin','x-author':'peng'})).status,403);
  assert.equal((await l.request('GET','/api/v1/entries/'+e.id,undefined,a)).status,200);
  const mismatched={...e.envelope,operationId:uid('op'),deviceId:q.deviceId};assert.equal((await l.request('PUT','/api/v1/entries/'+e.id,mismatched,p)).status,403);
  assert.equal((await l.request('POST','/api/v1/login',{role:'peng',password:'incorrect',deviceId:p.deviceId,deviceCredential:p.deviceCredential})).status,401);
  const again=await l.login('peng',p);assert.equal(again.deviceId,p.deviceId);
  assert.equal((await l.request('GET','/api/v1/entries',undefined,p)).status,401);
  assert.equal((await l.request('POST','/api/v1/devices/'+again.deviceId+'/revoke',{},q)).status,403);
  assert.equal((await l.request('POST','/api/v1/devices/'+again.deviceId+'/revoke',{},a)).status,200);
  assert.equal((await l.request('GET','/api/v1/operations/'+e.envelope.operationId,undefined,again)).status,401);
 }finally{await l.stop()}
});
test('login rejects missing device credential and throttles repeated password failures',async()=>{
 const l=await startBusiness();try{const p=await l.login();assert.equal((await l.request('POST','/api/v1/login',{role:'peng',password:'incorrect',deviceId:p.deviceId})).status,401);
 for(let i=0;i<5;i++)await l.request('POST','/api/v1/login',{role:'ping',password:'incorrect'});
 assert.equal((await l.request('POST','/api/v1/login',{role:'ping',password:'incorrect'})).status,429);
 }finally{await l.stop()}
});
test('device ID alone or credential alone cannot log in, expiry rejects a prior receipt',async()=>{
 const l=await startBusiness();try{const p=await l.login(),password=JSON.parse(fs.readFileSync('/publication/bootstrap.json')).peng;
 assert.equal((await l.request('POST','/api/v1/login',{role:'peng',password,deviceId:p.deviceId})).status,401);
 assert.equal((await l.request('POST','/api/v1/login',{role:'peng',deviceCredential:p.deviceCredential})).status,401);
 const e=await createEntry(l,p);assert.equal(e.status,200);await l.control('advanceClock',{ms:3600001});
 assert.equal((await l.request('GET','/api/v1/operations/'+e.envelope.operationId,undefined,p)).status,401);
 }finally{await l.stop()}
});
