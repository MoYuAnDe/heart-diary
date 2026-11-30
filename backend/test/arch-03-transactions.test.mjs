import assert from 'node:assert/strict';
import test from 'node:test';
import {readComment, readComments, readCommentHistory, executeCommentCommand} from '../src/features/comments.mjs';
import {commentIdValid} from '../src/features/comments-contract.mjs';
import {readWishes, readWish, readWishEntries, executeWishCommand} from '../src/features/wishes.mjs';
import {contractHttp} from './support/arch-01-http.mjs';

const entryId = 'linked-entry';
const entryPath = '/api/v2/entries/' + entryId;
const trashPath = '/api/v1/entries/' + entryId;
const wishId = 'linked-wish';
const wishPath = '/api/v2/wishes/' + wishId;
const commentId = '6a77e698-e442-4d75-983e-2f6ad60278d5';
const commentPath = '/api/v2/entry-comments/' + commentId;
const confirm = '这个操作无法撤销。';
const peng = 'device-a', ping = 'device-c';
const services = {readComment, readComments, readCommentHistory, executeCommentCommand, commentIdValid,
  readWishes, readWish, readWishEntries, executeWishCommand};

const envelope = (operationId, expectedRevision, payload, deviceId = peng) =>
  ({operationId, deviceId, datasetEpoch: 'epoch', expectedRevision, payload});
const entryFields = {entryId, date: '2026-11-11', time: '14:32', text: '合成日记 📝', why: '',
  mood: null, moodOptionId: null, stickerId: null, favorite: false, memorial: false, photos: [], expectedOrderRevision: 0};
const wishFields = {wishId, text: '合成愿望', done: true, entryId};
const commentFields = {entryId, content: '合成留言', stickerId: null, moodOptionId: null};
const erase = envelope('trash-entry', 2, {entryId});
const recover = envelope('restore-entry', 3, {entryId});

async function setup(t, extra = {}) {
  const {db, request} = contractHttp(t, {services: {...services, ...extra}});
  async function call(method, path, body, device = peng, status = 200) {
    const reply = await request(method, path, {body, device});
    assert.equal(reply.status, status, method + ' ' + path + ' ' + JSON.stringify(reply.body));
    return reply.body;
  }
  await call('PUT', entryPath, {apiVersion: 2, ...envelope('create-entry', null, entryFields)});
  await call('PUT', entryPath, {apiVersion: 2, ...envelope('edit-entry', 1, {...entryFields, text: '修改后的合成日记', expectedOrderRevision: 1})});
  await call('PUT', wishPath, envelope('create-wish', null, wishFields));
  await call('POST', entryPath + '/comments', envelope('create-comment', null, {...commentFields, commentId}, ping), ping);
  return {db, call};
}

function state(db) {
  const tables = ['diary', 'entity_versions', 'entity_history', 'history_media', 'media_links',
    'entry_photos', 'entry_orders', 'tombstones', 'wishes', 'entry_comments',
    'entry_comment_history', 'notifications', 'read_receipts', 'change_log', 'operation_receipts'];
  return Object.fromEntries(tables.map(table => [table, db.prepare('SELECT * FROM ' + table + ' ORDER BY rowid').all()]));
}

for (const [step, statement] of [
  ['history insert', 'BEFORE INSERT ON entity_history'],
  ['wish unlink', 'BEFORE UPDATE ON wishes'],
  ['receipt insert', 'BEFORE INSERT ON operation_receipts'],
]) {
  test('trash rolls back diary, history, wish and receipt on ' + step, async t => {
    const {db, call} = await setup(t);
    const before = state(db);
    db.exec("CREATE TEMP TRIGGER fail_trash " + statement + " BEGIN SELECT RAISE(ABORT, 'ARCH03 fault'); END");
    await call('DELETE', trashPath, erase, peng, 503);
    assert.deepEqual(state(db), before);
    assert.equal((await call('GET', '/api/v1/operations/' + erase.operationId, undefined, peng, 404)).code, 'NOT_FOUND');
    db.exec('DROP TRIGGER fail_trash');
    const receipt = await call('DELETE', trashPath, erase);
    assert.equal(receipt.result.revision, 3);
    const after = await call('GET', wishPath);
    assert.equal(after.entryAvailable, false);
    assert.equal(after.revision, 2);
    const replay = await call('DELETE', trashPath, erase);
    assert.equal(replay.replayed, true);
    assert.deepEqual(replay.result, receipt.result);
    assert.deepEqual(await call('GET', wishPath), after);
    const event = db.prepare("SELECT operation_id,event_type FROM change_log WHERE entity_id=? AND event_type='entry.unlinked'").get(wishId);
    assert.equal(event.operation_id, erase.operationId);
  });
}

test('restore rolls back when its receipt cannot be written', async t => {
  const {db, call} = await setup(t);
  await call('DELETE', trashPath, erase);
  const before = state(db);
  db.exec("CREATE TEMP TRIGGER fail_restore BEFORE INSERT ON operation_receipts BEGIN SELECT RAISE(ABORT, 'ARCH03 fault'); END");
  await call('POST', trashPath + '/restore', recover, peng, 503);
  assert.deepEqual(state(db), before);
  db.exec('DROP TRIGGER fail_restore');
  assert.equal((await call('POST', trashPath + '/restore', recover)).result.revision, 4);
  assert.equal((await call('GET', wishPath)).entryAvailable, false);
  assert.equal((await call('GET', entryPath)).text, '修改后的合成日记');
});

test('real routes retain comment permissions, history and wish links across trash and restore', async t => {
  const {db, call} = await setup(t);
  const edit = envelope('edit-comment', 1, {...commentFields, content: '修改留言'}, ping);
  assert.equal((await call('PUT', commentPath, {...edit, deviceId: peng}, peng, 403)).code, 'FORBIDDEN');
  await call('PUT', commentPath, edit, ping);
  assert.equal((await call('GET', commentPath + '/history', undefined, ping, 403)).code, 'FORBIDDEN');
  assert.equal((await call('GET', commentPath + '/history')).history[0].snapshot.content, '合成留言');
  await call('PUT', wishPath, envelope('remove-link', 1, {...wishFields, entryId: null}));
  await call('PUT', wishPath, envelope('relink', 2, {...wishFields, text: '修改愿望'}));
  const linked = await call('GET', wishPath);
  assert.equal(linked.entrySummary.text, '修改后的合成日记');
  assert.equal((await call('DELETE', trashPath, {...erase, deviceId: ping}, ping, 403)).code, 'FORBIDDEN');
  await call('DELETE', trashPath, erase);
  assert.equal((await call('GET', entryPath + '/comments', undefined, ping, 409)).code, 'ENTRY_DELETED');
  assert.equal((await call('GET', '/api/v1/trash')).entries[0].id, entryId);
  assert.deepEqual((await call('GET', '/api/v1/trash', undefined, ping)).entries, []);
  const unlinked = await call('GET', wishPath);
  assert.equal(Object.hasOwn(unlinked, 'entry'), false);
  assert.equal(unlinked.revision, linked.revision + 1);
  for (const field of ['done', 'completedAt', 'completedByRole', 'legacyOrder']) assert.equal(unlinked[field], linked[field]);
  await call('POST', trashPath + '/restore', recover);
  assert.deepEqual(await call('GET', wishPath), unlinked);
  assert.equal((await call('GET', entryPath + '/comments')).comments[0].content, '修改留言');
  const {history} = await call('GET', trashPath + '/history');
  assert.deepEqual(history.map(item => [item.fromRevision, item.toRevision, item.snapshot.deleted]), [[1, 2, false], [2, 3, false], [3, 4, true]]);
  const v3 = await call('GET', entryPath.replace('/v2/', '/v3/') + '/history/' + history[0].historyId);
  assert.deepEqual(v3, history[0]);
  await call('DELETE', commentPath, envelope('delete-comment', 2, {entryId, confirm}, ping), ping);
  assert.deepEqual((await call('GET', entryPath + '/comments')).comments, []);
  assert.equal(db.prepare("SELECT count(*) n FROM entity_history WHERE entity_type='wish'").get().n, 0);
});

test('purge unlinks the legacy association on a deleted wish without adding an unlink audit event', async t => {
  const {db, call} = await setup(t);
  await call('DELETE', wishPath, envelope('delete-wish', 1, {wishId}));
  await call('DELETE', trashPath, erase);
  const prior = await call('GET', wishPath);
  assert.equal(prior.entry, entryId);
  const body = envelope('purge-entry', 3, {entryId, confirm});
  const before = state(db);
  db.exec("CREATE TEMP TRIGGER fail_purge BEFORE UPDATE ON wishes BEGIN SELECT RAISE(ABORT, 'ARCH03 fault'); END");
  await call('POST', trashPath + '/purge', body, peng, 503);
  assert.deepEqual(state(db), before);
  db.exec('DROP TRIGGER fail_purge');
  assert.equal((await call('POST', trashPath + '/purge', body)).result.purged, true);
  const after = await call('GET', wishPath);
  assert.equal(after.deletedAt, prior.deletedAt);
  assert.equal(after.revision, prior.revision + 1);
  assert.equal(Object.hasOwn(after, 'entry'), false);
  assert.equal(db.prepare("SELECT count(*) n FROM change_log WHERE entity_id=? AND event_type='entry.unlinked'").get(wishId).n, 0);
});
