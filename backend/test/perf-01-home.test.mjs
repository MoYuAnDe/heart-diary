import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import test from 'node:test';
import {
  canonicalRevision, entry, fixtureEntries, homeHttp, homePath, modes, mutateHome, seedHome, today, wire,
} from './support/perf-01-home.mjs';

const sizes = [500, 1200, 5000];
const timedConditionalReads = 1;
const conditional = reply => ({'if-none-match': reply.headers.etag});
const ids = reply => reply.body.entries.map(row => row.id);
const ms = value => Number(value.toFixed(3));

function assertRepresentation(reply, {mode, selected, count}) {
  assert.equal(reply.status, 200, reply.bytes.toString());
  assert.equal(reply.headers['content-type'], 'application/json');
  assert.equal(reply.headers['cache-control'], 'private, no-store');
  assert.equal(reply.headers.etag, `"${createHash('sha256').update(reply.bytes).digest('hex')}"`);
  assert.equal(reply.body.today, today);
  assert.equal(reply.body.mode, mode);
  assert.equal(reply.body.storyCount, count);
  assert.deepEqual(ids(reply), selected);
}

function assertConditional(reply, source) {
  assert.equal(reply.status, 304);
  assert.equal(reply.bytes.length, 0);
  for (const header of ['etag', 'content-type', 'cache-control']) {
    assert.equal(reply.headers[header], source.headers[header]);
  }
}

function assertIndexed(sample, selected, label) {
  assert.equal(sample.revisionQueries, Math.ceil(selected / 256), `${label}: revision query count`);
  for (const {sql, details} of sample.revisionPlans) {
    assert.ok(details.some(step => /SEARCH .+\(couple_id=\? AND entity_type=\? AND entity_id=\?\)/.test(step)),
      `${label}: expected full-key index search for ${sql}\n${details.join('\n')}`);
    assert.ok(details.every(step => !/\bSCAN (?:TABLE )?entity_versions\b/i.test(step)),
      `${label}: entity_versions was scanned\n${details.join('\n')}`);
  }
}

function summarize(samples) {
  const stats = {};
  for (const metric of ['roundTripMs', 'readHomeMs', 'setImmediateMs']) {
    const values = samples.map(sample => sample[metric]).sort((a, b) => a - b);
    stats[metric] = {
      median: ms(values[Math.floor((values.length - 1) / 2)]),
      min: values[0], max: values.at(-1),
    };
  }
  const first = samples[0];
  for (const sample of samples) {
    assert.equal(sample.revisionQueries, first.revisionQueries);
    assert.deepEqual(sample.revisionPlans, first.revisionPlans);
  }
  return {
    samples: samples.map(({roundTripMs, readHomeMs, setImmediateMs}) => ({roundTripMs, readHomeMs, setImmediateMs})),
    stats, revisionQueries: first.revisionQueries, revisionPlans: first.revisionPlans,
  };
}

function verifyFixturePayload(reply, rows) {
  assert.deepEqual(reply.body.couple, {
    profiles: [
      {role: 'peng', name: '合成成员甲', avatarAssetId: null, revision: 2},
      {role: 'ping', name: '合成成员乙', avatarAssetId: null, revision: 3},
    ],
    start: {date: '2026-12-31', revision: 4}, today, daysTogether: 16,
  });
  assert.equal(reply.body.specialDates.meeting.id, 'meeting');
  assert.equal(reply.body.specialDates.anniversary.id, 'anniversary-a');
  assert.equal(reply.body.specialDates.anniversaryExtraCount, 1);
  for (const selected of reply.body.entries) {
    const index = rows.findIndex(row => row.id === selected.id);
    assert.equal(selected.owner_role, rows[index].owner_role);
    assert.equal(selected.revision, canonicalRevision(index));
    assert.equal(selected.orderRevision, rows[index].orderRevision ?? 0);
    assert.equal(Object.hasOwn(selected, 'reply'), false);
    assert.deepEqual(selected.legacyMetadata, {source: 'synthetic'});
    assert.equal(Object.hasOwn(selected, 'photos'), Object.hasOwn(rows[index], 'photos'));
    assert.equal(Object.hasOwn(selected, 'time'), rows[index].time !== undefined);
  }
}

async function runCase(t, size, mode, selection) {
  const {db, request, observeHome} = await homeHttp(t);
  const rows = fixtureEntries(size, mode);
  seedHome(db, rows);
  const first = await observeHome();
  assertRepresentation(first.reply, {mode, selected: selection.ids, count: size});
  verifyFixturePayload(first.reply, rows);

  const conditionalReads = [];
  for (let attempt = 0; attempt < timedConditionalReads; attempt++) {
    const result = await observeHome(conditional(first.reply));
    assertConditional(result.reply, first.reply);
    conditionalReads.push(result);
  }

  const newId = await mutateHome(request, 'save', selection.mutationDate);
  const afterSave = await observeHome(conditional(first.reply));
  const changedSelection = mode === 'empty' ? [] : mode === 'history' ? [newId] : [newId, ...selection.ids];
  assertRepresentation(afterSave.reply, {mode, selected: changedSelection, count: size + 1});
  assert.notEqual(afterSave.reply.headers.etag, first.reply.headers.etag);

  let prior = afterSave.reply;
  const mutationWire = {};
  for (const [operation, revision, favorite] of [['edit', 2, false], ['favorite', 3, true]]) {
    await mutateHome(request, operation, selection.mutationDate);
    const reply = await request('GET', homePath, {headers: conditional(prior)});
    if (mode === 'empty') {
      assertConditional(reply, prior);
    } else {
      assertRepresentation(reply, {mode, selected: changedSelection, count: size + 1});
      assert.notEqual(reply.headers.etag, prior.headers.etag);
      const row = reply.body.entries[0];
      assert.equal(row.text, '合成编辑日记');
      assert.equal(row.owner_role, 'ping');
      assert.equal(row.authorRole, 'ping');
      assert.equal(row.author, 1);
      assert.equal(row.revision, revision);
      assert.equal(row.orderRevision, revision);
      assert.equal(row.favorite, favorite);
      prior = reply;
    }
    mutationWire[operation] = wire(reply);
  }

  await mutateHome(request, 'delete', selection.mutationDate);
  const afterDelete = await request('GET', homePath, {headers: conditional(prior)});
  assert.deepEqual(wire(afterDelete), wire(first.reply), 'delete must restore the original HOME representation');
  assertConditional(await request('GET', homePath, {headers: conditional(afterDelete)}), afterDelete);

  {
    assertIndexed(first.sample, selection.ids.length, 'first 200');
    for (const read of conditionalReads) assertIndexed(read.sample, selection.ids.length, 'conditional 304');
    assertIndexed(afterSave.sample, changedSelection.length, 'post-save 200');
  }
  return {
    sqlite: db.prepare('SELECT sqlite_version() AS version').get().version,
    metrics: {
      size, mode, shown: selection.ids.length, shownAfterSave: changedSelection.length,
      first200: summarize([first.sample]),
      conditional304: summarize(conditionalReads.map(read => read.sample)),
      afterSave200: summarize([afterSave.sample]),
    },
    wire: {
      size, mode, first200: wire(first.reply), conditional304: wire(conditionalReads[0].reply),
      afterSave200: wire(afterSave.reply), ...mutationWire, afterDelete200: wire(afterDelete),
    },
  };
}

test('PERF-01 HOME matches explicit HTTP fixtures and bounds revision work', async t => {
  const wires = [];
  const metrics = [];
  let sqlite;
  for (const size of sizes) {
    for (const [mode, selection] of Object.entries(modes)) {
      await t.test(`${size} active diaries, ${mode}`, async t => {
        const result = await runCase(t, size, mode, selection);
        sqlite ??= result.sqlite;
        assert.equal(result.sqlite, sqlite);
        wires.push(result.wire);
        metrics.push(result.metrics);
      });
    }
  }
});

test('PERF-01 HOME preserves genuinely empty and error responses', async t => {
  const {db, request} = await homeHttp(t);
  const initial = await request('GET', homePath);
  assertRepresentation(initial, {mode: 'empty', selected: [], count: 0});
  const authFailure = await request('GET', homePath, {role: null, headers: conditional(initial)});
  const badMethod = await request('POST', homePath);
  const weak = await request('GET', homePath, {headers: {'if-none-match': 'W/' + initial.headers.etag}});
  assert.deepEqual(wire(weak), wire(initial));
  const any = await request('GET', homePath, {headers: {'if-none-match': '*'}});
  assert.deepEqual(wire(any), wire(initial));
  db.prepare("UPDATE diary SET payload='{}' WHERE id='couple-lab'").run();
  const malformedDiary = await request('GET', homePath, {headers: conditional(initial)});
  seedHome(db, [entry('missing-revision', today)]);
  db.prepare("DELETE FROM entity_versions WHERE entity_id='missing-revision'").run();
  const missingSelectedRevision = await request('GET', homePath, {headers: conditional(initial)});
  const maintenance = await homeHttp(t, {maintenance: true});
  const maintenanceResponse = await maintenance.request('GET', homePath, {headers: conditional(initial)});
  for (const [reply, status, code] of [
    [authFailure, 401, 'UNAUTHENTICATED'], [badMethod, 404, 'NOT_FOUND'],
    [malformedDiary, 503, 'INTERNAL_FAILURE'], [missingSelectedRevision, 503, 'INTERNAL_FAILURE'],
    [maintenanceResponse, 503, 'MAINTENANCE'],
  ]) {
    assert.equal(reply.status, status);
    assert.deepEqual(reply.body, {code});
    assert.equal(reply.headers['cache-control'], 'no-store');
    assert.equal(reply.headers.etag, undefined);
  }

});

test('PERF-01 HOME resolves revisions by couple, entity type, and ID', async t => {
  const {db, request} = await homeHttp(t);
  seedHome(db, [entry('same-id', today)], {shadow: true});
  const reply = await request('GET', homePath);
  assertRepresentation(reply, {mode: 'today', selected: ['same-id'], count: 1});
  assert.equal(reply.body.entries[0].revision, 7);
});

test('PERF-01 HOME returns every eligible diary across revision batches', async t => {
  const {db, observeHome} = await homeHttp(t);
  const rows = Array.from({length: 1105}, (_, index) => entry(`bulk-${String(index).padStart(4, '0')}`, today));
  seedHome(db, rows.toReversed());
  const first = await observeHome();
  assertRepresentation(first.reply, {mode: 'today', selected: rows.map(row => row.id), count: rows.length});
  for (const [index, row] of first.reply.body.entries.entries()) {
    assert.equal(row.revision, canonicalRevision(rows.length - 1 - index));
  }
  const same = await observeHome(conditional(first.reply));
  assertConditional(same.reply, first.reply);
  {
    assertIndexed(first.sample, rows.length, 'large same-day 200');
    assertIndexed(same.sample, rows.length, 'large same-day 304');
  }
});
