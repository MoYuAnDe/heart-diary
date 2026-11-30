import crypto from 'node:crypto';import {fail} from './authorize.mjs';
export const hash=s=>crypto.createHash('sha256').update(s).digest('hex');
export const random=()=>crypto.randomBytes(32).toString('hex');
export function bindDevice(db,role,input,now){
 if(input.deviceId!==undefined){const d=db.prepare('SELECT * FROM devices WHERE device_id=?').get(input.deviceId);
  if(!d||d.role!==role||d.status!=='active'||typeof input.deviceCredential!=='string'||hash(input.deviceCredential)!==d.credential_hash)fail(401,'INVALID_LOGIN');return {deviceId:d.device_id};
 }
 const deviceId=crypto.randomUUID(),deviceCredential=random();db.prepare('INSERT INTO devices VALUES (?,?,?,?,?)').run(deviceId,role,hash(deviceCredential),'active',now);return {deviceId,deviceCredential};
}
