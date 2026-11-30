export const albumCommentsDDL = `
CREATE TABLE IF NOT EXISTS album_comments(
 id TEXT PRIMARY KEY NOT NULL,
 photo_id TEXT NOT NULL REFERENCES album_photos(id),
 author_role TEXT NOT NULL CHECK(author_role IN ('peng','ping')),
 content TEXT,
 created_at INTEGER NOT NULL CHECK(created_at>=0),
 updated_at INTEGER NOT NULL CHECK(updated_at>=created_at),
 revision INTEGER NOT NULL CHECK(revision>=1),
 deleted_at INTEGER,
 CHECK((deleted_at IS NULL AND content IS NOT NULL AND length(content) BETWEEN 1 AND 200) OR
       (deleted_at IS NOT NULL AND deleted_at=updated_at AND content IS NULL AND revision>=2))
);
CREATE INDEX IF NOT EXISTS album_comments_photo_live ON album_comments(photo_id,created_at,id) WHERE deleted_at IS NULL;
`;

// Captions stay in album_photos. Photo uploader and timestamps are not caption provenance.
export function migrateAlbumComments(db){db.exec(albumCommentsDDL)}
