export const sitesSchemaVersion = 24;
export const sitesImportDDL = `
CREATE TABLE IF NOT EXISTS sites_import_map (
 source TEXT NOT NULL, kind TEXT NOT NULL, source_id TEXT NOT NULL, target_id TEXT NOT NULL,
 source_sha256 TEXT NOT NULL, target_revision INTEGER NOT NULL,
 PRIMARY KEY(source,kind,source_id), UNIQUE(kind,target_id)
);
CREATE TABLE IF NOT EXISTS sites_import_runs (
 id TEXT PRIMARY KEY, source TEXT NOT NULL, fingerprint TEXT NOT NULL, imported_at INTEGER NOT NULL,
 result_json TEXT NOT NULL
);`;
export function migrateSitesImport(db) {db.exec(sitesImportDDL);}
