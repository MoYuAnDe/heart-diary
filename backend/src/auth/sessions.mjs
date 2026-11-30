import crypto from 'node:crypto';
import {fail,idValid} from './authorize.mjs';
import {hash,random,bindDevice} from './devices.mjs';
import {deviceBindingRequired} from '../config/runtime.mjs';
import {recordAdminEvent} from '../admin/audit.mjs';

export const roles=['peng','ping','admin'];
export const boundDeviceSessionTtlMs=30*24*60*60*1000;
const kdf=(password,salt)=>crypto.pbkdf2Sync(password,salt,100000,32,'sha256').toString('hex');
export function passwordMatches(password,credential){
 if(!credential)return false;
 const params=JSON.parse(credential.kdf_params);
 return crypto.timingSafeEqual(Buffer.from(kdf(password,params.salt),'hex'),Buffer.from(credential.password_hash,'hex'));
}
export function passwordCredential(password){const salt=crypto.randomBytes(16).toString('hex');return {passwordHash:kdf(password,salt),kdfParams:JSON.stringify({salt,algorithm:'pbkdf2-sha256',iterations:100000})}}
export function seedCredentials(db,passwords){db.transaction(()=>{for(const role of roles){if(db.prepare('SELECT role FROM credentials WHERE role=?').get(role))continue;const password=passwords?.[role];if(typeof password!=='string'||!password.length)throw Error('BOOTSTRAP_REQUIRED_OR_INVALID');const c=passwordCredential(password);db.prepare('INSERT INTO credentials VALUES (?,?,?)').run(role,c.passwordHash,c.kdfParams)}})()}
export function checkPasswordAttempts(db,role,now){const attempt=db.prepare('SELECT * FROM login_attempts WHERE key=?').get(role);if(attempt?.until>now&&attempt.count>=5)fail(429,'LOGIN_THROTTLED')}
export function recordPasswordFailure(db,role,now){db.prepare('INSERT INTO login_attempts VALUES (?,1,?) ON CONFLICT(key) DO UPDATE SET count=CASE WHEN until>? THEN count+1 ELSE 1 END,until=excluded.until').run(role,now+60000,now)}
export function clearPasswordAttempts(db,role){db.prepare('DELETE FROM login_attempts WHERE key=?').run(role)}

// The exact verified hash must still be current under BEGIN IMMEDIATE before
// login inserts a token. A concurrent password change therefore wins safely.
export function prepareLogin(db,input,now){
 if(!input||!roles.includes(input.role)||typeof input.password!=='string'||input.password.length>256||Object.keys(input).some(k=>!['role','password','deviceId','deviceCredential','deviceName'].includes(k))||(input.deviceId!==undefined&&!idValid(input.deviceId))||(input.deviceCredential!==undefined&&(typeof input.deviceCredential!=='string'||! /^[a-f0-9]{64}$/.test(input.deviceCredential)))||(input.deviceId===undefined&&input.deviceCredential!==undefined)||(input.deviceName!==undefined&&(typeof input.deviceName!=='string'||input.deviceName.length>120)))fail(401,'INVALID_LOGIN');
 if(deviceBindingRequired()&&input.role!=='admin')fail(401,'DEVICE_BINDING_REQUIRED');
 checkPasswordAttempts(db,input.role,now);
 const credential=db.prepare('SELECT * FROM credentials WHERE role=?').get(input.role);
 if(!passwordMatches(input.password,credential)){recordPasswordFailure(db,input.role,now);fail(401,'INVALID_LOGIN')}
 return credential;
}
export function completeLogin(db,input,pub,now,verified,auditMeta){return db.transaction(()=>{
 if(deviceBindingRequired()&&input.role!=='admin')fail(401,'DEVICE_BINDING_REQUIRED');
 const credential=db.prepare('SELECT * FROM credentials WHERE role=?').get(input.role);
 if(!credential||credential.password_hash!==verified.password_hash||credential.kdf_params!==verified.kdf_params)fail(401,'INVALID_LOGIN');
 const device=bindDevice(db,input.role,input,now);clearPasswordAttempts(db,input.role);
 const generation=(db.prepare('SELECT max(session_generation) n FROM device_sessions WHERE device_id=?').get(device.deviceId).n??0)+1;
 const revokedSessionCount=db.prepare('UPDATE device_sessions SET revoked_at=? WHERE device_id=? AND role=? AND revoked_at IS NULL').run(now,device.deviceId,input.role).changes;
 const token=random(),sessionId=crypto.randomUUID();db.prepare('INSERT INTO device_sessions VALUES (?,?,?,?,?,?,?,?,?)').run(sessionId,input.role,device.deviceId,hash(token),generation,pub.datasetEpoch,pub.authGeneration,null,now+3600000);
 if(pub.schemaVersion>=16)db.prepare('INSERT INTO auth_device_activity VALUES (?,?,?,?) ON CONFLICT(device_id) DO UPDATE SET name=CASE WHEN ? THEN excluded.name ELSE name END,login_at=excluded.login_at,last_active_at=excluded.last_active_at').run(device.deviceId,input.deviceName??null,now,now,input.deviceName!==undefined?1:0);
 if(auditMeta){
  const identity={actor:input.role,owner:input.role,deviceId:device.deviceId,result:'success'};
  recordAdminEvent(db,pub,auditMeta,{...identity,eventType:'APP_LOGIN'},now);
  recordAdminEvent(db,pub,auditMeta,{...identity,eventType:'APP_SESSION_CREATED',targetType:'session',targetId:sessionId},now);
  if(revokedSessionCount)recordAdminEvent(db,pub,auditMeta,{...identity,eventType:'APP_SESSION_REVOKED',after:{revokedSessionCount}},now);
 }
 return {token,sessionId,...device,sessionGeneration:generation,datasetEpoch:pub.datasetEpoch,authGeneration:pub.authGeneration};
}).immediate()}
export function login(db,input,pub,now){return completeLogin(db,input,pub,now,prepareLogin(db,input,now))}
export function authenticate(db,req,pub,now,{touchActivity=true}={}){
 const token=req.headers.authorization;if(typeof token!=='string'||!/^Bearer [a-f0-9]{64}$/.test(token))fail(401,'UNAUTHENTICATED');
 const s=db.prepare('SELECT s.*,d.status FROM device_sessions s JOIN devices d ON d.device_id=s.device_id AND d.role=s.role WHERE s.token_hash=?').get(hash(token.slice(7)));
 if(!s||s.revoked_at!==null||s.expires_at<=now||s.status!=='active'||s.dataset_epoch!==pub.datasetEpoch||s.auth_generation!==pub.authGeneration)fail(401,'UNAUTHENTICATED');
 if(deviceBindingRequired()&&s.role!=='admin'&&(pub.schemaVersion<17||!db.prepare("SELECT 1 FROM auth_installations WHERE current_device_id=? AND state='bound'").get(s.device_id)))fail(401,'DEVICE_BINDING_REQUIRED');
 if(touchActivity&&pub.schemaVersion>=16)db.prepare('INSERT INTO auth_device_activity(device_id,last_active_at) VALUES (?,?) ON CONFLICT(device_id) DO UPDATE SET last_active_at=excluded.last_active_at').run(s.device_id,now);
 return {role:s.role,deviceId:s.device_id,sessionId:s.session_id,sessionGeneration:s.session_generation,datasetEpoch:s.dataset_epoch,authGeneration:s.auth_generation};
}
