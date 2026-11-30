import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import {publication, startBusiness} from './support/business-lab.mjs';
import {command, put} from './support/entry-v2.mjs';

test('mandatory binding on the HTTP service blocks old passwords and bearers while preserving admin recovery and held-key access', async()=>{
 assert.equal(publication.schemaVersion,17,'fresh synthetic schema17 publication required');
 const legacy=await startBusiness();
 let old;
 try{
  old=await legacy.login('peng');
  assert.equal((await legacy.request('GET','/api/v2/home',undefined,old)).status,200);
 }finally{await legacy.stop();}

 const lab=await startBusiness({requireDeviceBinding:true});
 try{
  const passwords=JSON.parse(fs.readFileSync('/publication/bootstrap.json'));
  for(const role of ['peng','ping']){
   const result=await lab.request('POST','/api/v1/login',{role,password:passwords[role]});
   assert.deepEqual([result.status,result.data.code,result.data.token],[401,'DEVICE_BINDING_REQUIRED',undefined]);
  }
  const stale=await lab.request('GET','/api/v2/home',undefined,old);
  assert.deepEqual([stale.status,stale.data.code,stale.data.entries],[401,'DEVICE_BINDING_REQUIRED',undefined]);

  const admin=await lab.login('admin');
  assert.equal((await lab.request('GET','/api/v2/account-security/installations',undefined,admin)).status,200);
  const {publicKey,privateKey}=crypto.generateKeyPairSync('ec',{namedCurve:'prime256v1'});
  const installationId=crypto.randomUUID();
  async function prove(purpose){
   const c=await lab.request('POST','/api/v2/device-auth/challenge',{installationId,purpose,...(purpose==='register'?{publicKey:publicKey.export({type:'spki',format:'der'}).toString('base64')}:{})});
   assert.equal(c.status,200);
   const signature=crypto.sign('sha256',Buffer.from(c.data.payload,'base64'),privateKey).toString('base64');
   const complete=await lab.request('POST','/api/v2/device-auth/complete',{challengeId:c.data.challengeId,signature});
   assert.equal(complete.status,200);
   return complete.data;
  }
  const pending=await prove('register');
  assert.deepEqual([pending.state,pending.role,pending.token],['pending',null,undefined]);
  const bind={installationId,targetRole:'peng',expectedBindingGeneration:0,adminPassword:passwords.admin};
  const bindPath='/api/v2/account-security/bind-installation';
  assert.equal((await lab.request('POST',bindPath,bind)).status,401);
  assert.equal((await lab.request('POST',bindPath,bind,admin)).status,200);
  const peng=await prove('session');
  assert.equal(peng.role,'peng');
  const current=await lab.request('GET','/api/v2/device-auth/session',undefined,peng);
  assert.equal(current.status,200);
  assert.deepEqual(current.data,{role:'peng',deviceId:peng.deviceId,sessionGeneration:peng.sessionGeneration});
  assert.equal((await lab.request('GET','/api/v2/device-auth/session',undefined,admin)).status,403);
  assert.equal((await lab.request('POST',bindPath,{...bind,targetRole:'ping',expectedBindingGeneration:1},peng)).status,403);
  assert.equal((await lab.request('GET','/api/v2/home',undefined,peng)).status,200);
  const envelope=command(peng),id=envelope.payload.entryId;
  assert.equal((await put(lab,peng,envelope)).status,200);
  const questionRoute='/api/v2/questions',answers='/api/v2/question-answers';
  const firstQuestion=await lab.request('GET',questionRoute,undefined,peng);
  assert.equal(firstQuestion.status,200);
  const {id:assignmentId,date,question}=firstQuestion.data.day;
  const ownAnswer={assignmentId,date,text:'synthetic answer belonging to peng'};
  assert.equal((await lab.request('PUT',answers,lab.command(peng,ownAnswer),peng)).status,200);
  assert.equal((await lab.request('POST',bindPath,{...bind,targetRole:'ping',expectedBindingGeneration:1},admin)).status,200);
  const ping=await prove('session');
  assert.equal(ping.role,'ping');
  assert.notEqual(ping.deviceId,peng.deviceId);
  assert.equal((await lab.request('GET','/api/v2/device-auth/session',undefined,peng)).status,401);
  assert.equal((await put(lab,peng,envelope)).status,401);
  assert.equal((await lab.request('DELETE','/api/v1/entries/'+id,lab.command(ping,{entryId:id},1),ping)).status,403);
  assert.equal((await lab.request('GET','/api/v2/home',undefined,ping)).status,200);
  const currentQuestion=await lab.request('GET',questionRoute+'?date='+date,undefined,ping);
  assert.equal(currentQuestion.status,200);
  assert.deepEqual([currentQuestion.data.day.id,currentQuestion.data.day.question],[assignmentId,question]);
  assert.deepEqual(currentQuestion.data.day.answered,[true,false]);
  assert.deepEqual(currentQuestion.data.day.answers,{});
  assert.equal((await lab.request('PUT',answers,lab.command(ping,{assignmentId,date,text:'synthetic answer belonging to ping'}),ping)).status,200);
  const revealed=await lab.request('GET',questionRoute+'?date='+date,undefined,ping);
  assert.deepEqual(revealed.data.day.answers,{'0':ownAnswer.text,'1':'synthetic answer belonging to ping'});
 }finally{await lab.stop();}
});
