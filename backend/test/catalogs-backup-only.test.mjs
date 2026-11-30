import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import Database from '../../tools/runtime/database.mjs';
import {RecoveryManager} from '../src/restore/manager.mjs';
import {checkSchema, digests} from '../src/backup/policy.mjs';
import {identity, verifyBundle} from '../src/backup/verify.mjs';
import {catalogRows, monthlyRows, readCatalogImage, inlineAsUser, uid, evidence} from './support/catalogs-backup.mjs';

// Run under flock /runtime/control/restore.lock, supervisor 0:10003, fresh
// /runtime+/vault and only the producer's portable directory mounted ro /input.
test('independent schema15 bundle restores catalog metadata and all disabled historical images through real HTTP', async () => {
  for (const path of ['/source', '/publication', '/fixtures', '/runtime/control/current.json', '/runtime/roots/business-b']) {
    assert.equal(fs.existsSync(path), false, path);
  }
  if (fs.existsSync('/runtime/roots')) assert.deepEqual(fs.readdirSync('/runtime/roots'), []);
  const mounts = fs.readFileSync('/proc/self/mountinfo', 'utf8').split('\n').filter(Boolean).map(line => line.split(' '));
  assert.ok(mounts.some(fields => fields[4] === '/input' && fields[5].split(',').includes('ro')));
  assert.equal(mounts.some(fields => ['/source', '/publication', '/fixtures'].includes(fields[4])), false);
  const expected = JSON.parse(fs.readFileSync('/input/expected.json')), bundle = '/input/bundle';
  const verified = verifyBundle(bundle), inputIdentity = identity(bundle + '/business.sqlite');
  assert.equal(verified.manifest.source.schemaVersion, 15);
  assert.equal(verified.manifest.formatVersion, 2);
  assert.equal(verified.manifest.includedModules.length, 15);
  assert.equal(verified.manifest.moduleSchemaVersions['entry-moods'], 2);
  assert.equal(verified.manifest.moduleSchemaVersions.stickers, 2);
  assert.ok(verified.manifest.requiredCapabilities.includes('admin-catalogs-v1'));
  assert.deepEqual(verified.manifest.businessDigests, expected.businessDigests);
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
  const envelope = (payload, revision, role = 'peng', apiVersion) => ({
    ...(apiVersion ? {apiVersion} : {}), operationId: uid('catalog-restore-op'), deviceId: sessions[role].deviceId,
    datasetEpoch: sessions[role].datasetEpoch, expectedRevision: revision, payload,
  });
  const readDb = callback => {
    const db = new Database('/runtime/' + publication.dbRelativePath, {readonly: true});
    try { return callback(db); } finally { db.close(); }
  };
  try {
    await manager.start();
    publication = (await manager.initialize({bundle})).publication;
    assert.equal(publication.schemaVersion, 15);
    assert.notEqual(publication.datasetEpoch, expected.oldEpoch);
    assert.notEqual(publication.dataRootId, expected.sourceRoot);
    const passwords = JSON.parse(fs.readFileSync('/runtime/secrets/' + publication.publicationId + '.json'));
    for (const role of ['peng', 'ping', 'admin']) {
      const login = await request('POST', '/api/v1/login', {role, password: passwords[role]}, role);
      assert.equal(login.status, 200, JSON.stringify(login.data));
      sessions[role] = login.data;
    }
    for (const [route, response] of Object.entries(expected.responses)) {
      assert.deepEqual(await get(route, route.includes('/admin/') ? 'admin' : 'peng'), response, route);
    }
    readDb(db => {
      assert.equal(checkSchema(db), 15);
      assert.deepEqual(digests(db), expected.businessDigests);
      assert.deepEqual(catalogRows(db), expected.rawCatalogs);
      assert.deepEqual(monthlyRows(db), expected.rawMonthly);
      assert.equal(db.prepare('SELECT count(*) n FROM operation_receipts').get().n, 0);
      assert.equal(db.prepare('SELECT count(*) n FROM media_assets').get().n, 3);
    });
    assert.equal((await request('GET', '/api/v2/catalogs', undefined, 'anonymous')).status, 401);
    for (const role of ['peng', 'ping']) {
      assert.equal((await request('GET', '/api/v2/admin/catalogs', undefined, role)).status, 403);
      assert.equal((await request('POST', '/api/v2/admin/sticker-uploads', {}, role)).status, 403);
    }
    const catalogs = await get('/api/v2/catalogs');
    const moodOrder = catalogs.moods.map(item => item.id), stickerOrder = catalogs.stickers.map(item => item.id);
    assert.deepEqual(moodOrder, expected.responses['/api/v2/catalogs'].moods.map(item => item.id));
    assert.deepEqual(stickerOrder, expected.images.map(image => image.id).slice(1, 2).concat(expected.images[2].id, expected.images[0].id));
    for (const id of expected.moods) assert.equal(catalogs.moods.find(item => item.id === id).enabled, 0);
    for (const image of expected.images.slice(0, 2)) assert.equal(catalogs.stickers.find(item => item.id === image.id).enabled, 0);
    assert.equal(catalogs.stickers.find(item => item.id === expected.images[2].id).enabled, 1);
    const media = [];
    for (const role of ['peng', 'ping']) for (const image of expected.images) for (const variant of ['original', 'preview', 'thumb']) {
      const actual = await readCatalogImage(manager.status.baseUrl, sessions[role], image, variant);
      assert.deepEqual(actual, image.media.find(item => item.variant === variant));
      media.push({role, assetId: image.assetId, ...actual});
    }
    // History-only PNG/moodA and current JPEG/moodB are both protected. Unknown
    // legacy defaults remain conservatively protected by nullable used metadata.
    const adminCatalogs = await get('/api/v2/admin/catalogs', 'admin');
    for (const [kind, ids] of [['mood', expected.moods], ['sticker', expected.images.slice(0, 2).map(image => image.id)]]) for (const id of ids) {
      const response = await request('PUT', '/api/v2/admin/catalogs', envelope({kind, action: 'delete', id,
        confirm: '这个操作无法撤销。'}, adminCatalogs.revision, 'admin'), 'admin');
      assert.equal(response.status, 409, JSON.stringify(response.data));
      assert.equal(response.data.code, 'CATALOG_IN_USE');
    }
    assert.deepEqual(readDb(catalogRows), expected.rawCatalogs);
    const monthlyRoute = '/api/v2/monthly-memories?month=' + expected.saved.month;
    let entry = await get('/api/v2/entries/' + expected.entryId);
    const payload = {entryId: entry.id, ...Object.fromEntries(['date', 'time', 'text', 'why', 'mood', 'moodOptionId', 'stickerId', 'favorite', 'memorial', 'photos'].map(key => [key, entry[key]])),
      expectedOrderRevision: entry.orderRevision};
    payload.favorite = !entry.favorite;
    const unrelated = await request('PUT', '/api/v2/entries/' + entry.id, envelope(payload, entry.revision, 'peng', 2));
    assert.equal(unrelated.status, 200, JSON.stringify(unrelated.data));
    entry = await get('/api/v2/entries/' + expected.entryId);
    assert.equal(entry.moodOptionId, expected.moods[1]);
    assert.equal(entry.stickerId, expected.images[1].id);
    assert.equal(entry.mood, '新暖');
    assert.deepEqual(readDb(monthlyRows), expected.rawMonthly);
    assert.deepEqual(await get(monthlyRoute), expected.monthly);
    const history = (await get('/api/v1/entries/' + entry.id + '/history')).history;
    const historical = history.find(item => item.snapshot.entry.stickerId === expected.images[0].id);
    assert.ok(historical);
    const restored = await request('POST', '/api/v1/entries/' + entry.id + '/restore', envelope({entryId: entry.id, historyId: historical.historyId}, entry.revision));
    assert.equal(restored.status, 200, JSON.stringify(restored.data));
    entry = await get('/api/v2/entries/' + entry.id);
    assert.equal(entry.stickerId, expected.images[0].id);
    assert.equal(entry.moodOptionId, expected.moods[0]);
    assert.equal(entry.mood, '旧暖');
    assert.ok(catalogs.moods.some(item => item.id === entry.moodOptionId));
    assert.ok(catalogs.stickers.some(item => item.id === entry.stickerId));
    await readCatalogImage(manager.status.baseUrl, sessions.peng, expected.images[0], 'original');
    assert.deepEqual(readDb(monthlyRows), expected.rawMonthly);
    assert.deepEqual(await get(monthlyRoute), expected.monthly);
    const permissions = inlineAsUser(10001, 20000, `
      import fs from 'node:fs';
      const errors = [() => fs.accessSync('/input/bundle/business.sqlite', fs.constants.W_OK),
        () => fs.readFileSync(${JSON.stringify('/runtime/secrets/' + publication.publicationId + '.json')})]
        .map(probe => {try {probe(); return 'GRANTED'} catch(error) {return error.code}});
      console.log(JSON.stringify({uid:process.getuid(),errors}));
    `);
    assert.equal(permissions.uid, 10001);
    assert.ok(['EACCES', 'EROFS'].includes(permissions.errors[0]));
    assert.equal(permissions.errors[1], 'EACCES');
    assert.deepEqual(identity(bundle + '/business.sqlite'), inputIdentity);
    assert.deepEqual(verifyBundle(bundle).manifest, verified.manifest);
    evidence('catalogs-backup-only', {passed: true, sourceMounted: false, publicationMounted: false, fixturesMounted: false,
      independentEmptyRuntime: true, sourceRootReused: false, newEpoch: true, freshCredentials: true,
      schemaVersion: 15, formatVersion: 2, moduleCount: 15, mediaCount: 3, catalogMetadataExactBeforeWrites: true,
      allBusinessDigestsExactBeforeWrites: true, orderingExact: true, disabledCurrentAndHistoricalMoodIdsExact: true,
      deletionGuardPreserved: true, unrelatedWriteRetainsDisabledRefs: true, restoreDisabledHistoricalRefs: true,
      sourceCatalogMetadataAndFavoriteKeptMonthlyProposals: true, inputPreserved: true, inputWriteDenied: true,
      bootstrapSecretDenied: true, media, nativeUIVerified: false});
  } finally { await manager.stop(); }
});
