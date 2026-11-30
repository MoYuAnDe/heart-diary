import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import Database from '../../tools/runtime/database.mjs';
import {RecoveryManager} from '../src/restore/manager.mjs';
import {digests, checkSchema} from '../src/backup/policy.mjs';
import {identity, verifyBundle} from '../src/backup/verify.mjs';
import {monthlyRows, triggerRows, canonicalTriggers, legacyTriggers, inlineAsUser, evidence, uid, sha} from './support/monthly-trigger-backup.mjs';

// Run node --test --test-isolation=none under flock on
// /runtime/control/restore.lock, with a new /runtime and /vault and ONLY the
// producer export mounted read-only at /input. No /source mount.
test('independent old schema14 bundle restore upgrades actual triggers and keeps pending bodies through favorite and no-op writes', async () => {
  for (const file of ['/source', '/publication', '/fixtures', '/runtime/control/current.json', '/runtime/roots/business-b']) {
    assert.equal(fs.existsSync(file), false, file);
  }
  if (fs.existsSync('/runtime/roots')) assert.deepEqual(fs.readdirSync('/runtime/roots'), [], 'independent empty runtime required');
  const mounts = fs.readFileSync('/proc/self/mountinfo', 'utf8').split('\n').filter(Boolean).map(line => line.split(' '));
  assert.ok(mounts.some(fields => fields[4] === '/input' && fields[5].split(',').includes('ro')), 'bundle input must be mounted read-only');
  assert.equal(mounts.some(fields => fields[4] === '/source' || fields[4] === '/publication' || fields[4] === '/fixtures'), false);
  const expected = JSON.parse(fs.readFileSync('/input/expected.json'));
  const legacyBundle = '/input/bundle-legacy-v14';
  const currentVerified = verifyBundle('/input/bundle'), legacyVerified = verifyBundle(legacyBundle);
  const originalDatabaseIdentity = identity(legacyBundle + '/business.sqlite');
  for (const verified of [currentVerified, legacyVerified]) {
    assert.equal(verified.manifest.source.schemaVersion, 14);
    assert.equal(verified.manifest.formatVersion, 2);
    assert.equal(verified.manifest.includedModules.length, 15);
    assert.deepEqual(verified.manifest.businessDigests, expected.businessDigests);
  }
  const inputDb = new Database(legacyBundle + '/business.sqlite', {readonly: true});
  let originalTriggers;
  try {
    assert.equal(checkSchema(inputDb), 14);
    assert.deepEqual(monthlyRows(inputDb), expected.rawMonthly);
    originalTriggers = triggerRows(inputDb);
    assert.deepEqual(originalTriggers, legacyTriggers());
    assert.deepEqual(originalTriggers, expected.legacyTriggers);
    assert.notDeepEqual(originalTriggers, canonicalTriggers());
    assert.equal(sha(JSON.stringify(originalTriggers)), expected.originalTriggerSqlSha256);
  } finally { inputDb.close(); }
  const manager = new RecoveryManager('/runtime'), sessions = {};
  let publication;
  const request = async (method, route, body, role = 'peng') => {
    const response = await fetch(manager.status.baseUrl + route, {method,
      headers: {...(body === undefined ? {} : {'content-type': 'application/json'}),
        ...(sessions[role] ? {authorization: 'Bearer ' + sessions[role].token} : {})},
      ...(body === undefined ? {} : {body: JSON.stringify(body)})});
    return {status: response.status, data: await response.json()};
  };
  const get = async (route, role = 'peng') => {
    const response = await request('GET', route, undefined, role);
    assert.equal(response.status, 200, JSON.stringify(response.data));
    return response.data;
  };
  const envelope = (role, payload, revision, apiVersion) => ({
    ...(apiVersion ? {apiVersion} : {}), operationId: uid('restore-op'), deviceId: sessions[role].deviceId,
    datasetEpoch: sessions[role].datasetEpoch, expectedRevision: revision, payload,
  });
  const detailRoute = '/api/v2/monthly-memories?month=' + expected.month;
  const monthlyRoute = '/api/v2/monthly-memories/' + expected.month;
  const readDb = callback => {
    const db = new Database('/runtime/' + publication.dbRelativePath, {readonly: true});
    try { return callback(db); } finally { db.close(); }
  };
  try {
    await manager.start();
    const ready = await manager.initialize({bundle: legacyBundle});
    publication = ready.publication;
    assert.equal(publication.schemaVersion, 14);
    assert.notEqual(publication.datasetEpoch, expected.oldEpoch);
    assert.notEqual(publication.dataRootId, expected.sourceRoot);
    const passwords = JSON.parse(fs.readFileSync('/runtime/secrets/' + publication.publicationId + '.json'));
    for (const role of ['peng', 'ping', 'admin']) {
      const response = await request('POST', '/api/v1/login', {role, password: passwords[role]}, role);
      assert.equal(response.status, 200);
      sessions[role] = response.data;
    }
    assert.equal((await request('GET', detailRoute, undefined, 'anonymous')).status, 401);
    assert.deepEqual(await get('/api/v2/monthly-memories'), expected.list);
    assert.deepEqual(await get('/api/v2/entries'), expected.entries);
    assert.deepEqual(await get(detailRoute), expected.monthly);
    const actualTriggers = readDb(db => {
      assert.equal(checkSchema(db), 14);
      assert.deepEqual(digests(db), expected.businessDigests);
      assert.deepEqual(monthlyRows(db), expected.rawMonthly);
      assert.deepEqual(db.prepare('SELECT * FROM monthly_memory_control').all(), [{id: 'sources', epoch: 0}]);
      assert.equal(db.prepare('SELECT count(*) n FROM operation_receipts').get().n, 0);
      const triggers = triggerRows(db);
      assert.deepEqual(triggers, canonicalTriggers());
      assert.deepEqual(triggers, expected.triggers);
      assert.notDeepEqual(triggers, originalTriggers);
      assert.equal(sha(JSON.stringify(triggers)), expected.upgradedTriggerSqlSha256);
      return triggers;
    });
    evidence('monthly-trigger-restored-triggers', {schemaVersion: 14, dataRootId: publication.dataRootId,
      inputBundle: legacyBundle, originalTriggerSqlSha256: expected.originalTriggerSqlSha256,
      upgradedTriggerSqlSha256: expected.upgradedTriggerSqlSha256, originalTriggers, triggers: actualTriggers});
    for (const role of ['peng', 'ping', 'admin']) {
      const projection = await get(detailRoute, role);
      assert.deepEqual(projection, expected.monthly);
      assert.equal(JSON.stringify(projection).includes('source_json'), false);
      assert.equal(JSON.stringify(projection).includes('unknownAuthor'), false);
    }
    const rejectCommand = async (role, command, status, code) => {
      const response = await request('PUT', monthlyRoute, command, role);
      assert.equal(response.status, status, JSON.stringify(response.data));
      assert.equal(response.data.code, code);
    };
    await rejectCommand('admin', envelope('admin', {type: 'editSummary', summary: 'forbidden'}, expected.monthly.revision), 403, 'FORBIDDEN');
    const review = await request('POST', '/api/v2/monthly-memories/review', {
      month: expected.month, eventId: expected.eventId, expectedRevision: expected.monthly.revision, confirm: true,
    }, 'admin');
    assert.equal(review.status, 403);
    await rejectCommand('peng', {...envelope('peng', {type: 'editSummary', summary: 'wrong device'}, expected.monthly.revision), deviceId: 'wrong-device'}, 403, 'DEVICE_MISMATCH');
    await rejectCommand('peng', {...envelope('peng', {type: 'editSummary', summary: 'old epoch'}, expected.monthly.revision), datasetEpoch: expected.oldEpoch}, 409, 'DATASET_CHANGED');
    const before = readDb(monthlyRows), favorites = [];
    let entryRevision = 1;
    for (const [role, favorite] of [['peng', true], ['ping', false]]) {
      const entry = await get('/api/v2/entries/' + expected.sourceId);
      assert.ok(entry);
      assert.equal(entry.revision, entryRevision);
      const command = envelope(role, {entryId: entry.id, favorite, expectedOrderRevision: entry.orderRevision}, entryRevision, 2);
      const response = await request('PATCH', '/api/v2/entries/' + entry.id + '/favorite', command, role);
      assert.equal(response.status, 200, JSON.stringify(response.data));
      entryRevision = response.data.result.revision;
      assert.equal((await get('/api/v2/entries/' + entry.id)).favorite, favorite);
      // Inspect immediately before monthly GET can reconcile anything. Both the
      // trigger result and the public pending/card/summary projection must agree.
      assert.deepEqual(readDb(monthlyRows), before);
      assert.deepEqual(await get(detailRoute), expected.monthly);
      assert.deepEqual(readDb(monthlyRows), before);
      favorites.push({role, favorite, revision: entryRevision, pendingCount: expected.monthly.pendingSuggestions.length});
    }
    const entry = await get('/api/v2/entries/' + expected.sourceId);
    const payload = {entryId: entry.id, ...Object.fromEntries(['date', 'time', 'text', 'why', 'mood', 'moodOptionId', 'stickerId', 'favorite', 'memorial', 'photos'].map(key => [key, entry[key]])), expectedOrderRevision: entry.orderRevision};
    const noop = await request('PUT', '/api/v2/entries/' + entry.id, envelope('peng', payload, entryRevision, 2));
    assert.equal(noop.status, 200, JSON.stringify(noop.data));
    assert.deepEqual(readDb(monthlyRows), before);
    assert.deepEqual(await get(detailRoute), expected.monthly);
    assert.deepEqual(readDb(monthlyRows), before);
    // Both same-batch suggestions remain processable after restoring and after
    // all incidental writes. Adopt the card, then explicitly dismiss the summary.
    let detail = await get(detailRoute);
    const adopted = await request('PUT', monthlyRoute, envelope('ping', {type: 'acceptSuggestion', suggestionId: expected.eventSuggestionId}, detail.revision), 'ping');
    assert.equal(adopted.status, 200, JSON.stringify(adopted.data));
    detail = await get(detailRoute);
    assert.equal(detail.events.find(event => event.id === expected.eventId).body, expected.proposedEvent.body);
    assert.equal(detail.pendingSuggestions.length, 1);
    assert.equal(detail.pendingSuggestions[0].id, expected.summarySuggestionId);
    assert.equal(detail.pendingSuggestions[0].baseRevision, detail.revision);
    assert.equal(detail.pendingSuggestions[0].summary, expected.monthly.pendingSuggestions.find(suggestion => suggestion.id === expected.summarySuggestionId).summary);
    const dismissed = await request('PUT', monthlyRoute, envelope('peng', {type: 'dismissSuggestion', suggestionId: expected.summarySuggestionId}, detail.revision));
    assert.equal(dismissed.status, 200, JSON.stringify(dismissed.data));
    detail = await get(detailRoute);
    assert.deepEqual(detail.pendingSuggestions, []);
    readDb(db => {
      assert.deepEqual(db.prepare('SELECT status,payload FROM monthly_memory_suggestions WHERE id=?').get(expected.eventSuggestionId), {status: 'adopted', payload: '{}'});
      assert.deepEqual(db.prepare('SELECT status,payload FROM monthly_memory_suggestions WHERE id=?').get(expected.summarySuggestionId), {status: 'ignored', payload: '{}'});
      assert.deepEqual(db.prepare('SELECT * FROM monthly_memory_suppressions ORDER BY id').all(), expected.rawMonthly.monthly_memory_suppressions);
      for (const record of expected.deleted) {
        const event = db.prepare('SELECT status,title,body,review_payload FROM monthly_memory_events WHERE id=?').get(record.eventId);
        assert.deepEqual(event, {status: 'deleted', title: '', body: '', review_payload: '{}'});
      }
    });
    for (const record of expected.deleted) assert.deepEqual(await get('/api/v2/monthly-memories?month=' + record.month), expected.deletedDetails[record.month]);
    const deletedMonth = expected.deleted.find(record => record.type === 'deleteMonth');
    const blocked = await request('PUT', '/api/v2/monthly-memories/' + deletedMonth.month,
      envelope('peng', {type: 'editSummary', summary: 'must not resurrect'}, expected.deletedDetails[deletedMonth.month].revision));
    assert.equal(blocked.status, 409);
    assert.equal(blocked.data.code, 'MONTH_DELETED');
    const permissions = inlineAsUser(10001, 20000, `
      import fs from 'node:fs';
      const probes = [
        () => fs.accessSync(${JSON.stringify(legacyBundle + '/business.sqlite')}, fs.constants.W_OK),
        () => fs.readFileSync(${JSON.stringify('/runtime/secrets/' + publication.publicationId + '.json')})
      ];
      const errors = probes.map(probe => { try { probe(); return 'GRANTED'; } catch (error) { return error.code; } });
      console.log(JSON.stringify({uid: process.getuid(), errors}));
    `);
    assert.equal(permissions.uid, 10001);
    assert.ok(['EACCES', 'EROFS'].includes(permissions.errors[0]));
    assert.equal(permissions.errors[1], 'EACCES');
    assert.deepEqual(readDb(triggerRows), actualTriggers);
    assert.deepEqual(identity(legacyBundle + '/business.sqlite'), originalDatabaseIdentity);
    assert.deepEqual(verifyBundle(legacyBundle).manifest, legacyVerified.manifest);
    evidence('monthly-trigger-backup-only', {
      passed: true, sourceMounted: false, publicationMounted: false, fixturesMounted: false,
      independentEmptyRoot: true, sourceRootReused: false, newEpoch: true, freshCredentials: true,
      schemaVersion: 14, formatVersion: 2, moduleCount: 15, mediaCount: 0,
      fiveMonthlyTablesExactBeforeWrites: true, allBusinessDigestsExactBeforeWrites: true,
      actualTriggersMatchCanonical: true, triggerNames: actualTriggers.map(trigger => trigger.name),
      genuineNewSnapshotVerified: true, exactLegacySchema14BundleVerified: true,
      restoredInput: 'bundle-legacy-v14', legacyTriggersUpgradedInRealRestore: true,
      legacyInputPreserved: true,
      originalTriggerSqlSha256: sha(JSON.stringify(originalTriggers)),
      upgradedTriggerSqlSha256: sha(JSON.stringify(actualTriggers)),
      triggerSha256: sha(JSON.stringify(actualTriggers)), favoriteWrites: favorites,
      noopWriteRevision: noop.data.result.revision,
      pendingBodiesExactAfterFavoriteAndNoop: true, sourceCardAndSummaryUnchanged: true,
      sameBatchSuggestionAcceptedThenDismissed: true, deletedBodiesRemainPurged: true,
      suppressionsExact: true, deletedMonthStillBlocked: true,
      roleAndDeviceAndEpochFences: true, inputWriteDenied: true, bootstrapSecretDenied: true,
    });
  } finally { await manager.stop(); }
});
