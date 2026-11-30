export const albumInferenceSchemaVersion = 27;
export const albumInferenceTable = 'album_photo_location_inferences';
export const albumInferenceDDL = `
CREATE TABLE IF NOT EXISTS album_photo_location_inferences (
 photo_id TEXT PRIMARY KEY NOT NULL REFERENCES album_photo_locations(photo_id) ON DELETE CASCADE,
 located_at INTEGER NOT NULL CHECK(located_at>0),
 accuracy_meters REAL NOT NULL CHECK(accuracy_meters>0)
);
`;
