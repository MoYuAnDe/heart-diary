import { performance } from 'node:perf_hooks';
import { fixtureNow } from './arch-01-http.mjs';
import { seedPagination } from './arch-02-seed.mjs';

export const listPath = '/api/v3/entries?limit=48';
export const syntheticDay = '2024-02-29';

export function projectionEntries(size) {
  return Array.from({ length: size }, (_, i) => ({
    id: 'row-' + String(i).padStart(5, '0'),
    revision: 1,
    date: `2024-${String(i % 12 + 1).padStart(2, '0')}-${String(i % 28 + 1).padStart(2, '0')}`,
    time: i % 2 === 0 ? '12:00' : null,
    owner_role: i % 2 === 0 ? 'peng' : 'ping',
    text: '中文🍀日本語 café'.repeat(115) + ' 末尾' + i,
    legacyOrder: i % 3,
    photos: [],
    favorite: i % 5 === 0,
  }));
}

export function seedProjection(db, size) {
  seedPagination(db, { entries: projectionEntries(size) }, fixtureNow);
}

export function entryWrite(id, operationId, revision, order, fields = {}) {
  return {
    apiVersion: 2, deviceId: 'device-a', datasetEpoch: 'epoch', operationId,
    expectedRevision: revision,
    payload: {
      entryId: id, date: syntheticDay, time: '21:30', text: 'PERF-01 synthetic entry',
      why: '', mood: null, moodOptionId: null, stickerId: null, favorite: false,
      memorial: false, photos: [], expectedOrderRevision: order, ...fields,
    },
  };
}

export function observeProjection(db, { active = () => true, begin = () => {}, finish = () => {} } = {}) {
  const builds = [];
  const prepare = db.prepare.bind(db);
  let started;
  db.prepare = sql => {
    const statement = prepare(sql);
    if (!active()) return statement;
    if (sql === "SELECT payload FROM diary WHERE id='couple-lab'") {
      return { get(...args) {
        started = { at: performance.now(), rssBefore: process.memoryUsage().rss };
        begin();
        return statement.get(...args);
      } };
    }
    if (sql === 'INSERT INTO diary_v3_index_version VALUES (?,?)') {
      return { run(...args) {
        const result = statement.run(...args);
        const sample = {
          epoch: args[0], version: args[1], buildMs: performance.now() - started.at,
          rssBefore: started.rssBefore, rssAfter: process.memoryUsage().rss,
        };
        started = undefined;
        builds.push(sample);
        finish(sample);
        return result;
      } };
    }
    return statement;
  };
  return builds;
}
