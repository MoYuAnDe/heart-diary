export const adminConsoleDDL = `
CREATE TABLE IF NOT EXISTS admin_web_sessions (
  session_id TEXT PRIMARY KEY NOT NULL,
  token_hash TEXT NOT NULL UNIQUE,
  credential_fingerprint TEXT NOT NULL,
  dataset_epoch TEXT NOT NULL,
  auth_generation TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  revoked_at INTEGER
);
CREATE INDEX IF NOT EXISTS admin_web_sessions_expiry ON admin_web_sessions(expires_at);

CREATE TABLE IF NOT EXISTS admin_login_attempts (
  key TEXT PRIMARY KEY NOT NULL,
  count INTEGER NOT NULL,
  until INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS admin_login_attempts_expiry ON admin_login_attempts(until);

CREATE TABLE IF NOT EXISTS admin_device_pairing (
  installation_id TEXT PRIMARY KEY NOT NULL,
  code_hash TEXT,
  dataset_epoch TEXT NOT NULL,
  binding_generation INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  failed_count INTEGER NOT NULL DEFAULT 0,
  consumed_at INTEGER,
  device_model TEXT,
  android_version TEXT,
  app_version TEXT
);

CREATE TABLE IF NOT EXISTS admin_restore_receipts (
  dataset_epoch TEXT NOT NULL,
  operation_id TEXT NOT NULL,
  request_hash TEXT NOT NULL,
  result_json TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  PRIMARY KEY (dataset_epoch, operation_id)
);

CREATE TABLE IF NOT EXISTS admin_audit_events (
  seq INTEGER PRIMARY KEY CHECK (seq > 0),
  event_id TEXT NOT NULL UNIQUE,
  occurred_at INTEGER NOT NULL,
  dataset_epoch TEXT NOT NULL,
  actor TEXT,
  owner TEXT,
  device_id TEXT,
  installation_id TEXT,
  event_type TEXT NOT NULL,
  result TEXT NOT NULL CHECK (result IN ('success','failure')),
  reason_code TEXT,
  request_id TEXT NOT NULL,
  source_ip TEXT,
  user_agent TEXT,
  target_type TEXT,
  target_id TEXT,
  version_id TEXT,
  operation_id TEXT,
  reason TEXT,
  before_json TEXT,
  after_json TEXT
);
CREATE INDEX IF NOT EXISTS admin_audit_by_date ON admin_audit_events(occurred_at DESC, seq DESC);
CREATE INDEX IF NOT EXISTS admin_audit_by_owner ON admin_audit_events(owner, occurred_at DESC, seq DESC);
CREATE INDEX IF NOT EXISTS admin_audit_by_device ON admin_audit_events(device_id, occurred_at DESC, seq DESC);
CREATE INDEX IF NOT EXISTS admin_audit_by_installation ON admin_audit_events(installation_id, occurred_at DESC, seq DESC);
CREATE INDEX IF NOT EXISTS admin_audit_by_type ON admin_audit_events(event_type, occurred_at DESC, seq DESC);
CREATE INDEX IF NOT EXISTS admin_audit_by_target ON admin_audit_events(target_type, target_id, occurred_at DESC, seq DESC);

CREATE TRIGGER IF NOT EXISTS admin_audit_no_update BEFORE UPDATE ON admin_audit_events
BEGIN SELECT RAISE(ABORT, 'ADMIN_AUDIT_APPEND_ONLY'); END;
CREATE TRIGGER IF NOT EXISTS admin_audit_no_delete BEFORE DELETE ON admin_audit_events
BEGIN SELECT RAISE(ABORT, 'ADMIN_AUDIT_APPEND_ONLY'); END;
CREATE TRIGGER IF NOT EXISTS admin_audit_no_replace BEFORE INSERT ON admin_audit_events
WHEN EXISTS (SELECT 1 FROM admin_audit_events WHERE event_id=NEW.event_id OR seq=NEW.seq)
BEGIN SELECT RAISE(ABORT, 'ADMIN_AUDIT_APPEND_ONLY'); END;
`;

export function migrateAdminConsole(db) {
  db.exec(adminConsoleDDL);
}
