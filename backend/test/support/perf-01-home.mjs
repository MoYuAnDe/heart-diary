import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {once} from 'node:events';
import {Agent, createServer, request as httpRequest} from 'node:http';
import {readHome} from '../../src/features/couple.mjs';
import {contractHttp, fixtureNow, roleDevice} from './arch-01-http.mjs';

export const homePath = '/api/v2/home';
export const today = '2027-01-15';
export const future = '2027-01-16';
const yesterday = '2027-01-14';
const twoDaysAgo = '2027-01-13';
const threeDaysAgo = '2027-01-12';
const coupleId = 'couple-lab';
const revisionTable = /\bentity_versions\b/i;
const toMs = value => Number(value.toFixed(3));
const sha256 = value => createHash('sha256').update(value).digest('hex');

export const modes = {
  today: {
    mutationDate: today,
    ids: ['today-later', 'today-order', 'today-a', 'today-z', 'today-sparse'],
    rows: [
      entry('today-z', today, {legacyOrder: 4, owner_role: 'ping', favorite: true}),
      entry('today-sparse', today, {sparse: true}),
      entry('today-a', today, {legacyOrder: 4}),
      entry('today-later', today, {time: '22:45', owner_role: 'ping'}),
      entry('today-order', today, {legacyOrder: 2}),
      entry('outside-yesterday', yesterday),
      entry('outside-two-days', twoDaysAgo),
    ],
  },
  'recent-days': {
    mutationDate: yesterday,
    ids: ['recent-order', 'recent-a', 'recent-z', 'recent-earlier', 'recent-sparse'],
    rows: [
      entry('recent-z', yesterday, {legacyOrder: 4, owner_role: 'ping', favorite: true}),
      entry('recent-sparse', twoDaysAgo, {sparse: true}),
      entry('recent-a', yesterday, {legacyOrder: 4}),
      entry('recent-earlier', twoDaysAgo, {time: '22:45', owner_role: 'ping'}),
      entry('recent-order', yesterday, {legacyOrder: 2}),
    ],
  },
  history: {
    mutationDate: threeDaysAgo,
    ids: ['history-a'],
    rows: [
      entry('history-z', threeDaysAgo, {time: undefined, legacyOrder: 0, owner_role: 'ping', favorite: true}),
      entry('history-older', '2027-01-11', {time: '22:45', owner_role: 'ping'}),
      entry('history-a', threeDaysAgo, {sparse: true}),
    ],
  },
  empty: {mutationDate: future, ids: [], rows: []},
};

export function entry(id, date, {sparse = false, owner_role = 'peng', ...fields} = {}) {
  const base = {
    id, date, text: `合成日记 ${id} 📖`, owner_role,
    reply: 'legacy inline reply', legacyMetadata: {source: 'synthetic', reply: 'legacy nested reply'},
  };
  if (sparse) return base;
  return {
    ...base, apiVersion: 2, authorRole: owner_role, author: owner_role === 'peng' ? 0 : 1,
    time: '20:25', why: '', favorite: false, mood: null, moodOptionId: null, stickerId: null,
    memorial: false, photos: [], legacyOrder: 5, revision: 1, orderRevision: 2, ...fields,
  };
}

// Store a different revision from the optional copy in the diary payload.
export function canonicalRevision(index) {
  return 7 + index % 5;
}

function isoDay(value) {
  return new Date(value).toISOString().slice(0, 10);
}

export function fixtureEntries(size, mode) {
  const named = modes[mode].rows;
  return [...named, ...Array.from({length: size - named.length}, (_, index) => {
    const futureRow = mode === 'empty' || index % 31 === 0;
    const day = futureRow ? isoDay(Date.UTC(2027, 0, 16 + index % 40)) : isoDay(Date.UTC(2024, 0, 1 + index % 730));
    return entry(`seed-${String(index).padStart(4, '0')}`, day, {
      sparse: index % 7 === 0, owner_role: index % 2 === 0 ? 'peng' : 'ping',
      time: `${String(index % 24).padStart(2, '0')}:35`, legacyOrder: index,
    });
  })];
}

export function seedHome(db, entries, {shadow = false} = {}) {
  db.transaction(() => {
    const version = db.prepare('INSERT INTO entity_versions VALUES (?,?,?,?,?)');
    if (shadow) {
      const id = entries[0].id;
      version.run('another-couple', 'entry', id, 999, fixtureNow);
      version.run(coupleId, 'entry_purge', id, 998, fixtureNow);
    }
    db.prepare('UPDATE diary SET payload=?,version=version+1 WHERE id=?')
      .run(JSON.stringify({entries}), coupleId);
    for (const [index, row] of entries.entries()) {
      version.run(coupleId, 'entry', row.id, canonicalRevision(index), fixtureNow);
    }
    const removed = 'deleted-today';
    version.run(coupleId, 'entry', removed, 2, fixtureNow);
    db.prepare('INSERT INTO tombstones VALUES (?,?,?,?,?,?,?,NULL)')
      .run(coupleId, 'entry', removed, 'ping', 2, fixtureNow, 'ping');
    db.prepare('INSERT INTO profiles VALUES (?,?,NULL,?,?)').run('peng', '合成成员甲', 2, fixtureNow);
    db.prepare('INSERT INTO profiles VALUES (?,?,NULL,?,?)').run('ping', '合成成员乙', 3, fixtureNow);
    db.prepare('INSERT INTO relationship_settings VALUES (?,?,?,?)').run(coupleId, '2026-12-31', 4, fixtureNow);
    const event = db.prepare('INSERT INTO events VALUES (?,?,1,NULL,?)');
    for (const value of [
      {id: 'meeting', title: '合成见面', date: today, annual: false, meeting: true, legacyOrder: 0},
      {id: 'anniversary-a', title: '合成纪念日', date: '2023-01-16', annual: true, legacyOrder: 1},
      {id: 'anniversary-z', title: '另一个纪念日', date: '2024-01-16', annual: true, legacyOrder: 2},
    ]) {
      event.run(value.id, JSON.stringify(value), fixtureNow);
    }
  })();
}

export async function homeHttp(t, {maintenance = false} = {}) {
  const cleanups = [];
  let activeProbe;
  const {db, handler} = contractHttp({after: cleanup => cleanups.push(cleanup)}, {
    schemaVersion: 17,
    maintenance,
    now: () => fixtureNow,
    services: {
      readHome(db, now) {
        if (!activeProbe) return readHome(db, now);
        const probe = activeProbe;
        const start = performance.now();
        probe.immediate = new Promise(resolve => setImmediate(() => resolve(toMs(performance.now() - start))));
        try {
          return readHome(db, now);
        } finally {
          probe.readHomeMs = toMs(performance.now() - start);
        }
      },
    },
  });
  const prepare = db.prepare.bind(db);
  db.prepare = sql => {
    const statement = prepare(sql);
    if (!activeProbe || !revisionTable.test(sql)) return statement;
    for (const method of ['get', 'all', 'iterate']) {
      const execute = statement[method].bind(statement);
      statement[method] = (...args) => {
        const observation = activeProbe.statements.get(sql) ?? {executions: 0, args};
        observation.executions++;
        activeProbe.statements.set(sql, observation);
        return execute(...args);
      };
    }
    return statement;
  };

  const agent = new Agent({keepAlive: true, maxSockets: 1});
  const server = createServer(handler);
  t.after(async () => {
    agent.destroy();
    if (server.listening) await new Promise(resolve => server.close(resolve));
    for (const cleanup of cleanups) cleanup();
  });
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');

  async function request(method, path, {role = 'peng', headers = {}, body} = {}) {
    // The existing contract fixture pre-seeds these synthetic bearer tokens.
    const token = {peng: 'a', ping: 'c'}[role]?.repeat(64);
    const payload = body === undefined ? undefined : Buffer.from(JSON.stringify(body));
    const start = performance.now();
    const reply = await new Promise((resolve, reject) => {
      const outgoing = httpRequest({
        agent, method, path, hostname: '127.0.0.1', port: server.address().port,
        headers: {
          ...(token && {authorization: `Bearer ${token}`}),
          ...(payload && {'content-type': 'application/json', 'content-length': payload.length}),
          ...headers,
        },
      }, incoming => {
        const chunks = [];
        incoming.on('data', chunk => chunks.push(chunk));
        incoming.once('error', reject);
        incoming.once('end', () => resolve({
          status: incoming.statusCode, headers: incoming.headers, bytes: Buffer.concat(chunks),
          roundTripMs: toMs(performance.now() - start),
        }));
      });
      outgoing.once('error', reject);
      outgoing.end(payload);
    });
    if (reply.bytes.length) reply.body = JSON.parse(reply.bytes);
    return reply;
  }

  async function observeHome(headers) {
    assert.equal(activeProbe, undefined, 'HOME observations must run serially');
    const probe = {statements: new Map()};
    activeProbe = probe;
    try {
      const reply = await request('GET', homePath, {headers});
      const setImmediateMs = await probe.immediate;
      assert.ok(Number.isFinite(setImmediateMs), 'the route must call the real readHome');
      return {reply, sample: {
        roundTripMs: reply.roundTripMs, readHomeMs: probe.readHomeMs, setImmediateMs,
        revisionQueries: Array.from(probe.statements.values()).reduce((sum, item) => sum + item.executions, 0),
        revisionPlans: Array.from(probe.statements, ([sql, {args, executions}]) => ({
          sql: sql.replaceAll(/\s+/g, ' ').trim(), bindings: args.length, executions,
          details: prepare(`EXPLAIN QUERY PLAN ${sql}`).all(...args).map(row => row.detail),
        })),
      }};
    } finally {
      activeProbe = undefined;
    }
  }

  return {db, request, observeHome};
}

const mutationId = 'command-entry';
const mutationPath = '/api/v2/entries/' + mutationId;

export async function mutateHome(request, operation, date) {
  const role = operation === 'favorite' ? 'peng' : 'ping';
  const envelope = {
    operationId: 'home-' + operation, deviceId: roleDevice(role), datasetEpoch: 'epoch',
    expectedRevision: {save: null, edit: 1, favorite: 2, delete: 3}[operation],
  };
  let reply;
  switch (operation) {
    case 'save':
    case 'edit':
      reply = await request('PUT', mutationPath, {role, body: {
        apiVersion: 2, ...envelope, payload: {
          entryId: mutationId, date, time: '23:58', text: operation === 'save' ? '合成新增日记' : '合成编辑日记',
          why: '', mood: null, moodOptionId: null, stickerId: null, favorite: false,
          memorial: false, photos: [], expectedOrderRevision: operation === 'save' ? 0 : 1,
        },
      }});
      break;
    case 'favorite':
      reply = await request('PATCH', mutationPath + '/favorite', {role, body: {
        apiVersion: 2, ...envelope, payload: {entryId: mutationId, favorite: true, expectedOrderRevision: 2},
      }});
      break;
    case 'delete':
      reply = await request('DELETE', '/api/v1/entries/' + mutationId, {
        role, body: {...envelope, payload: {entryId: mutationId}},
      });
      break;
    default: assert.fail('Unknown HOME fixture operation: ' + operation);
  }
  assert.equal(reply.status, 200, `${operation}: ${reply.bytes.toString()}`);
  assert.equal(reply.body.replayed, false);
  assert.equal(reply.body.result.revision, (envelope.expectedRevision ?? 0) + 1);
  return mutationId;
}

export function wire(reply) {
  // Date belongs to Node's HTTP transport and changes with the wall clock.
  const {date, ...headers} = reply.headers;
  assert.ok(Number.isFinite(Date.parse(date)), 'HTTP transport emits Date');
  return {
    status: reply.status, headers, bytes: reply.bytes.length, sha256: sha256(reply.bytes),
    bodyUtf8: reply.bytes.toString('utf8'),
  };
}
