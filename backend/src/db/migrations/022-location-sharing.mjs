export const locationSharingDDL = `
CREATE TABLE IF NOT EXISTS location_device_state(
 device_id TEXT PRIMARY KEY NOT NULL REFERENCES devices(device_id),
 consented INTEGER NOT NULL DEFAULT 0 CHECK(consented IN (0,1)),
 last_close_operation_id TEXT
);
CREATE TABLE IF NOT EXISTS location_role_state(
 role TEXT PRIMARY KEY NOT NULL CHECK(role IN ('peng','ping')),
 primary_device_id TEXT UNIQUE REFERENCES devices(device_id),
 revision INTEGER NOT NULL DEFAULT 0 CHECK(revision>=0),
 generation INTEGER NOT NULL DEFAULT 0 CHECK(generation>=0),
 enabled INTEGER NOT NULL DEFAULT 0 CHECK(enabled IN (0,1)),
 disabled_at INTEGER,
 session_id TEXT,
 last_sequence INTEGER NOT NULL DEFAULT 0 CHECK(last_sequence>=0),
 last_captured_at INTEGER
);
CREATE TRIGGER IF NOT EXISTS location_device_invalidated
AFTER UPDATE OF status, role ON devices
WHEN NEW.status<>'active' OR OLD.role<>NEW.role
BEGIN
 UPDATE location_role_state SET primary_device_id=NULL, revision=revision+1, generation=generation+1,
  session_id=NULL, last_sequence=0, last_captured_at=NULL WHERE primary_device_id=OLD.device_id;
 DELETE FROM location_device_state WHERE device_id=OLD.device_id;
END;
CREATE TRIGGER IF NOT EXISTS location_binding_invalidated
AFTER UPDATE OF current_device_id, state, binding_generation ON auth_installations
WHEN OLD.state='bound' AND (NEW.state<>'bound' OR NEW.current_device_id IS NOT OLD.current_device_id
 OR NEW.binding_generation<>OLD.binding_generation)
BEGIN
 UPDATE location_role_state SET primary_device_id=NULL, revision=revision+1, generation=generation+1,
  session_id=NULL, last_sequence=0, last_captured_at=NULL WHERE primary_device_id=OLD.current_device_id;
 DELETE FROM location_device_state WHERE device_id=OLD.current_device_id;
END;
`;

export function migrateLocationSharing(db) {
  db.exec(locationSharingDDL);
}
