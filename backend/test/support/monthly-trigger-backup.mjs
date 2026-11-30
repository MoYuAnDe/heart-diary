import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import {spawnSync} from 'node:child_process';
import {fileURLToPath} from 'node:url';
import Database from '../../../tools/runtime/database.mjs';
import {openDatabase} from '../../src/db/worker.mjs';
import {schemaDDL} from '../../src/backup/policy.mjs';
import {monthlyTables} from '../../src/import/monthly-memories.mjs';
import {monthlyEntry, monthlyFixture} from './monthly-fixture.mjs';

export const uid = prefix => prefix + '-' + crypto.randomBytes(6).toString('hex');
export const sha = value => crypto.createHash('sha256').update(value).digest('hex');
export const modulePath = name => fileURLToPath(new URL(name, import.meta.url));

export function evidence(name, value) {
  fs.mkdirSync('/runtime/roots/results', {recursive: true});
  fs.writeFileSync('/runtime/roots/results/' + name + '.json', JSON.stringify(value, null, 2) + '\n', {flag: 'wx'});
}

export function asUser(uid, gid, module, args = [], timeout = 15000) {
  const result = spawnSync(process.execPath, [modulePath('./run-as.mjs'), String(uid), String(gid), module, ...args], {
    env: {PATH: process.env.PATH, PYTHONPATH: '/opt/python'},
    encoding: 'utf8', timeout, maxBuffer: 4 * 1024 * 1024,
  });
  assert.equal(result.status, 0, JSON.stringify({status: result.status, signal: result.signal, error: result.error?.code, stdout: result.stdout, stderr: result.stderr}));
  return JSON.parse(result.stdout);
}

export const inlineAsUser = (uid, gid, source) => asUser(uid, gid, 'data:text/javascript,' + encodeURIComponent(source));

// Unlike bootstrap-entry, this fixture needs neither a fixture media mount nor
// an existing business root. Never reuse or overwrite another experiment's root.
export function seedEmptyProducer() {
  assert.equal(process.getuid(), 0);
  for (const file of ['/publication/current.json', '/publication/bootstrap.json', '/runtime/control/current.json', '/runtime/roots/business-b']) {
    assert.equal(fs.existsSync(file), false, 'fresh producer volume required: ' + file);
  }
  process.umask(0o027);
  process.setgroups([20000]);
  for (const directory of ['/runtime', '/runtime/roots', '/publication']) {
    fs.mkdirSync(directory, {recursive: true, mode: 0o2750});
    fs.chownSync(directory, 0, 20000);
    fs.chmodSync(directory, 0o2750);
  }
  fs.mkdirSync('/vault', {recursive: true});
  fs.chownSync('/vault', 10002, 10003);
  fs.chmodSync('/vault', 0o750);
  const publication = {
    protocolVersion: 1, publicationId: uid('pub-trigger'), parentPublicationId: null,
    dataRootId: 'business-b', datasetEpoch: uid('epoch-trigger'), authGeneration: uid('auth-trigger'),
    dbRelativePath: 'roots/business-b/db/main.sqlite', mediaRelativePath: 'roots/business-b/media',
    schemaVersion: 14, rootManifestSha256: 'a'.repeat(64),
  };
  const db = openDatabase(publication);
  try {
    assert.deepEqual(JSON.parse(db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get().payload).entries, []);
    assert.equal(db.prepare('SELECT count(*) n FROM media_assets').get().n, 0);
  } finally { db.close(); }
  fs.mkdirSync('/runtime/' + publication.mediaRelativePath, {recursive: true});
  function own(directory) {
    for (const entry of fs.readdirSync(directory, {withFileTypes: true})) {
      const file = directory + '/' + entry.name;
      if (entry.isDirectory()) own(file);
      else { fs.chownSync(file, 10001, 20000); fs.chmodSync(file, 0o640); }
    }
    fs.chownSync(directory, 10001, 20000);
    fs.chmodSync(directory, 0o2750);
  }
  own('/runtime/roots/business-b');
  const passwords = Object.fromEntries(['peng', 'ping', 'admin'].map(role => [role, crypto.randomBytes(32).toString('hex')]));
  for (const [name, value] of [['current.json', publication], ['bootstrap.json', passwords]]) {
    const file = '/publication/' + name;
    fs.writeFileSync(file, JSON.stringify(value), {flag: 'wx', mode: 0o640});
    fs.chownSync(file, 0, 20000);
  }
  return publication;
}

export function monthlyRows(db) {
  return Object.fromEntries(Object.values(monthlyTables).map(table => [table, db.prepare('SELECT * FROM ' + table + ' ORDER BY id').all()]));
}

export function triggerRows(db) {
  return db.prepare("SELECT name,tbl_name,sql FROM sqlite_master WHERE type='trigger' AND name GLOB 'monthly_*' ORDER BY name").all();
}

function triggersFromDDL(ddl) {
  const db = new Database(':memory:');
  try { db.exec(ddl); return triggerRows(db); }
  finally { db.close(); }
}

export const canonicalTriggers = () => triggersFromDDL(schemaDDL(14));
export const legacyTriggers = () => triggersFromDDL(fs.readFileSync(new URL('../../src/backup/schemas/m2-monthly-1020.sql', import.meta.url), 'utf8'));

export const sourceRef = ({kind, id, revision}) => ({kind, id, revision});

// Start from the existing V57 saved-result fixture. The stale review example is
// omitted so that both proposals can actually be processed after restoration.
export function savedResultFixture(source) {
  const fixture = monthlyFixture(), prefix = uid('trigger-v57'), mapped = id => prefix + '-' + id;
  const month = source.date.slice(0, 7), ref = sourceRef(source);
  const memory = fixture.monthlyMemories[0];
  memory.id = mapped(memory.id);
  memory.month = month;
  memory.cutoffDate = new Date(Date.UTC(Number(month.slice(0, 4)), Number(month.slice(5, 7)), 0)).toISOString().slice(0, 10);
  memory.summarySources = JSON.stringify([ref]);
  fixture.diary.payload.entries = [{...monthlyEntry, id: source.id, date: source.date}];
  const event = fixture.monthlyMemoryEvents[0];
  event.id = mapped(event.id);
  event.monthlyId = memory.id;
  event.dateStart = source.date;
  fixture.monthlyMemoryEvents = [event];
  const relation = fixture.monthlyMemorySources[0];
  relation.id = mapped(relation.id);
  relation.eventId = event.id;
  relation.sourceId = source.id;
  relation.revision = source.revision;
  fixture.monthlyMemorySources = [relation];
  const batch = mapped('batch'), pending = fixture.monthlyMemorySuggestions[0];
  const proposedEvent = {
    id: event.id, dateStart: source.date, dateEnd: null, datePrecision: 'day',
    title: '合成建议：保留待采纳标题', body: '合成建议正文\n收藏和恢复后仍可采纳。', sourceRefs: [ref],
  };
  const common = {monthlyId: memory.id, baseRevision: memory.revision, status: 'pending', createdAt: pending.createdAt};
  fixture.monthlyMemorySuggestions = [
    {...common, id: mapped('pending-event'), payload: JSON.stringify({events: [proposedEvent], generationBatch: batch, cutoffDate: memory.cutoffDate})},
    {...common, id: mapped('pending-summary'), payload: JSON.stringify({summary: '合成待处理短回顾：正文不得被收藏清除。', events: [], sourceRefs: [ref], generationBatch: batch, cutoffDate: memory.cutoffDate})},
    {...fixture.monthlyMemorySuggestions[1], id: mapped('ignored'), monthlyId: memory.id},
  ];
  fixture.monthlyMemorySuppressions = [];
  return {fixture, month, eventId: event.id, sourceId: source.id,
    eventSuggestionId: mapped('pending-event'), summarySuggestionId: mapped('pending-summary'), proposedEvent};
}
