import {randomBytes} from 'node:crypto';

const indexable = `NEW.recipient_role <> NEW.actor_role AND NEW.read_at IS NULL
 AND EXISTS (SELECT 1 FROM message_stream_heads WHERE recipient_role = NEW.recipient_role)`;
const indexRevision = `
 UPDATE message_stream_heads SET sequence = sequence + 1 WHERE recipient_role = NEW.recipient_role;
 INSERT INTO message_stream_entries(notification_id, recipient_role, sequence)
 SELECT NEW.id, recipient_role, sequence FROM message_stream_heads WHERE recipient_role = NEW.recipient_role
 ON CONFLICT(notification_id) DO UPDATE SET recipient_role = excluded.recipient_role, sequence = excluded.sequence;
`;

// The business notification row owns the revision and unread state. At most one
// delivery index row exists per notification, and it follows business deletion.
// Empty heads in a backup image also keep imports from indexing old history.
export const messageDeliveryDDL = `
CREATE TABLE IF NOT EXISTS message_stream_heads (
 recipient_role TEXT PRIMARY KEY CHECK(recipient_role IN ('peng','ping')),
 stream_id TEXT NOT NULL UNIQUE,
 sequence INTEGER NOT NULL CHECK(sequence BETWEEN 0 AND 9007199254740991)
);
CREATE TABLE IF NOT EXISTS message_stream_entries (
 notification_id TEXT PRIMARY KEY REFERENCES notifications(id) ON DELETE CASCADE,
 recipient_role TEXT NOT NULL REFERENCES message_stream_heads(recipient_role) ON DELETE CASCADE,
 sequence INTEGER NOT NULL,
 UNIQUE(recipient_role, sequence)
);
CREATE TRIGGER IF NOT EXISTS message_stream_insert AFTER INSERT ON notifications
 WHEN ${indexable} BEGIN ${indexRevision} END;
CREATE TRIGGER IF NOT EXISTS message_stream_revision AFTER UPDATE OF revision ON notifications
 WHEN NEW.revision > OLD.revision AND ${indexable} BEGIN ${indexRevision} END;
`;

export function migrateMessageDelivery(db) {
 db.exec(messageDeliveryDDL);
 const seed = db.prepare('INSERT OR IGNORE INTO message_stream_heads VALUES (?,?,0)');
 for (const role of ['peng','ping']) seed.run(role, randomBytes(16).toString('hex'));
}
