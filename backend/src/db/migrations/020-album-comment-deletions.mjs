export const albumCommentDeletionsDDL = `
CREATE TABLE IF NOT EXISTS album_comment_delete_history(
 history_id TEXT PRIMARY KEY NOT NULL,
 comment_id TEXT NOT NULL UNIQUE REFERENCES album_comments(id),
 from_revision INTEGER NOT NULL CHECK(from_revision>=1),
 content TEXT NOT NULL CHECK(length(content) BETWEEN 1 AND 200),
 updated_at INTEGER NOT NULL CHECK(updated_at>=0),
 deleted_at INTEGER NOT NULL CHECK(deleted_at>=updated_at),
 operation_id TEXT NOT NULL
);
`;

// Older deletes did not retain text. Only future, committed commands add a before-image.
export function migrateAlbumCommentDeletions(db){db.exec(albumCommentDeletionsDDL)}
