import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import Database from '../src/db/sqlite.mjs';
import {openDatabase} from '../src/db/worker.mjs';
import {closure} from '../src/backup/closure.mjs';
import {checkSchema, digests, hash} from '../src/backup/policy.mjs';
import {moduleDeclaration, verifyModuleBundle} from '../src/backup/modules.mjs';
import {copyBusinessDatabase} from '../src/backup/snapshot.mjs';
import {identity, verifyBundle} from '../src/backup/verify.mjs';
import {checkDescriptor} from '../src/restore/descriptor.mjs';
import {prepareRestore} from '../src/restore/prepare.mjs';

const publication = {
  protocolVersion: 1,
  publicationId: 'admin-migration-test',
  parentPublicationId: null,
  dataRootId: 'admin-migration-root',
  datasetEpoch: 'migration-epoch',
  authGeneration: 'migration-auth',
  dbRelativePath: 'roots/admin-migration-root/db/main.sqlite',
  mediaRelativePath: 'roots/admin-migration-root/media',
  schemaVersion: 19,
  rootManifestSha256: 'a'.repeat(64),
};
const nextPublication = {...publication, schemaVersion: 20};
const adminRuntimeTables = [
  'admin_web_sessions', 'admin_login_attempts', 'admin_device_pairing', 'admin_restore_receipts',
];
const diary = JSON.stringify({entries: [{id: 'legacy', date: '2026-11-11', text: 'Synthetic diary', owner_role: 'peng'}]});

function workspace(t) {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'admin-migration-'));
  t.after(() => fs.rmSync(directory, {recursive: true, force: true}));
  return directory;
}

function preserveDiary(db) {
  assert.equal(db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").pluck().get(), diary);
}

test('Schema 20 adds admin tables without changing Schema 19 business data or its recovery point', async t => {
  const directory = workspace(t);
  const recoveryPoint = path.join(directory, 'schema19.sqlite');
  const previous = openDatabase(publication, directory);
  try {
    previous.prepare("UPDATE diary SET payload=? WHERE id='couple-lab'").run(diary);
    previous.prepare("INSERT INTO entity_versions VALUES ('couple-lab','entry','legacy',1,0)").run();
    await previous.backup(recoveryPoint);
  } finally {
    previous.close();
  }

  assert.deepEqual(checkDescriptor(nextPublication), nextPublication);
  for (let open = 0; open < 2; open++) {
    const upgraded = openDatabase(nextPublication, directory);
    try {
      assert.equal(checkSchema(upgraded), 20);
      assert.equal(upgraded.prepare('SELECT schema_version FROM dataset_meta').pluck().get(), 20);
      preserveDiary(upgraded);
      assert.equal(upgraded.prepare("SELECT revision FROM entity_versions WHERE entity_id='legacy'").pluck().get(), 1);
    } finally {
      upgraded.close();
    }
  }
  const preserved = new Database(recoveryPoint, {readonly: true, fileMustExist: true});
  try {
    assert.equal(checkSchema(preserved), 19);
    assert.equal(preserved.prepare('SELECT schema_version FROM dataset_meta').pluck().get(), 19);
    preserveDiary(preserved);
  } finally {
    preserved.close();
  }
});

test('a migration failure before the metadata update rolls back all new DDL', t => {
  const directory = workspace(t);
  const previous = openDatabase(publication, directory);
  try {
    previous.prepare("UPDATE diary SET payload=? WHERE id='couple-lab'").run(diary);
    previous.exec(`CREATE TRIGGER reject_schema_20 BEFORE UPDATE OF schema_version ON dataset_meta
      WHEN NEW.schema_version=20 BEGIN SELECT RAISE(ABORT,'TEST_MIGRATION_ROLLBACK'); END;`);
  } finally {
    previous.close();
  }

  assert.throws(() => openDatabase(nextPublication, directory), /TEST_MIGRATION_ROLLBACK/);
  const unchanged = new Database(path.join(directory, publication.dbRelativePath));
  try {
    assert.equal(unchanged.prepare('SELECT schema_version FROM dataset_meta').pluck().get(), 19);
    assert.equal(unchanged.prepare("SELECT count(*) FROM sqlite_master WHERE name GLOB 'admin_*'").pluck().get(), 0);
    preserveDiary(unchanged);
    unchanged.exec('DROP TRIGGER reject_schema_20');
    assert.equal(checkSchema(unchanged), 19);
  } finally {
    unchanged.close();
  }
  const retried = openDatabase(nextPublication, directory);
  try {
    assert.equal(checkSchema(retried), 20);
    preserveDiary(retried);
  } finally {
    retried.close();
  }
});

function writeManifest(bundle, manifest) {
  const serialized = JSON.stringify(manifest);
  fs.writeFileSync(path.join(bundle, 'manifest.json'), serialized);
  fs.writeFileSync(path.join(bundle, 'COMPLETE'), JSON.stringify({
    backupId: manifest.backupId, manifestSha256: hash(serialized),
  }));
}

test('Schema 20 archive retains immutable audit events and excludes every admin runtime table', t => {
  const directory = workspace(t);
  const bundle = path.join(directory, 'bundle');
  const file = path.join(bundle, 'business.sqlite');
  fs.mkdirSync(bundle);
  const db = openDatabase(nextPublication, directory);
  const eventId = 'synthetic-delete-event';
  let manifest;
  try {
    db.exec(`
      INSERT INTO admin_web_sessions VALUES ('session','session-token-canary','credential-canary','migration-epoch','auth',1,2,NULL);
      INSERT INTO admin_login_attempts VALUES ('login-canary',1,2);
      INSERT INTO admin_device_pairing VALUES ('install','pairing-code-canary','migration-epoch',1,2,0,NULL,NULL,NULL,NULL);
      INSERT INTO admin_restore_receipts VALUES ('migration-epoch','receipt','receipt-hash-canary','{}',1);
    `);
    db.prepare(`INSERT INTO admin_audit_events
      (event_id,occurred_at,dataset_epoch,actor,owner,event_type,result,request_id,target_type,target_id)
      VALUES (?,1,?,'admin','peng','diary.deleted','success','synthetic-request','diary','synthetic-record')`)
      .run(eventId, publication.datasetEpoch);
    assert.throws(() => db.exec("UPDATE admin_audit_events SET result='failure'"), /ADMIN_AUDIT_APPEND_ONLY/);
    assert.throws(() => db.exec('DELETE FROM admin_audit_events'), /ADMIN_AUDIT_APPEND_ONLY/);
    assert.throws(() => db.prepare(`INSERT OR REPLACE INTO admin_audit_events
      (event_id,occurred_at,dataset_epoch,event_type,result,request_id)
      VALUES (?,2,?,'diary.deleted','failure','synthetic-request')`).run(eventId, publication.datasetEpoch),
    /ADMIN_AUDIT_APPEND_ONLY/);

    const summary = digests(db);
    const data = closure(db);
    assert.equal(summary.admin_audit_events.rows, 1);
    assert.ok(adminRuntimeTables.every(table => !Object.hasOwn(summary, table)));
    copyBusinessDatabase(db, file, 20, summary, data);
    manifest = {
      ...moduleDeclaration(20), protocolVersion: 1, status: 'complete', backupId: 'admin-migration-archive',
      source: {rootId: publication.dataRootId, schemaVersion: 20, cutSeq: 0},
      database: {relativePath: 'business.sqlite', ...identity(file)},
      media: [], businessDigests: summary, excluded: data.excluded, rebuildVariants: [],
    };
  } finally {
    db.close();
  }
  writeManifest(bundle, manifest);
  assert.equal(manifest.moduleSchemaVersions['admin-audit'], 1);
  assert.ok(manifest.requiredCapabilities.includes('admin-audit-v1'));
  assert.ok(!moduleDeclaration(19).includedModules.includes('admin-audit'));
  assert.throws(() => verifyModuleBundle({...manifest, includedModules: manifest.includedModules.slice(0, -1)}),
    /UNSUPPORTED_MODULE_BUNDLE/);
  assert.equal(verifyBundle(bundle).ok, true);

  const archive = new Database(file);
  try {
    assert.equal(archive.prepare('SELECT event_id FROM admin_audit_events').pluck().get(), eventId);
    for (const table of adminRuntimeTables) {
      assert.equal(archive.prepare('SELECT count(*) FROM ' + table).pluck().get(), 0, table);
    }
  } finally {
    archive.close();
  }

  if (process.env.ADMIN01_TEST_RESTORE === '1') {
    assert.equal(process.platform, 'linux');
    assert.equal(process.getuid(), 0);
    assert.equal(fs.statfsSync('/runtime').type, 0x01021994);
    const experiments = '/runtime/experiments';
    fs.mkdirSync(experiments, {recursive: true});
    const base = fs.mkdtempSync(experiments + '/admin-migration-');
    t.after(() => fs.rmSync(base, {recursive: true, force: true}));
    fs.mkdirSync(base + '/control');
    fs.mkdirSync(base + '/roots');
    const restored = prepareRestore(base, bundle, null).publication;
    assert.equal(restored.schemaVersion, 20);
    assert.notEqual(restored.datasetEpoch, publication.datasetEpoch);
    const db = new Database(base + '/' + restored.dbRelativePath, {readonly: true, fileMustExist: true});
    try {
      assert.equal(db.prepare('SELECT event_id FROM admin_audit_events').pluck().get(), eventId);
      assert.equal(db.prepare('SELECT dataset_epoch FROM admin_audit_events').pluck().get(), publication.datasetEpoch);
      for (const table of adminRuntimeTables) {
        assert.equal(db.prepare('SELECT count(*) FROM ' + table).pluck().get(), 0, table);
      }
    } finally {
      db.close();
    }
  }

  const tampered = new Database(file);
  try {
    tampered.exec("INSERT INTO admin_login_attempts VALUES ('unapproved-runtime-row',1,2)");
  } finally {
    tampered.close();
  }
  manifest.database = {relativePath: 'business.sqlite', ...identity(file)};
  writeManifest(bundle, manifest);
  assert.throws(() => verifyBundle(bundle), /AUTH_OR_RUNTIME_ROWS/);
});
