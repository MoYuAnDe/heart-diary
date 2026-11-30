export const deviceBindingDDL=`
CREATE TABLE IF NOT EXISTS auth_installations(
 installation_id TEXT PRIMARY KEY,registration_number TEXT NOT NULL UNIQUE,public_key TEXT NOT NULL UNIQUE,
 device_name TEXT CHECK(device_name IS NULL OR length(device_name)<=120),
 state TEXT NOT NULL CHECK(state IN ('pending','bound','unbound','revoked')),
 current_device_id TEXT UNIQUE REFERENCES devices(device_id),binding_generation INTEGER NOT NULL DEFAULT 0 CHECK(binding_generation>=0),
 lock_reset_generation INTEGER NOT NULL DEFAULT 0 CHECK(lock_reset_generation>=0),lock_reset_until INTEGER,
 created_at INTEGER NOT NULL,bound_at INTEGER,last_active_at INTEGER);
CREATE TABLE IF NOT EXISTS auth_device_challenges(
 challenge_id TEXT PRIMARY KEY,installation_id TEXT NOT NULL,
 purpose TEXT NOT NULL CHECK(purpose IN ('register','session','lock-reset')),
 public_key TEXT NOT NULL,device_name TEXT,payload TEXT NOT NULL,
 dataset_epoch TEXT NOT NULL,auth_generation TEXT NOT NULL,binding_generation INTEGER NOT NULL,
 created_at INTEGER NOT NULL,expires_at INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS auth_device_challenges_installation ON auth_device_challenges(installation_id);
`;

export function migrateDeviceBinding(db){db.exec(deviceBindingDDL);}

// Invoke only in an isolated/offline root after disabling this feature. Existing
// role credentials and business records survive. Device sessions are denied
// before their installation metadata disappears; never resurrect an old token.
export function rollbackDeviceBinding(db){
 db.exec("UPDATE device_sessions SET revoked_at=COALESCE(revoked_at,0) WHERE device_id IN (SELECT current_device_id FROM auth_installations WHERE current_device_id IS NOT NULL)");
 db.exec("UPDATE devices SET status='revoked' WHERE device_id IN (SELECT current_device_id FROM auth_installations WHERE current_device_id IS NOT NULL)");
 db.exec('DROP TABLE auth_device_challenges; DROP TABLE auth_installations;');
}
