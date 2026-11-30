export function fail(status,code){throw Object.assign(new Error(code),{status,code})}
export function authorize(ctx,owner){if(ctx.role!=='admin'&&ctx.role!==owner)fail(403,'FORBIDDEN')}
export const idValid=s=>typeof s==='string'&&/^[A-Za-z0-9_-]{1,80}$/.test(s);
export function requireBoundMember(db,ctx){
 if(!['peng','ping'].includes(ctx?.role))fail(403,'FORBIDDEN');
 if(!db.prepare(`SELECT 1 FROM auth_installations i JOIN devices d ON d.device_id=i.current_device_id
  WHERE i.state='bound' AND d.status='active' AND d.device_id=? AND d.role=?`).get(ctx.deviceId,ctx.role))
   fail(403,'DEVICE_BINDING_REQUIRED');
}
