export const privateDraftsDDL=`
CREATE TABLE IF NOT EXISTS private_draft_revisions (
  owner_role TEXT NOT NULL CHECK (owner_role IN ('peng','ping')),
  kind TEXT NOT NULL,
  draft_id TEXT NOT NULL,
  mutation_id TEXT NOT NULL,
  parent_mutation_id TEXT,
  source_id TEXT NOT NULL,
  edited_at INTEGER,
  target_id TEXT,
  state TEXT NOT NULL CHECK (state IN ('active','complete','deleted')),
  content_json TEXT,
  attachments_json TEXT NOT NULL,
  request_hash TEXT NOT NULL,
  seq INTEGER NOT NULL CHECK (seq > 0),
  operation_id TEXT,
  submission_json TEXT,
  PRIMARY KEY (owner_role,kind,draft_id,mutation_id),
  UNIQUE (owner_role,seq),
  CHECK (parent_mutation_id IS NULL OR parent_mutation_id != mutation_id),
  CHECK ((state='active')=(content_json IS NOT NULL)),
  CHECK ((state='complete')=(operation_id IS NOT NULL)),
  CHECK ((state='complete')=(submission_json IS NOT NULL))
);
CREATE TABLE IF NOT EXISTS private_draft_heads (
  owner_role TEXT NOT NULL,
  kind TEXT NOT NULL,
  draft_id TEXT NOT NULL,
  mutation_id TEXT NOT NULL,
  seq INTEGER NOT NULL,
  PRIMARY KEY (kind,draft_id),
  UNIQUE (owner_role,seq),
  FOREIGN KEY (owner_role,kind,draft_id,mutation_id)
    REFERENCES private_draft_revisions (owner_role,kind,draft_id,mutation_id),
  FOREIGN KEY (owner_role,seq) REFERENCES private_draft_revisions (owner_role,seq)
);
CREATE TABLE IF NOT EXISTS private_draft_files (
  owner_role TEXT NOT NULL CHECK (owner_role IN ('peng','ping')),
  sha256 TEXT NOT NULL,
  bytes INTEGER NOT NULL CHECK (bytes BETWEEN 1 AND 33554432),
  content BLOB NOT NULL CHECK (typeof(content)='blob' AND length(content)=bytes),
  PRIMARY KEY (owner_role,sha256)
);
`;

export function migratePrivateDrafts(db){db.exec(privateDraftsDDL)}
