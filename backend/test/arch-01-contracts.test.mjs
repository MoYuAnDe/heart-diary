import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import {readFileSync, readdirSync} from 'node:fs';
import test from 'node:test';
import {parseEntryV2} from '../src/entries/contract.mjs';
import {parseCommentCommand} from '../src/features/comments-contract.mjs';
import {businessDate, realDate} from '../src/features/couple-contract.mjs';
import {parseNoteCommand} from '../src/features/notes-contract.mjs';
import {questionText} from '../src/features/questions-contract.mjs';
import {parseWishCommand} from '../src/features/wishes-contract.mjs';
import {assertSupportedSchema, validateSchema} from '../src/protocol/contracts.mjs';
import {contractHttp, fixtureNow, roleDevice} from './support/arch-01-http.mjs';

const protocol = new URL('../../protocol/', import.meta.url);
const json = name => JSON.parse(readFileSync(new URL(name, protocol), 'utf8'));
const diarySchema = json('contracts/diary/read-current.schema.json');
const draftSchema = json('contracts/private-drafts/wire.schema.json');
const androidDraftSchema = json('contracts/private-drafts/android-content.schema.json');
const draftList = '/api/v2/private-drafts';
const diaryList = '/api/v2/entries';
const entryId = 'entry-fixture';
const entryPath = diaryList + '/' + entryId;
const fixtureDate = '2026-11-11';
const digest = value => createHash('sha256').update(value).digest('hex');

test('catalog contract keeps legacy bytes and gives the authenticated rich route its own ETag', async t => {
  const {request} = contractHttp(t);
  const plain = await request('GET', '/api/v2/catalogs');
  assert.equal(plain.status, 200);
  assert.equal(plain.bytes.toString(), '{"moods":[],"stickers":[]}');
  const rich = '/api/v2/catalogs?media=1', response = await request('GET', rich, {headers: {'if-none-match': plain.headers.etag}});
  assert.equal(response.status, 200);
  assert.deepEqual(response.body, {moods: [], stickers: [], catalogFormat: 1, catalogRevision: 1, stickerMedia: {}});
  const headers = {'if-none-match': response.headers.etag};
  assert.equal((await request('GET', rich, {headers})).status, 304);
  assert.equal((await request('GET', rich, {device: null, headers})).status, 401);
});

const errorLabel = response => {
  assert.deepEqual(Object.keys(response.body), ['code']);
  assert.equal(typeof response.body.code, 'string');
  return response.status + ':' + response.body.code;
};
const command = payload => ({
  operationId: 'operation-fixture',
  deviceId: 'device-a',
  datasetEpoch: 'epoch',
  expectedRevision: null,
  payload,
});
function entryCommand(fields = {}) {
  return {
    apiVersion: 2,
    ...command({
      entryId, date: fixtureDate, time: null, text: 'Synthetic entry', why: '',
      mood: null, moodOptionId: null, stickerId: null, favorite: false, memorial: false,
      photos: [], expectedOrderRevision: 0,
      ...fields,
    }),
  };
}

test('ARCH-01 schemas are supported by the existing backend validator', () => {
  const directory = new URL('contracts/', protocol);
  const schemas = readdirSync(directory, {recursive: true, withFileTypes: true})
    .filter(file => file.isFile() && file.name.endsWith('.schema.json'));
  assert.ok(schemas.length >= 3);
  for (const file of schemas) {
    const schema = JSON.parse(readFileSync(file.parentPath + '/' + file.name, 'utf8'));
    assertSupportedSchema(schema);
  }
});

test('ARCH-01 index references the definitions and fixture groups', () => {
  const {contracts, fixtures} = json('contracts/manifest.json');
  assert.ok(contracts.length > 0);
  assert.equal(new Set(contracts.map(contract => contract.id)).size, contracts.length);
  for (const {id, status, definition, schema} of contracts) {
    assert.ok(['ACTIVE', 'PARTIAL', 'PROPOSED', 'DEPRECATED'].includes(status), id);
    for (const path of [definition, schema].filter(Boolean)) {
      assert.ok(readFileSync(new URL('contracts/' + path, protocol)).length, id);
    }
  }
  assert.deepEqual(fixtures.filter(path => path.startsWith('../fixtures/arch-01/')).sort(),
    Object.keys(observers).map(group => '../fixtures/arch-01/' + group + '.json').sort());
  assert.equal(new Set(fixtures).size, fixtures.length);
  for (const path of fixtures) assert.ok(readFileSync(new URL('contracts/' + path, protocol)).length, path);
  const proposal = json('contracts/diary/pagination-proposal.json');
  assert.equal(proposal.status, 'PROPOSED');
  assert.equal(proposal.activeIn1050, false);
});

function validDraft(name, value) {
  const shape = draftSchema.$defs[name];
  assert.ok(shape, 'draft schema definition ' + name);
  assert.ok(validateSchema(shape, value, draftSchema), 'draft schema rejected ' + name);
}

async function draftObservation(input, t) {
  const {db, request} = contractHttp(t);
  const item = draftList + '/' + input.kind + '/' + input.draftId;
  const history = item + '/revisions';
  const device = roleDevice(input.role);
  for (const mutation of input.seed ?? []) {
    const seeded = await request('PUT', item, {body: mutation});
    assert.equal(seeded.status, 200, JSON.stringify(seeded.body));
  }
  switch (input.check) {
    case 'draft-put': {
      const response = await request('PUT', item, {device, body: input.mutation});
      if (response.status !== 200) return errorLabel(response);
      validDraft('mutation', input.mutation);
      validDraft('mutationReply', response.body);
      assert.equal(response.body.current.mutationId, input.expectedHead);
      assert.equal(response.body.current.sourceId, 'device-a');
      const content = response.body.current.content;
      if (content !== null) {
        const acceptedContent = validateSchema(androidDraftSchema, content);
        assert.equal(acceptedContent, Object.hasOwn(input.mutation.content, 'body'));
        if (acceptedContent) {
          const bodySchema = androidDraftSchema.$defs[input.kind === 'album-comments' ? 'albumComments' : input.kind];
          assert.ok(validateSchema(bodySchema, content.body, androidDraftSchema));
        }
      }
      const revisions = await request('GET', history, {device});
      assert.equal(revisions.status, 200);
      validDraft('historyPage', revisions.body);
      assert.equal(revisions.body.rows.length, input.expectedHistory);
      return 'accepted';
    }
    case 'draft-history':
    case 'draft-head': {
      const isHistory = input.check === 'draft-history';
      const url = (isHistory ? history : draftList) + '?after=' + input.after;
      const response = await request('GET', url, {device});
      if (response.status !== 200) return errorLabel(response);
      validDraft(isHistory ? 'historyPage' : 'headPage', response.body);
      assert.deepEqual(response.body.rows.map(row => row.mutationId), input.expectedMutations);
      assert.equal(response.body.cursor, response.body.rows.at(-1)?.seq ?? input.after);
      assert.ok(response.body.rows.every(row => row.seq > input.after));
      return 'accepted';
    }
    case 'draft-attachment': {
      const path = '/api/v2/private-draft-files/' + (input.sha256 ?? '0'.repeat(64));
      if (Object.hasOwn(input, 'contentLength')) {
        return errorLabel(await request('PUT', path, {device, headers: {'content-length': String(input.contentLength)}}));
      }
      const bytes = Buffer.from(input.text, 'utf8');
      const response = await request('PUT', path, {device, body: bytes});
      if (response.status !== 200) return errorLabel(response);
      validDraft('attachmentAck', response.body);
      assert.deepEqual(response.body, {sha256: input.sha256, bytes: bytes.length});
      const readDevice = roleDevice(input.readRole);
      const fetched = await request('GET', path, {device: readDevice});
      if (fetched.status !== 200) return errorLabel(fetched);
      assert.equal(fetched.headers['content-type'], 'application/octet-stream');
      assert.deepEqual(fetched.bytes, bytes);
      const head = await request('HEAD', path, {device: readDevice});
      assert.equal(head.status, 200);
      assert.equal(head.headers['content-length'], bytes.length);
      assert.equal(head.bytes.length, 0);
      return 'accepted';
    }
    case 'draft-submit': {
      const headers = {
        'x-private-draft-id': input.draftId,
        'x-private-draft-mutation': input.submitMutationId,
      };
      validDraft('submissionHeaders', headers);
      const submit = body => request('PUT', diaryList + '/' + body.payload.entryId,
        {device: body.deviceId, body, headers});
      const response = await submit(input.command);
      assert.equal(response.status, 200, JSON.stringify(response.body));
      assert.equal(response.body.replayed, false);
      const revisions = await request('GET', history);
      assert.equal(revisions.status, 200);
      validDraft('historyPage', revisions.body);
      const completed = revisions.body.rows.at(-1);
      assert.equal(completed.state, 'complete');
      assert.equal(completed.content, null);
      assert.deepEqual(completed.attachments, []);
      assert.equal(completed.parentMutationId, input.submitMutationId);
      assert.equal(completed.operationId, input.command.operationId);
      const receipt = await request('GET', '/api/v1/operations/' + input.command.operationId);
      assert.equal(receipt.status, 200);
      assert.deepEqual(receipt.body, {status: response.status, result: response.body.result});
      const replayed = input.replay ? await submit(input.replay) : null;
      assert.equal(db.prepare("SELECT count(*) AS count FROM entity_versions WHERE entity_type='entry'").get().count, 1);
      if (!replayed) return '200:complete';
      if (replayed.status !== 200) return errorLabel(replayed);
      assert.deepEqual(replayed.body, {...response.body, replayed: true});
      return '200:replayed';
    }
    default: assert.fail('Unknown draft check ' + input.check);
  }
}

function storeEntries(db, entries) {
  db.prepare('UPDATE diary SET payload=? WHERE id=?').run(JSON.stringify({entries}), 'couple-lab');
  const version = db.prepare('INSERT INTO entity_versions VALUES (?,?,?,?,?)');
  for (const row of entries) version.run('couple-lab', 'entry', row.id, row.revision, fixtureNow);
}

async function diaryObservation(input, t) {
  const {db, request} = contractHttp(t);
  switch (input.check) {
    case 'diary-list': {
      storeEntries(db, input.sourceEntries ?? input.response.entries);
      const result = await request('GET', diaryList + (input.query ?? ''));
      assert.equal(result.status, 200);
      assert.deepEqual(result.body, input.response);
      assert.ok(validateSchema(diarySchema, result.body));
      return 'accepted';
    }
    case 'diary-size': {
      const row = {id: 'size-entry', date: fixtureDate, text: '', revision: 1, orderRevision: 0};
      row.text = 'a'.repeat(input.utf8Bytes - Buffer.byteLength(JSON.stringify({entries: [row]})));
      storeEntries(db, [row]);
      const result = await request('GET', diaryList);
      assert.equal(result.status, 200);
      assert.equal(result.bytes.length, input.utf8Bytes);
      assert.equal(result.headers.etag, '"' + digest(result.bytes) + '"');
      return 'accepted';
    }
    case 'diary-etag': {
      storeEntries(db, input.response.entries);
      const result = await request('GET', diaryList, {headers: {'if-none-match': input.ifNoneMatch}});
      assert.equal(result.status, input.httpStatus);
      if (result.status === 304) {
        assert.equal(result.bytes.length, 0);
        assert.equal(result.headers.etag, input.ifNoneMatch);
      } else {
        assert.deepEqual(result.body, input.response);
        assert.notEqual(result.headers.etag, input.ifNoneMatch);
      }
      assert.equal(result.headers.etag, '"' + digest(JSON.stringify(input.response)) + '"');
      return String(result.status);
    }
    default: assert.fail('Unknown diary check ' + input.check);
  }
}

function verdict(action) {
  try {
    action();
    return 'accepted';
  } catch (error) {
    if (error.status === 400) return 'rejected';
    throw error;
  }
}

async function validationObservation(input, t) {
  const text = typeof input.text === 'string' ? input.text.repeat(input.repeat ?? 1) : input.text;
  switch (input.check) {
    case 'entry-fields': {
      const fields = {text};
      if (Object.hasOwn(input, 'why')) fields.why = input.why;
      if (Object.hasOwn(input, 'stickerId')) fields.stickerId = input.stickerId;
      if (input.includePhoto) fields.photos = [{attachmentId: 'attach-one', assetId: 'photo-one', sortOrder: 0}];
      return verdict(() => parseEntryV2(entryCommand(fields)));
    }
    case 'entry-mood': return verdict(() => parseEntryV2(entryCommand({mood: text})));
    case 'entry-wire': {
      const {request} = contractHttp(t);
      const text = input.text + input.trailingSpace.repeat(input.repeat ?? 1);
      const bytes = Buffer.from(input.wireTemplate.replace('@text@', text));
      assert.equal(bytes.length, input.utf8Bytes);
      // Prove the request is semantically valid before exercising the byte cap.
      const command = JSON.parse(bytes);
      parseEntryV2(command);
      const result = await request('PUT', diaryList + '/' + command.payload.entryId, {body: bytes});
      if (result.status === 200) return 'accepted';
      assert.equal(errorLabel(result), '413:REQUEST_TOO_LARGE');
      return 'rejected';
    }
    case 'note-text': return verdict(() => parseNoteCommand('PUT', 'note-fixture',
      command({noteId: 'note-fixture', content: text, stickerId: null, businessDate: fixtureDate})));
    case 'wish-text': return verdict(() => parseWishCommand('PUT', 'wish-fixture',
      command({wishId: 'wish-fixture', text, done: false, entryId: null})));
    case 'question-text': return verdict(() => questionText(text, 2000));
    case 'comment-text': return verdict(() => parseCommentCommand('POST', entryId,
      command({entryId, commentId: '00000000-0000-4000-8000-000000000001', content: text,
        stickerId: input.stickerId ?? null, moodOptionId: null})));
    default: assert.fail('Unknown validation check ' + input.check);
  }
}

function timeObservation(input) {
  switch (input.check) {
    case 'business-day': return businessDate(Date.parse(input.instant));
    case 'date': return realDate(input.value) ? 'accepted' : 'rejected';
    default: assert.fail('Unknown timestamp check ' + input.check);
  }
}

async function errorObservation(input, t) {
  const {db, request} = contractHttp(t, {
    schemaVersion: input.scenario === 'schema-upgrade' ? 18 : 19,
    maintenance: input.scenario === 'maintenance',
  });
  switch (input.scenario) {
    case 'unauthenticated': return errorLabel(await request('GET', diaryList, {device: null}));
    case 'forbidden': return errorLabel(await request('GET', draftList, {device: 'device-admin'}));
    case 'not-found': return errorLabel(await request('GET', draftList + '/diary/missing/revisions'));
    case 'revision': return errorLabel(await request('PUT', entryPath, {
      body: {...entryCommand(), expectedRevision: 1},
    }));
    case 'schema-upgrade': return errorLabel(await request('GET', draftList));
    case 'client-upgrade': return errorLabel(await request('PUT', '/api/v1/entries/' + entryId, {
      body: command({entryId, date: fixtureDate, text: 'Synthetic v1 entry'}),
    }));
    case 'invalid-entry': return errorLabel(await request('PUT', entryPath, {
      body: entryCommand({date: '2026-02-30'}),
    }));
    case 'too-large': return errorLabel(await request('PUT', entryPath, {
      headers: {'content-length': '32769'},
    }));
    case 'rate-limit':
      db.prepare('INSERT INTO login_attempts VALUES (?,?,?)').run('admin', 5, fixtureNow + 60_000);
      return errorLabel(await request('POST', '/api/v1/login', {
        device: null, body: {role: 'admin', password: 'synthetic'},
      }));
    case 'maintenance': return errorLabel(await request('GET', diaryList));
    default: assert.fail('Unknown error scenario ' + input.scenario);
  }
}

const observers = {
  'private-drafts': draftObservation,
  diary: diaryObservation,
  validation: validationObservation,
  timestamps: timeObservation,
  errors: errorObservation,
};
const ids = new Set();
for (const [group, observe] of Object.entries(observers)) {
  const {fixtures} = json('fixtures/arch-01/' + group + '.json');
  assert.ok(fixtures.length > 0, group + ' has no fixtures');
  for (const fixture of fixtures) {
    const {fixtureId, input, android, backend, status, expected} = fixture;
    assert.ok(typeof fixtureId === 'string' && !ids.has(fixtureId), 'duplicate or missing fixtureId');
    ids.add(fixtureId);
    assert.ok(['consistent', 'known-divergence', 'unverified'].includes(status), fixtureId);
    assert.ok(Object.hasOwn(fixture, 'expected') && fixture.notes && fixture.business, fixtureId);
    if (status === 'consistent') {
      assert.equal(typeof android, 'string', fixtureId);
      assert.equal(android, backend, fixtureId);
      assert.equal(expected, android, fixtureId);
    } else {
      assert.deepEqual(expected, {android, backend}, fixtureId);
    }
    if (status === 'known-divergence') {
      assert.ok(android !== null && backend !== null && android !== backend, fixtureId);
    }
    if (status === 'unverified') {
      assert.ok((android === null) !== (backend === null), fixtureId);
    }
    test(fixtureId, {skip: backend === null && 'No applicable HTTP response from Backend'}, async t => {
      assert.equal(await observe(input, t), backend);
    });
  }
}
