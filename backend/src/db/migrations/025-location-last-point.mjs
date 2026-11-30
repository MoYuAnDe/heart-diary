export const locationLastPointSchemaVersion = 25;

export const locationLastPointDDL = `
CREATE TABLE IF NOT EXISTS location_last_points(
 role TEXT PRIMARY KEY NOT NULL REFERENCES location_role_state(role),
 device_id TEXT NOT NULL REFERENCES devices(device_id),
 session_id TEXT NOT NULL,
 generation INTEGER NOT NULL,
 sequence INTEGER NOT NULL,
 latitude REAL NOT NULL CHECK(latitude BETWEEN -90 AND 90),
 longitude REAL NOT NULL CHECK(longitude BETWEEN -180 AND 180),
 coordinate_system TEXT NOT NULL CHECK(coordinate_system='WGS84'),
 accuracy REAL NOT NULL CHECK(accuracy BETWEEN 0 AND 100000),
 captured_at INTEGER NOT NULL,
 received_at INTEGER NOT NULL,
 interval_seconds INTEGER NOT NULL CHECK(interval_seconds BETWEEN 15 AND 900)
);
CREATE TRIGGER IF NOT EXISTS location_last_point_invalidated
AFTER UPDATE OF primary_device_id, session_id, enabled ON location_role_state
WHEN NEW.enabled=0 OR NEW.session_id IS NOT OLD.session_id OR NEW.primary_device_id IS NOT OLD.primary_device_id
BEGIN
 DELETE FROM location_last_points WHERE role=OLD.role;
END;
`;

export function migrateLocationLastPoint(db) { db.exec(locationLastPointDDL); }
