export const footprintsSchemaVersion = 26;
export const footprintTables = ['visited_cities', 'album_photo_locations'];

export const footprintsDDL = `
CREATE TABLE IF NOT EXISTS visited_cities (
 city_code TEXT PRIMARY KEY NOT NULL CHECK(length(city_code)=6),
 first_visit_date TEXT, note TEXT NOT NULL,
 revision INTEGER NOT NULL CHECK(revision>0),
 created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, deleted_at INTEGER
);
CREATE TABLE IF NOT EXISTS album_photo_locations (
 photo_id TEXT PRIMARY KEY NOT NULL REFERENCES album_photos(id) ON DELETE CASCADE,
 city_code TEXT CHECK(city_code IS NULL OR length(city_code)=6),
 place TEXT, address TEXT,
 latitude REAL CHECK(latitude BETWEEN -90 AND 90),
 longitude REAL CHECK(longitude BETWEEN -180 AND 180),
 altitude REAL, taken_at TEXT,
 source TEXT NOT NULL CHECK(source IN ('exif','manual','cleared')),
 status TEXT NOT NULL CHECK(status IN ('pending','confirmed','cleared')),
 revision INTEGER NOT NULL CHECK(revision>0), updated_at INTEGER NOT NULL,
 CHECK ((latitude IS NULL)=(longitude IS NULL)),
 CHECK (status<>'confirmed' OR city_code IS NOT NULL),
 CHECK ((status='cleared')=(source='cleared')),
 CHECK (status<>'cleared' OR (city_code IS NULL AND latitude IS NULL AND place IS NULL AND address IS NULL AND altitude IS NULL AND taken_at IS NULL))
);
CREATE INDEX IF NOT EXISTS album_photo_locations_city ON album_photo_locations(city_code,photo_id) WHERE status='confirmed';
`;

export function migrateFootprints(db) {
  db.exec(footprintsDDL);
}

// This down migration is for an offline copy after preserving the Schema 26 business archive.
export function rollbackFootprints(db) {
  db.transaction(()=>{
    const result=db.prepare('UPDATE dataset_meta SET schema_version=25 WHERE schema_version=26').run();
    if (result.changes!==1) throw Error('FOOTPRINTS_ROLLBACK_REQUIRES_SCHEMA_26');
    db.exec('DROP TABLE album_photo_locations; DROP TABLE visited_cities');
  }).immediate();
}
