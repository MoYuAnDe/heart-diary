export const profilesDDL=`CREATE TABLE IF NOT EXISTS profiles(role TEXT PRIMARY KEY CHECK(role IN ('peng','ping')),name TEXT NOT NULL,avatar_asset_id TEXT REFERENCES media_assets(asset_id),revision INTEGER NOT NULL CHECK(revision>=1),updated_at INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS relationship_settings(id TEXT PRIMARY KEY CHECK(id='couple-lab'),start_date TEXT NOT NULL,revision INTEGER NOT NULL CHECK(revision>=1),updated_at INTEGER NOT NULL);`;
export function migrateProfiles(db){db.exec(profilesDDL)}
