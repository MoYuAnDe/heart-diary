import {fail,authorize,idValid} from './authorize.mjs';
import {authenticate,roles,passwordMatches,passwordCredential,checkPasswordAttempts,recordPasswordFailure,clearPasswordAttempts} from './sessions.mjs';
import {recordAdminEvent} from '../admin/audit.mjs';

const iso=value=>value===null||value===undefined?null:new Date(value).toISOString();
function target(ctx,role){if(!roles.includes(role))fail(400,'INVALID_SECURITY_REQUEST');authorize(ctx,role);return role}
function object(body,keys){if(!body||typeof body!=='object'||Array.isArray(body)||Object.keys(body).length!==keys.length||keys.some(k=>!Object.hasOwn(body,k)))fail(400,'INVALID_SECURITY_REQUEST')}
function proof(value){if(typeof value!=='string'||value.length>256)fail(400,'INVALID_SECURITY_REQUEST')}
function verifyProof(db,role,value,code,now){
 proof(value);checkPasswordAttempts(db,role,now);
 if(!passwordMatches(value,db.prepare('SELECT * FROM credentials WHERE role=?').get(role)))throw Object.assign(new Error(code),{status:403,code,passwordAttemptRole:role});
 clearPasswordAttempts(db,role);
}
export function newPasswordCredential(db,body){
 if(typeof body.newPassword!=='string'||typeof body.confirmPassword!=='string')fail(400,'INVALID_SECURITY_REQUEST');
 if(body.newPassword.length<8||body.newPassword.length>256)fail(400,'INVALID_NEW_PASSWORD');
 if(body.newPassword!==body.confirmPassword)fail(400,'PASSWORD_MISMATCH');
 // Evaluate every account and expose only one generic reuse error.
 const reused=db.prepare('SELECT * FROM credentials').all().map(c=>passwordMatches(body.newPassword,c)).some(Boolean);
 if(reused)fail(400,'PASSWORD_REUSED');
 return passwordCredential(body.newPassword);
}
export function readSecurityDevices(db,ctx,role,pub,now){
 target(ctx,role);
 const currentDeviceId=ctx.role===role?ctx.deviceId:null;
 const rows=db.prepare('SELECT d.device_id,d.created_at,d.status,a.name,a.login_at,a.last_active_at FROM devices d LEFT JOIN auth_device_activity a ON a.device_id=d.device_id WHERE d.role=? ORDER BY d.created_at DESC,d.device_id').all(role);
 const devices=rows.map(d=>{
  const sessions=db.prepare('SELECT revoked_at,expires_at FROM device_sessions WHERE role=? AND device_id=? AND dataset_epoch=? AND auth_generation=?').all(role,d.device_id,pub.datasetEpoch,pub.authGeneration);
  const activeSessionCount=d.status==='active'?sessions.filter(s=>s.revoked_at===null&&s.expires_at>now).length:0;
  const expired=d.status==='active'&&sessions.some(s=>s.revoked_at===null&&s.expires_at<=now);
  return {deviceId:d.device_id,name:d.name??null,registeredAt:iso(d.created_at),loginAt:iso(d.login_at),lastActiveAt:iso(d.last_active_at),activeSessionCount,status:activeSessionCount?'active':expired?'expired':'signed_out',current:d.device_id===currentDeviceId};
 });
 return {targetRole:role,currentDeviceId,devices};
}
function binding(db,role,id){if(!idValid(id))fail(400,'INVALID_SECURITY_REQUEST');if(!db.prepare('SELECT device_id FROM devices WHERE device_id=? AND role=?').get(id,role))fail(404,'DEVICE_NOT_FOUND')}

// These request-only proofs never enter a business envelope or receipt. The
// live session, proof, new hash and all revocations share one writer lock.
export function executeSecurityCommand(db,req,pub,body,path,now,inject=()=>false,auditMeta){try{return db.transaction(()=>{
 const ctx=authenticate(db,req,pub,now);let result;
 if(path==='/password'||path==='/reset-password'){
  const reset=path==='/reset-password';let role;
  if(reset){if(ctx.role!=='admin')fail(403,'FORBIDDEN');object(body,['targetRole','adminPassword','newPassword','confirmPassword']);if(body.targetRole==='admin')fail(403,'FORBIDDEN');role=target(ctx,body.targetRole);verifyProof(db,'admin',body.adminPassword,'ADMIN_PASSWORD_INVALID',now)}
  else{object(body,['currentPassword','newPassword','confirmPassword']);role=ctx.role;verifyProof(db,role,body.currentPassword,'CURRENT_PASSWORD_INVALID',now)}
  const c=newPasswordCredential(db,body);db.prepare('UPDATE credentials SET password_hash=?,kdf_params=? WHERE role=?').run(c.passwordHash,c.kdfParams,role);
  const revokedSessionCount=db.prepare('UPDATE device_sessions SET revoked_at=? WHERE role=? AND revoked_at IS NULL').run(now,role).changes;
  result={...(reset?{reset:true}:{changed:true}),targetRole:role,reauthenticationRequired:!reset,revokedSessionCount};
 }else if(path==='/revoke-device'||path==='/revoke-others'){
  const others=path==='/revoke-others';object(body,others?['targetRole','keepDeviceId']:['targetRole','deviceId']);const role=target(ctx,body.targetRole),id=others?body.keepDeviceId:body.deviceId;
  if(others&&role===ctx.role&&id!==ctx.deviceId)fail(403,'FORBIDDEN');binding(db,role,id);
  const revokedSessionCount=db.prepare('UPDATE device_sessions SET revoked_at=? WHERE role=? AND device_id '+(others?'<>':'=')+' ? AND revoked_at IS NULL').run(now,role,id).changes;
  result={revoked:true,targetRole:role,revokedSessionCount,currentSessionRevoked:role===ctx.role&&(others?ctx.deviceId!==id:ctx.deviceId===id)};
 }else fail(404,'NOT_FOUND');
 if(inject())throw Error('INJECTED_TXN_FAILURE');
 if(auditMeta)recordAdminEvent(db,pub,auditMeta,{eventType:result.revoked?'APP_SESSION_REVOKED':result.reset?'APP_PASSWORD_RESET':'APP_PASSWORD_CHANGED',
  result:'success',actor:ctx.role,owner:result.targetRole,deviceId:ctx.deviceId,after:{revokedSessionCount:result.revokedSessionCount}},now);
 return result;
}).immediate()}catch(error){
 // The credential/session transaction has rolled back. Persist only the
 // failed proof's account counter, so rolling back cannot reset its budget.
 if(error.passwordAttemptRole)recordPasswordFailure(db,error.passwordAttemptRole,now);
 throw error;
}}
