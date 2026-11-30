import test from 'node:test';
import assert from 'node:assert/strict';
import Database from '../src/db/sqlite.mjs';
import {checkSchema, schemaDDL} from '../src/backup/policy.mjs';

test('Schema 24 includes application objects and ignores SQLite statistics', () => {
  const db = new Database(':memory:');
  try {
    db.exec(schemaDDL(24));
    db.exec('ANALYZE');
    assert.equal(checkSchema(db), 24);
    assert.ok(db.prepare("SELECT count(*) AS n FROM sqlite_master WHERE name GLOB 'sqlite_autoindex_*'").get().n > 0);
    const fixtures = [
      'CREATE TABLE sqliteX_extra_table (x)',
      'CREATE VIEW sqliteX_extra_view AS SELECT 1 AS x',
      'CREATE TRIGGER sqliteX_extra_trigger AFTER INSERT ON dataset_meta BEGIN SELECT 1; END',
      'CREATE INDEX sqliteX_extra_index ON dataset_meta(schema_version)',
    ];
    for (const ddl of fixtures) {
      db.exec('SAVEPOINT fixture');
      db.exec(ddl);
      assert.throws(() => checkSchema(db), /UNKNOWN_SCHEMA/, ddl);
      db.exec('ROLLBACK TO fixture; RELEASE fixture');
    }
    assert.equal(checkSchema(db), 24);
  } finally {
    db.close();
  }
});
