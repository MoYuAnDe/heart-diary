export const fieldsDDL=`
CREATE TABLE IF NOT EXISTS entry_moods(id TEXT PRIMARY KEY,label TEXT NOT NULL,enabled INTEGER NOT NULL CHECK(enabled IN (0,1)),sort_order INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS stickers(id TEXT PRIMARY KEY,label TEXT NOT NULL,asset_id TEXT NOT NULL REFERENCES media_assets(asset_id),enabled INTEGER NOT NULL CHECK(enabled IN (0,1)),state TEXT NOT NULL,sort_order INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS entry_mood_assignments(entry_id TEXT PRIMARY KEY,mood_id TEXT NOT NULL REFERENCES entry_moods(id));
CREATE TABLE IF NOT EXISTS entry_orders(entry_id TEXT PRIMARY KEY,order_revision INTEGER NOT NULL CHECK(order_revision>=1));`;
export function migrateEntryFields(db){db.exec(fieldsDDL);db.prepare("INSERT OR IGNORE INTO entry_moods VALUES ('mood-calm','平静',1,0)").run();db.prepare("INSERT OR IGNORE INTO entry_moods VALUES ('mood-legacy','旧词',0,1)").run();}
