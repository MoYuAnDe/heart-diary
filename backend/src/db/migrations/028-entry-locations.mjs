export const entryLocationSchemaVersion = 28;
export const diaryEntryCityTable = 'diary_entry_cities';
export const entryLocationDDL = `
CREATE TABLE IF NOT EXISTS diary_entry_cities (
 entry_id TEXT PRIMARY KEY NOT NULL,
 city_code TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS diary_entries_by_city ON diary_entry_cities(city_code,entry_id);
`;
