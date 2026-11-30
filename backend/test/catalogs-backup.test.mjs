import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import Database from '../../tools/runtime/database.mjs';
import {digests, checkSchema} from '../src/backup/policy.mjs';
import {verifyBundle} from '../src/backup/verify.mjs';
import {monthlyEntry} from './support/monthly-fixture.mjs';
import {seedCatalogProducer, tinyCatalogImages, uploadCatalogImage, readCatalogImage, catalogRows,
  monthlyRows, savedResultFixture, inlineAsUser, asUser, modulePath, uid, sha, evidence} from './support/catalogs-backup.mjs';

// Run as supervisor 0:10003 in fresh runtime/publication/vault volumes, with
// /runtime also mounted read-only at /source. No source image/fixture mount.
test('schema15 catalog snapshot carries real static uploads, disabled current/history references and preserved monthly proposals', async () => {
  const publication = seedCatalogProducer();
  const {startBusiness} = await import('./support/business-lab.mjs');
  const {command, put} = await import('./support/entry-v2.mjs');
  let lab = await startBusiness({managed: true});
  let sessions;
  const login = async () => { sessions = Object.fromEntries(await Promise.all(['peng', 'ping', 'admin'].map(async role => [role, await lab.login(role)]))); };
  const get = async (path, role = 'peng') => {
    const response = await lab.request('GET', path, undefined, sessions[role]);
    assert.equal(response.status, 200, JSON.stringify(response.data));
    return response.data;
  };
  const mutation = async (method, path, payload, revision = null, role = 'peng') => {
    const response = await lab.request(method, path, lab.command(sessions[role], payload, revision), sessions[role]);
    assert.equal(response.status, 200, JSON.stringify(response.data));
    return response.data;
  };
  const catalog = async payload => mutation('PUT', '/api/v2/admin/catalogs', payload, (await get('/api/v2/admin/catalogs', 'admin')).revision, 'admin');
  const readDb = callback => {
    const db = new Database('/runtime/' + publication.dbRelativePath, {readonly: true});
    try { return callback(db); } finally { db.close(); }
  };
  try {
    await login();
    const moods = [crypto.randomUUID(), crypto.randomUUID()];
    for (const [i, id] of moods.entries()) await catalog({kind: 'mood', action: 'create', id, label: ['旧暖', '新暖'][i]});
    const images = tinyCatalogImages();
    for (const image of images) {
      await uploadCatalogImage(lab, sessions.admin, image);
      await catalog({kind: 'sticker', action: 'create', id: image.id, label: '合成' + image.format, assetId: image.assetId});
    }
    const entryId = uid('catalog-entry');
    let response = await put(lab, sessions.peng, command(sessions.peng, {
      entryId, date: '2026-09-09', text: monthlyEntry.text, why: monthlyEntry.why,
      mood: '旧暖', moodOptionId: moods[0], stickerId: images[0].id, favorite: false, memorial: false,
    }));
    assert.equal(response.status, 200, JSON.stringify(response.data));
    let entry = await get('/api/v2/entries/' + entryId);
    response = await put(lab, sessions.peng, command(sessions.peng, {
      entryId, date: entry.date, text: entry.text, why: entry.why, time: entry.time,
      mood: '新暖', moodOptionId: moods[1], stickerId: images[1].id, favorite: false, memorial: false,
      expectedOrderRevision: entry.orderRevision,
    }, entry.revision));
    assert.equal(response.status, 200, JSON.stringify(response.data));
    const commentId = crypto.randomUUID();
    await mutation('POST', '/api/v2/entries/' + entryId + '/comments', {
      entryId, commentId, content: '合成历史留言', stickerId: images[0].id, moodOptionId: moods[0],
    });
    await mutation('PUT', '/api/v2/entry-comments/' + commentId, {
      entryId, content: '合成当前留言', stickerId: images[1].id, moodOptionId: moods[1],
    }, 1);
    const today = (await get('/api/v2/small-notes')).today;
    const noteId = 'note:peng:' + crypto.randomUUID(), deletedNoteId = 'note:peng:' + crypto.randomUUID();
    for (const id of [noteId, deletedNoteId]) await mutation('PUT', '/api/v2/small-notes/' + encodeURIComponent(id), {
      noteId: id, content: '合成小纸条保留表情', stickerId: images[2].id, businessDate: today,
    });
    await mutation('DELETE', '/api/v2/small-notes/' + encodeURIComponent(deletedNoteId), {noteId: deletedNoteId}, 1, 'admin');

    // Import the established V57 monthly fixture through its production importer.
    // It references the current real entry but never replaces the live diary.
    const source = (await get('/api/v2/monthly-memories/sources?month=2026-09')).items.find(item => item.id === entryId);
    assert.ok(source);
    const saved = savedResultFixture(source), fixtureFile = '/runtime/roots/results/' + uid('catalog-monthly') + '.json';
    fs.mkdirSync('/runtime/roots/results', {recursive: true});
    fs.writeFileSync(fixtureFile, JSON.stringify(saved.fixture), {flag: 'wx', mode: 0o640});
    await lab.stop();
    const imported = inlineAsUser(10001, 20000, `
      import fs from 'node:fs';
      import Database from 'file:///lab/tools/runtime/database.mjs';
      import {importMonthlyMemories} from 'file:///lab/backend/src/import/monthly-memories.mjs';
      const db = new Database(${JSON.stringify('/runtime/' + publication.dbRelativePath)});
      try { console.log(JSON.stringify(importMonthlyMemories(db, JSON.parse(fs.readFileSync(${JSON.stringify(fixtureFile)}))))); }
      finally { db.close(); }
    `);
    assert.equal(imported.imported, 6);
    lab = await startBusiness({managed: true});
    await login();
    const monthlyRoute = '/api/v2/monthly-memories?month=' + saved.month;
    const monthly = await get(monthlyRoute), rawMonthly = readDb(monthlyRows);
    assert.equal(monthly.pendingSuggestions.length, 2);
    const diaryBefore = readDb(db => db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get().payload);
    for (const [index, id] of moods.entries()) {
      await catalog({kind: 'mood', action: 'update', id, label: ['旧名改', '新名改'][index]});
      await catalog({kind: 'mood', action: 'update', id, enabled: false});
    }
    for (const image of images.slice(0, 2)) {
      await catalog({kind: 'sticker', action: 'update', id: image.id, label: '改名' + image.format});
      await catalog({kind: 'sticker', action: 'update', id: image.id, enabled: false});
    }
    const beforeOrder = await get('/api/v2/admin/catalogs', 'admin');
    await catalog({kind: 'mood', action: 'reorder', ids: beforeOrder.moods.map(item => item.id).reverse()});
    await catalog({kind: 'sticker', action: 'reorder', ids: [images[1].id, images[2].id, images[0].id]});
    assert.equal(readDb(db => db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get().payload), diaryBefore);
    assert.deepEqual(readDb(monthlyRows), rawMonthly, 'catalog metadata must not purge saved proposals before any reconciling GET');
    assert.deepEqual(await get(monthlyRoute), monthly);
    assert.deepEqual(readDb(monthlyRows), rawMonthly);
    assert.deepEqual((await get('/api/v2/monthly-memories/sources?month=2026-09')).items.find(item => item.id === entryId), source);
    for (const [kind, id] of [['mood', moods[0]], ['mood', moods[1]], ['sticker', images[0].id], ['sticker', images[1].id]]) {
      const denied = await lab.request('PUT', '/api/v2/admin/catalogs', lab.command(sessions.admin,
        {kind, action: 'delete', id, confirm: '这个操作无法撤销。'}, (await get('/api/v2/admin/catalogs', 'admin')).revision), sessions.admin);
      assert.equal(denied.status, 409, JSON.stringify(denied.data));
      assert.equal(denied.data.code, 'CATALOG_IN_USE');
    }
    const routes = ['/api/v2/catalogs', '/api/v2/admin/catalogs', '/api/v2/entries', '/api/v2/entries/' + entryId,
      '/api/v1/entries/' + entryId + '/history', '/api/v2/entries/' + entryId + '/comments',
      '/api/v2/entry-comments/' + commentId + '/history', '/api/v2/small-notes/' + encodeURIComponent(noteId),
      '/api/v2/small-notes/' + encodeURIComponent(deletedNoteId), monthlyRoute];
    const expected = {oldEpoch: publication.datasetEpoch, sourceRoot: publication.dataRootId, moods, entryId, commentId, noteId, deletedNoteId,
      saved, source, monthly, rawMonthly, responses: {}, images: [], rawCatalogs: readDb(catalogRows), businessDigests: readDb(digests)};
    for (const route of routes) expected.responses[route] = await get(route, route.includes('/admin/') ? 'admin' : 'peng');
    for (const image of images) {
      const media = [];
      for (const variant of ['original', 'preview', 'thumb']) media.push(await readCatalogImage(lab.baseUrl, sessions.peng, image, variant));
      expected.images.push({id: image.id, assetId: image.assetId, format: image.format, mime: image.mime, alpha: image.alpha,
        width: image.width, height: image.height, forceWebPPreview: image.forceWebPPreview, sha256: image.sha256, media});
    }
    const history = expected.responses['/api/v1/entries/' + entryId + '/history'].history;
    assert.equal(history[0].snapshot.entry.stickerId, images[0].id);
    assert.equal(history[0].snapshot.entry.moodOptionId, moods[0]);
    const commentHistory = expected.responses['/api/v2/entry-comments/' + commentId + '/history'].history;
    assert.equal(commentHistory[0].snapshot.stickerId, images[0].id);
    assert.equal(commentHistory[0].snapshot.moodOptionId, moods[0]);
    assert.equal(expected.responses['/api/v2/entries/' + entryId].mood, '新暖', 'rename must not rewrite raw legacy mood');
    const backupId = uid('catalog-backup'), configFile = '/publication/' + backupId + '.json', gateFile = '/publication/backup-gate.json';
    fs.writeFileSync(configFile, JSON.stringify({backupId, sourceRoot: '/source', publication}), {flag: 'wx', mode: 0o644});
    fs.writeFileSync(gateFile, JSON.stringify({id: uid('gate'), publicationId: publication.publicationId, dataRootId: publication.dataRootId, state: 'BACKUP'}), {flag: 'wx', mode: 0o640});
    fs.chownSync(gateFile, 0, 20000);
    let report;
    try { report = asUser(10002, 10003, modulePath('../../src/backup/worker.mjs'), [configFile], 60000); }
    finally { fs.unlinkSync(gateFile); }
    assert.equal(report.ok, true);
    assert.equal(report.sourceWriteDenied, true);
    assert.equal(report.sourceUnchanged, true);
    const verified = verifyBundle(report.bundle);
    assert.equal(verified.manifest.source.schemaVersion, 15);
    assert.equal(verified.manifest.formatVersion, 2);
    assert.equal(verified.manifest.includedModules.length, 15);
    assert.equal(verified.manifest.moduleSchemaVersions['entry-moods'], 2);
    assert.equal(verified.manifest.moduleSchemaVersions.stickers, 2);
    assert.ok(verified.manifest.requiredCapabilities.includes('admin-catalogs-v1'));
    assert.deepEqual(verified.manifest.businessDigests, expected.businessDigests);
    assert.equal(verified.assets.length, 3);
    const backupDb = new Database(report.bundle + '/business.sqlite', {readonly: true});
    try {
      assert.equal(checkSchema(backupDb), 15);
      assert.deepEqual(catalogRows(backupDb), expected.rawCatalogs);
      assert.deepEqual(monthlyRows(backupDb), rawMonthly);
      for (const table of ['credentials', 'devices', 'device_sessions', 'operation_receipts', 'monthly_memory_control']) {
        assert.equal(backupDb.prepare('SELECT count(*) n FROM ' + table).get().n, 0, table);
      }
    } finally { backupDb.close(); }
    const directory = fs.mkdtempSync('/runtime/roots/results/catalogs-export-');
    fs.cpSync(report.bundle, directory + '/bundle', {recursive: true, errorOnExist: true});
    fs.writeFileSync(directory + '/expected.json', JSON.stringify(expected), {flag: 'wx'});
    evidence('catalogs-backup-worker', report);
    evidence('catalogs-backup-producer', {passed: true, exportDirectory: directory, sourceReadOnly: report.sourceWriteDenied,
      sourceUnchanged: report.sourceUnchanged, schemaVersion: 15, formatVersion: 2, moduleCount: 15, mediaCount: 3,
      manifestSha256: sha(fs.readFileSync(report.bundle + '/manifest.json')), images: expected.images,
      sourceCatalogRenameDisableReorderLeftDiaryAndMonthlyExact: true, disabledHistoricalRefsRetained: true,
      independentConsumerRequired: true, nativeUIVerified: false});
  } finally { await lab.stop(); }
});
