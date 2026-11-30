import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import test from 'node:test';
import {assertSupportedSchema, validateSchema} from '../src/protocol/contracts.mjs';
import {contractHttp, fixtureNow} from './support/arch-01-http.mjs';
import {paginationFixtures, seedPagination} from './support/arch-02-seed.mjs';

const schema = JSON.parse(readFileSync(
  new URL('../../protocol/contracts/diary/read-v3.schema.json', import.meta.url), 'utf8',
));
assertSupportedSchema(schema);

test('ARCH-02 manifest advertises the verified v3 definitions and retains v2', () => {
  const manifest = JSON.parse(readFileSync(new URL('../../protocol/contracts/manifest.json', import.meta.url), 'utf8'));
  const contracts = new Map(manifest.contracts.map(contract => [contract.id, contract]));
  assert.equal(contracts.get('diary.read.v2').status, 'ACTIVE');
  for (const id of ['diary.pagination', 'diary.days.v3', 'diary.history.v3']) {
    assert.equal(contracts.get(id).status, 'ACTIVE');
    assert.equal(contracts.get(id).schema, 'diary/read-v3.schema.json');
  }
  assert.ok(manifest.fixtures.includes('../fixtures/arch-02/diary-pagination.json'));
});

for (const {fixtureId, input, expected} of paginationFixtures.fixtures) {
  // Client-only actions consume the same seed and page expectations in Kotlin.
  if (input.check === 'client') continue;
  test(fixtureId, async t => {
    const {db, request} = contractHttp(t);
    seedPagination(db, paginationFixtures.seed, fixtureNow);
    const query = new URLSearchParams(input.query);
    if (input.check === 'days') {
      const path = '/api/v3/entry-days?' + query;
      const response = await request('GET', path);
      assert.equal(response.status, 200);
      assert.ok(validateSchema(schema.$defs.days, response.body, schema));
      const {snapshot, ...markers} = response.body;
      assert.ok(snapshot);
      assert.deepEqual(markers, expected);
      const cached = await request('GET', path, {headers: {'if-none-match': response.headers.etag}});
      assert.equal(cached.status, 304);
      assert.equal(cached.bytes.length, 0);
      return;
    }
    if (input.check === 'error') {
      const response = await request('GET', '/api/v3/entries?' + query);
      assert.equal(response.status, expected.status);
      assert.equal(response.body.code, expected.code);
      return;
    }
    if (input.check === 'history') {
      const path = '/api/v3/entries/' + input.entryId + '/history';
      const response = await request('GET', path + '?' + query);
      assert.equal(response.status, 200);
      assert.ok(validateSchema(schema.$defs.history, response.body, schema));
      assert.deepEqual(response.body.history.map(row => row.historyId), expected.historyIds);
      assert.equal(response.body.nextCursor, null);
      const detail = await request('GET', path + '/' + input.historyId);
      assert.equal(detail.status, 200);
      assert.ok(validateSchema(schema.$defs.historyDetail, detail.body, schema));
      assert.equal(detail.body.snapshot.entry.text, expected.text);
      return;
    }
    assert.equal(input.check, 'list');
    let snapshot;
    for (const [index, ids] of expected.pages.entries()) {
      const response = await request('GET', '/api/v3/entries?' + query);
      assert.equal(response.status, 200);
      assert.ok(response.bytes.length <= 262144);
      assert.ok(validateSchema(schema, response.body));
      assert.deepEqual(response.body.entries.map(row => row.id), ids);
      for (const card of response.body.entries) {
        const original = paginationFixtures.seed.entries.find(entry => entry.id === card.id);
        assert.deepEqual(card.photos, original.photos ?? []);
      }
      snapshot ??= response.body.snapshot;
      assert.equal(response.body.snapshot, snapshot);
      if (ids.includes('entry-legacy')) {
        assert.equal(response.body.entries.find(row => row.id === 'entry-legacy').assetId, 'asset-legacy');
      }
      if (index === expected.pages.length - 1) {
        assert.equal(response.body.nextCursor, null);
      } else {
        assert.ok(response.body.nextCursor);
        query.delete('anchorId');
        query.set('cursor', response.body.nextCursor);
      }
    }
  });
}
