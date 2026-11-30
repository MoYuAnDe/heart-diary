export const authActivityDDL='CREATE TABLE IF NOT EXISTS auth_device_activity(device_id TEXT PRIMARY KEY REFERENCES devices(device_id),name TEXT CHECK(name IS NULL OR length(name)<=120),login_at INTEGER,last_active_at INTEGER);';

// Unknown legacy login times/names stay null. Registration stays in devices.
export function migrateAccountSecurity(db){db.exec(authActivityDDL)}
