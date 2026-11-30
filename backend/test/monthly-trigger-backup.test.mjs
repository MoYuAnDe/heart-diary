import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import Database from '../../tools/runtime/database.mjs';
import {digests, checkSchema} from '../src/backup/policy.mjs';
import {identity, verifyBundle} from '../src/backup/verify.mjs';
import {monthlyEntry} from './support/monthly-fixture.mjs';
import {seedEmptyProducer, savedResultFixture, sourceRef, monthlyRows, triggerRows, canonicalTriggers, legacyTriggers, asUser, inlineAsUser, modulePath, evidence, uid, sha} from './support/monthly-trigger-backup.mjs';

// Run as supervisor 0:10003 in a new runtime/publication/vault. The runtime
// must also be mounted read-only at /source. No fixture media is needed.
test('small schema14 snapshot exports valid saved proposals, cards, deleted months and suppressions through the real worker', async () => {
  const publication = seedEmptyProducer();
  const {startBusiness} = await import('./support/business-lab.mjs');
  const {command, put} = await import('./support/entry-v2.mjs');
  let lab = await startBusiness({managed: true});
  try {
    let peng = await lab.login('peng');
    const get = async path => {
      const response = await lab.request('GET', path, undefined, peng);
      assert.equal(response.status, 200, JSON.stringify(response.data));
      return response.data;
    };
    const entries = [];
    for (const month of ['2026-09', '2026-08', '2026-07']) {
      const id = uid('trigger-source');
      const response = await put(lab, peng, command(peng, {
        entryId: id, date: month + '-09', text: monthlyEntry.text, why: monthlyEntry.why, favorite: false, memorial: false,
      }));
      assert.equal(response.status, 200, JSON.stringify(response.data));
      const source = (await get('/api/v2/monthly-memories/sources?month=' + month)).items.find(item => item.id === id);
      assert.ok(source);
      entries.push(source);
    }
    const deleted = [];
    for (const [index, type] of [[1, 'deleteEvent'], [2, 'deleteMonth']]) {
      const source = entries[index], month = source.date.slice(0, 7), path = '/api/v2/monthly-memories/' + month;
      const event = {id: uid('deleted-card'), dateStart: source.date, dateEnd: null, datePrecision: 'day',
        title: '合成待删除卡片', body: '删除后正文不得复活。', sourceRefs: [sourceRef(source)]};
      const created = await lab.request('PUT', path, lab.command(peng, {type: 'upsertEvent', event}), peng);
      assert.equal(created.status, 200, JSON.stringify(created.data));
      const response = await lab.request('PUT', path, lab.command(peng,
        {type, ...(type === 'deleteEvent' ? {eventId: event.id} : {})}, created.data.result.revision), peng);
      assert.equal(response.status, 200, JSON.stringify(response.data));
      deleted.push({month, eventId: event.id, sourceId: source.id, type});
    }
    const saved = savedResultFixture(entries[0]);
    const fixtureFile = '/runtime/roots/results/' + uid('monthly-trigger-v57') + '.json';
    fs.mkdirSync('/runtime/roots/results', {recursive: true});
    fs.writeFileSync(fixtureFile, JSON.stringify(saved.fixture), {flag: 'wx', mode: 0o640});
    await lab.stop();
    const imported = inlineAsUser(10001, 20000, `
      import fs from 'node:fs';
      import Database from 'file:///lab/tools/runtime/database.mjs';
      import {importMonthlyMemories} from 'file:///lab/backend/src/import/monthly-memories.mjs';
      const db = new Database(${JSON.stringify('/runtime/' + publication.dbRelativePath)});
      try {
        const fixture = JSON.parse(fs.readFileSync(${JSON.stringify(fixtureFile)}));
        console.log(JSON.stringify({first: importMonthlyMemories(db, fixture), repeat: importMonthlyMemories(db, fixture)}));
      } finally { db.close(); }
    `);
    assert.equal(imported.first.imported, 6);
    assert.equal(imported.repeat.imported, 0);
    lab = await startBusiness({managed: true});
    peng = await lab.login('peng');
    const detail = await get('/api/v2/monthly-memories?month=' + saved.month);
    assert.equal(detail.events.length, 1);
    assert.equal(detail.pendingSuggestions.length, 2);
    assert.equal(detail.events[0].body, saved.fixture.monthlyMemoryEvents[0].body);
    const expected = {
      oldEpoch: publication.datasetEpoch, sourceRoot: publication.dataRootId,
      ...saved, deleted, monthly: detail, list: await get('/api/v2/monthly-memories'),
      entries: await get('/api/v2/entries'), deletedDetails: {},
    };
    for (const record of deleted) {
      expected.deletedDetails[record.month] = await get('/api/v2/monthly-memories?month=' + record.month);
      assert.equal(expected.deletedDetails[record.month].events.length, 0);
      if (record.type === 'deleteMonth') assert.equal(expected.deletedDetails[record.month].status, 'deleted');
    }
    const db = new Database('/runtime/' + publication.dbRelativePath, {readonly: true});
    try {
      assert.equal(checkSchema(db), 14);
      expected.rawMonthly = monthlyRows(db);
      expected.businessDigests = digests(db);
      expected.triggers = triggerRows(db);
      assert.deepEqual(expected.triggers, canonicalTriggers());
      assert.equal(expected.triggers.length, 11);
      assert.equal(db.prepare('SELECT count(*) n FROM media_assets').get().n, 0);
      assert.equal(db.prepare('SELECT count(*) n FROM monthly_memory_suppressions').get().n, 3);
    } finally { db.close(); }
    const backupId = uid('monthly-trigger-backup'), configFile = '/publication/' + backupId + '.json';
    fs.writeFileSync(configFile, JSON.stringify({backupId, sourceRoot: '/source', publication}), {flag: 'wx', mode: 0o644});
    const gateFile = '/publication/backup-gate.json';
    fs.writeFileSync(gateFile, JSON.stringify({id: uid('gate'), publicationId: publication.publicationId,
      dataRootId: publication.dataRootId, state: 'BACKUP'}), {flag: 'wx', mode: 0o640});
    fs.chownSync(gateFile, 0, 20000);
    let report;
    try { report = asUser(10002, 10003, modulePath('../../src/backup/worker.mjs'), [configFile], 60000); }
    finally { fs.unlinkSync(gateFile); }
    assert.equal(report.ok, true);
    assert.equal(report.sourceWriteDenied, true);
    assert.equal(report.sourceUnchanged, true);
    const verified = verifyBundle(report.bundle);
    assert.equal(verified.manifest.formatVersion, 2);
    assert.equal(verified.manifest.source.schemaVersion, 14);
    assert.equal(verified.manifest.includedModules.length, 15);
    assert.equal(verified.manifest.moduleSchemaVersions['monthly-memories'], 1);
    assert.deepEqual(verified.manifest.businessDigests, expected.businessDigests);
    assert.deepEqual(verified.assets, []);
    const backupDb = new Database(report.bundle + '/business.sqlite', {readonly: true});
    try {
      assert.deepEqual(monthlyRows(backupDb), expected.rawMonthly);
      assert.deepEqual(triggerRows(backupDb), expected.triggers);
      for (const table of ['credentials', 'devices', 'device_sessions', 'operation_receipts', 'monthly_memory_control']) {
        assert.equal(backupDb.prepare('SELECT count(*) n FROM ' + table).get().n, 0, table);
      }
    } finally { backupDb.close(); }
    // Export only the verified portable bundle and expected synthetic business
    // data. The consumer receives no source database, publication or credentials.
    const directory = fs.mkdtempSync('/runtime/roots/results/monthly-trigger-export-');
    fs.cpSync(report.bundle, directory + '/bundle', {recursive: true, errorOnExist: true});
    // Preserve the genuine new snapshot, and make a second, explicit
    // compatibility fixture using ONLY the exact frozen 1020 trigger SQL.
    // Business rows, including pending/ignored/deleted state, stay byte-exact.
    const legacyBundle = directory + '/bundle-legacy-v14';
    fs.cpSync(report.bundle, legacyBundle, {recursive: true, errorOnExist: true});
    expected.legacyTriggers = legacyTriggers();
    assert.equal(expected.legacyTriggers.length, 11);
    assert.deepEqual(expected.legacyTriggers.map(trigger => trigger.name), expected.triggers.map(trigger => trigger.name));
    assert.notDeepEqual(expected.legacyTriggers, expected.triggers, 'legacy input must exercise an actual trigger upgrade');
    const legacyDb = new Database(legacyBundle + '/business.sqlite');
    let legacyDigests;
    try {
      legacyDb.transaction(() => {
        for (const trigger of expected.triggers) {
          assert.match(trigger.name, /^monthly_[a-z_]+$/);
          legacyDb.exec('DROP TRIGGER "' + trigger.name + '"');
        }
        for (const trigger of expected.legacyTriggers) legacyDb.exec(trigger.sql);
      })();
      assert.equal(checkSchema(legacyDb), 14, 'exact frozen 1020 shape must remain an approved schema14 input');
      assert.deepEqual(triggerRows(legacyDb), expected.legacyTriggers);
      assert.deepEqual(monthlyRows(legacyDb), expected.rawMonthly);
      legacyDigests = digests(legacyDb);
      assert.deepEqual(legacyDigests, expected.businessDigests);
    } finally { legacyDb.close(); }
    const legacyManifest = JSON.parse(fs.readFileSync(legacyBundle + '/manifest.json'));
    legacyManifest.backupId += '-legacy-v14';
    legacyManifest.database = {relativePath: 'business.sqlite', ...identity(legacyBundle + '/business.sqlite')};
    legacyManifest.businessDigests = legacyDigests;
    fs.writeFileSync(legacyBundle + '/manifest.json', JSON.stringify(legacyManifest));
    fs.writeFileSync(legacyBundle + '/COMPLETE', JSON.stringify({backupId: legacyManifest.backupId,
      manifestSha256: sha(fs.readFileSync(legacyBundle + '/manifest.json'))}));
    const legacyVerified = verifyBundle(legacyBundle);
    assert.equal(legacyVerified.manifest.source.schemaVersion, 14);
    assert.equal(legacyVerified.manifest.formatVersion, 2);
    assert.equal(legacyVerified.manifest.includedModules.length, 15);
    assert.deepEqual(legacyVerified.manifest.businessDigests, verified.manifest.businessDigests);
    expected.originalTriggerSqlSha256 = sha(JSON.stringify(expected.legacyTriggers));
    expected.upgradedTriggerSqlSha256 = sha(JSON.stringify(expected.triggers));
    assert.notEqual(expected.originalTriggerSqlSha256, expected.upgradedTriggerSqlSha256);
    fs.writeFileSync(directory + '/expected.json', JSON.stringify(expected), {flag: 'wx'});
    evidence('monthly-trigger-backup-worker', report);
    evidence('monthly-trigger-backup-producer', {
      passed: true, exportDirectory: directory, bundle: report.bundle,
      manifestSha256: sha(fs.readFileSync(report.bundle + '/manifest.json')),
      fixture: 'existing monthlyFixture, real V57 import, real HTTP entry/card/deletion commands',
      importedRows: imported.first.imported, replayImportedRows: imported.repeat.imported,
      sourceReadOnly: report.sourceWriteDenied, sourceUnchanged: report.sourceUnchanged,
      schemaVersion: 14, formatVersion: 2, moduleCount: 15, mediaCount: 0,
      monthlyTableRows: Object.fromEntries(Object.entries(expected.rawMonthly).map(([table, rows]) => [table, rows.length])),
      actualTriggerNames: expected.triggers.map(trigger => trigger.name),
      genuineNewSnapshotVerified: true, exactLegacySchema14BundleVerified: true,
      legacyCompatibilityVariant: 'bundle-legacy-v14', legacyBusinessRowsUntouched: true,
      legacyManifestSha256: sha(fs.readFileSync(legacyBundle + '/manifest.json')),
      originalTriggerSqlSha256: expected.originalTriggerSqlSha256,
      upgradedTriggerSqlSha256: expected.upgradedTriggerSqlSha256,
      fiveMonthlyTablesExact: true, independentConsumerRequired: true,
    });
  } finally { await lab.stop(); }
});
