import crypto from 'node:crypto';
import {fail,idValid} from './authorize.mjs';
import {authenticate,boundDeviceSessionTtlMs,passwordMatches,checkPasswordAttempts,recordPasswordFailure,clearPasswordAttempts} from './sessions.mjs';
import {hash,random} from './devices.mjs';
import {recordAdminEvent} from '../admin/audit.mjs';

const purposes=['register','session','lock-reset'];
const iso=n=>n===null?null:new Date(n).toISOString();
export const findInstallation=(db,id)=>db.prepare('SELECT * FROM auth_installations WHERE installation_id=?').get(id);
const pairingLifetimeMs=600_000;
const pairingFailureLimit=5;
export function deviceAuthRateLimiter(){
 const peers=new Map();
 return (peer,now)=>{
  for(const [address,budget] of peers)if(budget.until<=now)peers.delete(address);
  let budget=peers.get(peer);
  if(!budget){if(peers.size>=512)fail(429,'DEVICE_CHALLENGE_THROTTLED');budget={count:0,until:now+60000};peers.set(peer,budget);}
  if(++budget.count>120)fail(429,'DEVICE_CHALLENGE_THROTTLED');
 };
}
function object(input,required,optional=[]){
 if(!input||typeof input!=='object'||Array.isArray(input)||required.some(k=>!Object.hasOwn(input,k))||Object.keys(input).some(k=>![...required,...optional].includes(k)))fail(400,'INVALID_DEVICE_REQUEST');
}
function base64(value,max,code){
 if(typeof value!=='string'||value.length===0||value.length>max||! /^[A-Za-z0-9+/]+={0,2}$/.test(value))fail(400,code);
 const bytes=Buffer.from(value,'base64');if(bytes.toString('base64')!==value)fail(400,code);return bytes;
}
function publicKey(value){
 const bytes=base64(value,256,'INVALID_DEVICE_KEY');let key;
 try{key=crypto.createPublicKey({key:bytes,format:'der',type:'spki'});}catch{fail(400,'INVALID_DEVICE_KEY');}
 if(key.asymmetricKeyType!=='ec'||key.asymmetricKeyDetails?.namedCurve!=='prime256v1'||key.export({type:'spki',format:'der'}).toString('base64')!==value)fail(400,'INVALID_DEVICE_KEY');
 return key;
}
function version(pub){if(pub.schemaVersion<17)fail(426,'SCHEMA_UPGRADE_REQUIRED');}
export function projectInstallation(db,i){
 const d=i.current_device_id?db.prepare('SELECT d.role,d.status,a.last_active_at FROM devices d LEFT JOIN auth_device_activity a ON a.device_id=d.device_id WHERE d.device_id=?').get(i.current_device_id):null;
 const state=i.state==='bound'&&d?.status!=='active'?'revoked':i.state;
 return {installationId:i.installation_id,registrationNumber:i.registration_number,deviceName:i.device_name,state,role:state==='bound'?d.role:null,bindingGeneration:i.binding_generation,lockResetGeneration:i.lock_reset_generation,deviceId:state==='bound'?i.current_device_id:null,registeredAt:iso(i.created_at),boundAt:iso(i.bound_at),lastActiveAt:iso(Math.max(i.last_active_at??0,d?.last_active_at??0)),publicKeySha256:hash(Buffer.from(i.public_key,'base64'))};
}

const displayText = (value, limit) => typeof value === 'string' ? value.replace(/[\x00-\x1f\x7f]/g, ' ').trim().slice(0,limit) || null : null;

export function readInstallationPairing(db, installationId) {
 return db.prepare('SELECT * FROM admin_device_pairing WHERE installation_id=?').get(installationId);
}

function pairingHash(code, i, pub) {
 const scope=JSON.stringify([pub.datasetEpoch,i.installation_id,i.public_key,i.binding_generation]);
 return crypto.scryptSync(code,scope,32);
}

function issuePairing(db, i, pub, now, request) {
 const previous=readInstallationPairing(db,i.installation_id)?.code_hash;
 let code, codeHash;
 do {
  code=crypto.randomInt(100_000_000).toString().padStart(8,'0');
  codeHash=pairingHash(code,i,pub).toString('hex');
 }while(codeHash===previous);
 const expiresAt=now+pairingLifetimeMs;
 db.prepare(`INSERT INTO admin_device_pairing(installation_id,code_hash,dataset_epoch,binding_generation,
  expires_at,failed_count,consumed_at,device_model,android_version,app_version) VALUES (?,?,?,?,?,0,NULL,?,?,?)
  ON CONFLICT(installation_id) DO UPDATE SET code_hash=excluded.code_hash,dataset_epoch=excluded.dataset_epoch,
  binding_generation=excluded.binding_generation,expires_at=excluded.expires_at,failed_count=0,consumed_at=NULL,
  device_model=COALESCE(excluded.device_model,device_model),android_version=COALESCE(excluded.android_version,android_version),
  app_version=COALESCE(excluded.app_version,app_version)`).run(i.installation_id,codeHash,
  pub.datasetEpoch,i.binding_generation,expiresAt,displayText(request.deviceModel,120),displayText(request.androidVersion,40),displayText(request.appVersion,40));
 return {pairingCode:code,pairingExpiresAt:iso(expiresAt)};
}

function pairingCurrent(pairing, i, pub, now) {
 return pairing?.code_hash && pairing.dataset_epoch===pub.datasetEpoch && pairing.binding_generation===i.binding_generation &&
  pairing.consumed_at===null && pairing.expires_at>now;
}

export function installationPairingValid(pairing, i, pub, now) {
 return Boolean(pairingCurrent(pairing,i,pub,now) && pairing.failed_count<pairingFailureLimit);
}

// The caller commits the failure counter before returning an invalid-code error.
export function checkInstallationPairing(db, i, pub, now, code) {
 const pairing=readInstallationPairing(db,i.installation_id);
 if(!pairingCurrent(pairing,i,pub,now))return {status:409,code:'DEVICE_PAIRING_EXPIRED'};
 if(pairing.failed_count>=pairingFailureLimit)return {status:429,code:'DEVICE_PAIRING_THROTTLED'};
 const expected=Buffer.from(pairing.code_hash,'hex');
 if(expected.length===32&&crypto.timingSafeEqual(expected,pairingHash(code,i,pub)))return null;
 db.prepare('UPDATE admin_device_pairing SET failed_count=failed_count+1 WHERE installation_id=?').run(i.installation_id);
 return {status:403,code:'DEVICE_PAIRING_INVALID'};
}

export function createDeviceChallenge(db,input,pub,now){
 version(pub);object(input,['installationId','purpose'],['publicKey','deviceName']);
 if(!idValid(input.installationId)||!purposes.includes(input.purpose)||(input.deviceName!==undefined&&(typeof input.deviceName!=='string'||input.deviceName.length>120)))fail(400,'INVALID_DEVICE_REQUEST');
 return db.transaction(()=>{
  const i=findInstallation(db,input.installationId);
  if(input.purpose==='register'){
   publicKey(input.publicKey);if(i&&i.public_key!==input.publicKey)fail(409,'INSTALLATION_KEY_MISMATCH');
  }else if(input.publicKey!==undefined||input.deviceName!==undefined)fail(400,'INVALID_DEVICE_REQUEST');
  else if(!i)fail(404,'INSTALLATION_NOT_FOUND');
  db.prepare('DELETE FROM auth_device_challenges WHERE expires_at<=?').run(now);
  if(db.prepare('SELECT count(*) n FROM auth_device_challenges').get().n>=1024||db.prepare('SELECT count(*) n FROM auth_device_challenges WHERE installation_id=?').get(input.installationId).n>=8)fail(429,'DEVICE_CHALLENGE_THROTTLED');
  const challengeId=crypto.randomUUID(),expiresAt=now+60000,key=input.publicKey??i.public_key;
  const payload=Buffer.from(JSON.stringify({domain:'heartdiary-device-v1',challengeId,purpose:input.purpose,installationId:input.installationId,publicKeySha256:hash(Buffer.from(key,'base64')),nonce:random(),datasetEpoch:pub.datasetEpoch,authGeneration:pub.authGeneration,bindingGeneration:i?.binding_generation??0,expiresAt})).toString('base64');
  db.prepare('INSERT INTO auth_device_challenges VALUES (?,?,?,?,?,?,?,?,?,?,?)').run(challengeId,input.installationId,input.purpose,key,input.deviceName??null,payload,pub.datasetEpoch,pub.authGeneration,i?.binding_generation??0,now,expiresAt);
  return {challengeId,payload,expiresAt};
 }).immediate();
}

export function completeDeviceAuth(db,input,pub,now,{pairingRequest,meta}={}){
 version(pub);
 try{object(input,['challengeId','signature']);if(!idValid(input.challengeId))fail(400,'INVALID_DEVICE_REQUEST');}
 catch(error){recordAdminEvent(db,pub,meta,{eventType:'DEVICE_AUTHENTICATED',result:'failure',reasonCode:error.code},now);throw error;}
 // Invalid proof attempts consume a challenge too. Return an error value from
 // the committed transaction before throwing, so failure cannot roll it back.
 const result=db.transaction(()=>{
  const c=db.prepare('SELECT * FROM auth_device_challenges WHERE challenge_id=?').get(input.challengeId);
  let i=c?findInstallation(db,c.installation_id):null;
  const audit=(eventType,result,fields={})=>recordAdminEvent(db,pub,meta,{eventType,result,installationId:c?.installation_id,
   targetType:'installation',targetId:c?.installation_id,...fields},now);
  const rejected=(error='INVALID_DEVICE_PROOF',status=401)=>{
   const identity=i?projectInstallation(db,i):null;
   const fields={reasonCode:error,owner:identity?.role,deviceId:identity?.deviceId};
   audit('DEVICE_AUTHENTICATED','failure',fields);
   if(c?.purpose==='session')audit('DEVICE_LOGIN','failure',fields);
   return {error,status};
  };
  if(!c)return rejected();
  db.prepare('DELETE FROM auth_device_challenges WHERE challenge_id=?').run(c.challenge_id);
  if(c.expires_at<=now||c.dataset_epoch!==pub.datasetEpoch||c.auth_generation!==pub.authGeneration)return rejected();
  let verified=false;try{verified=crypto.verify('sha256',Buffer.from(c.payload,'base64'),publicKey(c.public_key),base64(input.signature,128,'INVALID_DEVICE_PROOF'));}catch{}
  if(!verified)return rejected();
  if(i&&(i.public_key!==c.public_key||i.binding_generation!==c.binding_generation))return rejected();
  if(!i){
   if(c.purpose!=='register'||db.prepare('SELECT count(*) n FROM auth_installations').get().n>=2048)return rejected('DEVICE_REGISTRATION_UNAVAILABLE',429);
   if(db.prepare('SELECT 1 FROM auth_installations WHERE public_key=?').get(c.public_key))return rejected('INSTALLATION_KEY_MISMATCH',409);
   const code=crypto.randomBytes(6).toString('hex').toUpperCase();
   db.prepare("INSERT INTO auth_installations(installation_id,registration_number,public_key,device_name,state,created_at,last_active_at) VALUES (?,?,?,?,'pending',?,?)").run(c.installation_id,'HD-'+code.slice(0,6)+'-'+code.slice(6),c.public_key,c.device_name,now,now);
   i=findInstallation(db,c.installation_id);
   audit('DEVICE_REGISTERED','success',{after:{state:'pending',bindingGeneration:0}});
  }
  db.prepare('UPDATE auth_installations SET last_active_at=? WHERE installation_id=?').run(now,i.installation_id);
  i=findInstallation(db,i.installation_id);
  const metadata=projectInstallation(db,i);
  const identity={actor:metadata.role,owner:metadata.role,deviceId:metadata.deviceId};
  if(c.purpose==='lock-reset'){
   if(metadata.state!=='bound'||i.lock_reset_until===null||i.lock_reset_until<=now)return rejected('LOCK_RESET_NOT_AUTHORIZED',403);
   db.prepare('UPDATE auth_installations SET lock_reset_until=NULL WHERE installation_id=?').run(i.installation_id);
   audit('DEVICE_AUTHENTICATED','success',identity);
   audit('DEVICE_LOCK_RESET_CONSUMED','success',identity);
   return {...metadata,lockResetAuthorized:true};
  }
  audit('DEVICE_AUTHENTICATED','success',identity);
  if(metadata.state!=='bound'&&pairingRequest&&pub.schemaVersion>=20)return {...metadata,...issuePairing(db,i,pub,now,pairingRequest)};
  if(c.purpose==='register'||metadata.state!=='bound')return metadata;
  const generation=(db.prepare('SELECT max(session_generation) n FROM device_sessions WHERE device_id=?').get(i.current_device_id).n??0)+1;
  const revokedSessionCount=db.prepare('UPDATE device_sessions SET revoked_at=? WHERE device_id=? AND revoked_at IS NULL').run(now,i.current_device_id).changes;
  if(revokedSessionCount)audit('DEVICE_SESSION_REVOKED','success',{...identity,reasonCode:'SESSION_ROTATED',after:{revokedSessionCount}});
  const token=random(),sessionId=crypto.randomUUID();
  db.prepare('INSERT INTO device_sessions VALUES (?,?,?,?,?,?,?,?,?)').run(sessionId,metadata.role,i.current_device_id,hash(token),generation,pub.datasetEpoch,pub.authGeneration,null,now+boundDeviceSessionTtlMs);
  db.prepare('INSERT INTO auth_device_activity VALUES (?,?,?,?) ON CONFLICT(device_id) DO UPDATE SET login_at=excluded.login_at,last_active_at=excluded.last_active_at').run(i.current_device_id,i.device_name,now,now);
  audit('DEVICE_LOGIN','success',identity);
  audit('DEVICE_SESSION_CREATED','success',{...identity,targetType:'device_session',targetId:sessionId});
  return {...metadata,token,sessionId,sessionGeneration:generation,datasetEpoch:pub.datasetEpoch,authGeneration:pub.authGeneration};
 }).immediate();
 if(result.error)fail(result.status??401,result.error);return result;
}

export function readInstallations(db,ctx){
 if(ctx.role!=='admin')fail(403,'FORBIDDEN');
 return {installations:db.prepare('SELECT * FROM auth_installations ORDER BY created_at DESC,installation_id').all().map(i=>projectInstallation(db,i))};
}

const transitionTypes={'unbind-installation':'DEVICE_UNBOUND','revoke-installation':'DEVICE_REVOKED','reset-app-lock':'DEVICE_LOCK_RESET_GRANTED'};
const bindingSummary=({state,role,deviceId,bindingGeneration,lockResetGeneration})=>({state,role,deviceId,bindingGeneration,lockResetGeneration});

// Both callers hold the same immediate writer lock while checking authorization and generation.
export function transitionInstallation(db,pub,i,action,targetRole,now,actor,meta){
 const before=projectInstallation(db,i);
 let revokedSessionCount=0;
 if(action==='reset-app-lock'){
  if(before.state!=='bound')fail(409,'INSTALLATION_NOT_BOUND');
  db.prepare('UPDATE auth_installations SET lock_reset_generation=lock_reset_generation+1,lock_reset_until=? WHERE installation_id=?').run(now+600000,i.installation_id);
 }else{
  if(i.current_device_id){
   db.prepare("UPDATE devices SET status='revoked' WHERE device_id=?").run(i.current_device_id);
   revokedSessionCount=db.prepare('UPDATE device_sessions SET revoked_at=? WHERE device_id=? AND revoked_at IS NULL').run(now,i.current_device_id).changes;
  }
  let deviceId=null;
  const binding=action==='bind-installation';
  if(binding){
   deviceId=crypto.randomUUID();
   // This installation only authenticates by signing. The legacy hash has no retained secret.
   db.prepare('INSERT INTO devices VALUES (?,?,?,?,?)').run(deviceId,targetRole,hash(random()),'active',now);
   db.prepare('INSERT INTO auth_device_activity VALUES (?,?,?,?)').run(deviceId,i.device_name,null,now);
  }
  const state=binding?'bound':action==='unbind-installation'?'unbound':'revoked';
  db.prepare('UPDATE auth_installations SET state=?,current_device_id=?,binding_generation=binding_generation+1,lock_reset_until=NULL,bound_at=? WHERE installation_id=?').run(state,deviceId,binding?now:null,i.installation_id);
  db.prepare('DELETE FROM auth_device_challenges WHERE installation_id=?').run(i.installation_id);
  if(pub.schemaVersion>=20)db.prepare('UPDATE admin_device_pairing SET code_hash=NULL,consumed_at=? WHERE installation_id=?').run(now,i.installation_id);
 }
 const after=projectInstallation(db,findInstallation(db,i.installation_id));
 const eventType=action==='bind-installation'?(before.state==='bound'?'DEVICE_REBOUND':'DEVICE_BOUND'):transitionTypes[action];
 const target={installationId:i.installation_id,targetType:'installation',targetId:i.installation_id,actor,result:'success'};
 recordAdminEvent(db,pub,meta,{...target,eventType,owner:after.role??before.role,deviceId:after.deviceId??i.current_device_id,
  before:{...bindingSummary(before),previousDeviceId:i.current_device_id},after:{...bindingSummary(after),revokedSessionCount}},now);
 if(revokedSessionCount)recordAdminEvent(db,pub,meta,{...target,eventType:'DEVICE_SESSION_REVOKED',owner:before.role,
  deviceId:i.current_device_id,reasonCode:eventType,after:{revokedSessionCount}},now);
 return after;
}

export function executeInstallationCommand(db,req,pub,body,action,now,meta){
 version(pub);
 try{return db.transaction(()=>{
  const ctx=authenticate(db,req,pub,now);if(ctx.role!=='admin')fail(403,'FORBIDDEN');
  if(!['bind-installation','unbind-installation','revoke-installation','reset-app-lock'].includes(action))fail(404,'NOT_FOUND');
  object(body,['installationId','adminPassword','expectedBindingGeneration',...(action==='bind-installation'?['targetRole']:[])]);
  if(!idValid(body.installationId)||!Number.isSafeInteger(body.expectedBindingGeneration)||body.expectedBindingGeneration<0||typeof body.adminPassword!=='string'||body.adminPassword.length>256)fail(400,'INVALID_DEVICE_REQUEST');
  if(action==='bind-installation'&&!['peng','ping'].includes(body.targetRole))fail(403,'FORBIDDEN');
  checkPasswordAttempts(db,'admin',now);
  if(!passwordMatches(body.adminPassword,db.prepare("SELECT * FROM credentials WHERE role='admin'").get()))throw Object.assign(new Error('ADMIN_PASSWORD_INVALID'),{status:403,code:'ADMIN_PASSWORD_INVALID',passwordAttemptRole:'admin'});
  clearPasswordAttempts(db,'admin');
  const i=findInstallation(db,body.installationId);if(!i)fail(404,'INSTALLATION_NOT_FOUND');
  if(i.binding_generation!==body.expectedBindingGeneration)fail(409,'BINDING_CHANGED');
  return transitionInstallation(db,pub,i,action,body.targetRole,now,ctx.role,meta);
 }).immediate();}catch(error){if(error.passwordAttemptRole)recordPasswordFailure(db,error.passwordAttemptRole,now);throw error;}
}
