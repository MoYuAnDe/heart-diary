import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import {startBusiness, publication, evidence} from './support/business-lab.mjs';
import {query, command as entryCommand, put as putEntry} from './support/entry-v2.mjs';

// HTTP audit only: a POST represents the client's explicit visibility claim.
// Actual text/bitmap visibility and page lifecycle are native-client guards.
test('1023 fresh comments and notes: GET is read-only; partner receipts are versioned, idempotent and fenced', async () => {
  assert.equal(publication.schemaVersion, 15);
  const lab = await startBusiness({managed: true});
  const audit = {complete: false, stages: [], requests: [], entities: []};
  const receiptPath = '/api/v2/read-receipts';
  const dbReceipts = () => query('SELECT * FROM read_receipts ORDER BY content_type,content_id,reader_role');
  const stage = name => audit.stages.push({name, receipts: dbReceipts()});
  const call = async (method, path, body, session) => {
    const response = await lab.request(method, path, body, session);
    audit.requests.push({method, path, status: response.status, code: response.data.code ?? null});
    return response;
  };
  const ok = response => {
    assert.equal(response.status, 200, JSON.stringify(response.data));
    return response.data;
  };
  const get = async (path, session) => ok(await call('GET', path, undefined, session));
  const post = (session, payload, envelope = lab.command(session, payload)) => call('POST', receiptPath, envelope, session);
  const visible = (items, notifications = []) => ({items, notifications});
  const item = (entity, revision = 1) => ({contentType: entity.type, contentId: entity.id, contentRevision: revision});
  const receiptsFor = async session => (await get(receiptPath, session)).readReceipts;
  try {
    const sessions = {};
    for (const role of ['peng', 'ping', 'admin']) sessions[role] = await lab.login(role);
    const parent = entryCommand(sessions.peng, {date: '2001-01-01', text: '1023 synthetic receipt parent'});
    ok(await putEntry(lab, sessions.peng, parent));
    const entryId = parent.payload.entryId;
    const commentList = '/api/v2/entries/' + entryId + '/comments';
    const today = (await get('/api/v2/small-notes', sessions.peng)).today;
    const entities = [];
    for (const role of ['peng', 'ping']) {
      const noteId = 'note:' + role + ':' + crypto.randomUUID();
      const note = {type: 'small_note', id: noteId, role, path: '/api/v2/small-notes/' + encodeURIComponent(noteId)};
      note.payload = {noteId, content: '1023 synthetic note ' + role, stickerId: null, businessDate: today};
      ok(await call('PUT', note.path, lab.command(sessions[role], note.payload), sessions[role]));
      const commentId = crypto.randomUUID();
      const comment = {type: 'entry_comment', id: commentId, role, path: '/api/v2/entry-comments/' + commentId};
      comment.payload = {entryId, content: '1023 synthetic comment ' + role, stickerId: null, moodOptionId: null};
      ok(await call('POST', commentList, lab.command(sessions[role], {...comment.payload, commentId}), sessions[role]));
      entities.push(note, comment);
    }
    audit.entities = entities.map(({type, id, role}) => ({type, id, role, entryId: type === 'entry_comment' ? entryId : null}));
    assert.deepEqual(dbReceipts(), [], 'fresh before-detail baseline must be unread');
    stage('fresh-before-any-content-detail-get');

    const details = new Map();
    const beforeGets = dbReceipts();
    for (const role of ['peng', 'ping', 'admin']) {
      const session = sessions[role];
      for (const path of ['/api/v2/small-notes', commentList, '/api/v2/entries', '/api/v2/entries/' + entryId, '/api/v2/home', '/api/v2/catalogs', receiptPath]) await get(path, session);
      if (role === 'admin') await get('/api/v2/admin/catalogs', session);
      else await get('/api/v2/notifications', session);
      for (const entity of entities) {
        const detail = await get(entity.path, session);
        assert.equal(detail.id, entity.id);
        assert.equal(detail.revision, 1);
        details.set(role + ':' + entity.id, detail);
      }
    }
    assert.deepEqual(dbReceipts(), beforeGets, 'list, detail, notification, author/admin and catalog GETs never write receipts');
    stage('all-role-list-detail-catalog-gets-remain-unread');

    for (const role of ['peng', 'ping']) {
      const own = entities.filter(entity => entity.role === role);
      assert.deepEqual(ok(await post(sessions[role], visible(own.map(entity => item(entity))))).result.readReceipts, []);
    }
    const pengEntities = entities.filter(entity => entity.role === 'peng');
    const guardPayload = visible(pengEntities.map(entity => item(entity)));
    for (const [session, envelope, status, code] of [
      [undefined, lab.command(sessions.ping, guardPayload), 401, 'UNAUTHENTICATED'],
      [sessions.admin, lab.command(sessions.admin, guardPayload), 403, 'FORBIDDEN'],
      [sessions.ping, {...lab.command(sessions.ping, guardPayload), deviceId: 'wrong-device'}, 403, 'DEVICE_MISMATCH'],
      [sessions.peng, lab.command(sessions.ping, guardPayload), 403, 'DEVICE_MISMATCH'],
      [sessions.ping, {...lab.command(sessions.ping, guardPayload), datasetEpoch: 'old-epoch'}, 409, 'DATASET_CHANGED'],
      [sessions.ping, {...lab.command(sessions.ping, guardPayload), expectedRevision: 1}, 400, 'INVALID_COMMAND'],
      [sessions.ping, lab.command(sessions.ping, visible([{...item(pengEntities[0]), contentType: 'entry'}])), 400, 'INVALID_NOTIFICATION'],
    ]) {
      const response = await call('POST', receiptPath, envelope, session);
      assert.equal(response.status, status);
      assert.equal(response.data.code, code);
    }
    for (const entity of pengEntities) {
      assert.deepEqual(ok(await post(sessions.ping, visible([item(entity, 2)]))).result.readReceipts, []);
      assert.deepEqual(ok(await post(sessions.ping, visible([{...item(entity), contentType: entity.type === 'small_note' ? 'entry_comment' : 'small_note'}]))).result.readReceipts, []);
    }
    assert.deepEqual(dbReceipts(), [], 'self, admin, identity, type and future-version guards must preserve unread baseline');

    // Reading a notification card is distinct from reading its content.
    const noteRef = details.get('ping:' + pengEntities[0].id).activityNotifications;
    assert.ok(noteRef.length > 0);
    const notificationOnly = ok(await call('POST', '/api/v2/notifications/read', lab.command(sessions.ping, {notifications: noteRef}), sessions.ping));
    assert.equal(notificationOnly.result.notificationReads.length, noteRef.length);
    assert.deepEqual(dbReceipts(), []);
    stage('guards-and-notification-card-ack-still-no-content-receipt');

    const firstReads = new Map();
    const notificationCountBeforeReads = query("SELECT count(*) n FROM notifications")[0].n;
    for (const entity of entities) {
      const readerRole = entity.role === 'peng' ? 'ping' : 'peng';
      const reader = sessions[readerRole];
      const detail = details.get(readerRole + ':' + entity.id);
      const payload = visible([item(entity, detail.revision)], detail.activityNotifications);
      const envelope = lab.command(reader, payload);
      const result = ok(await post(reader, payload, envelope));
      assert.equal(result.replayed, false);
      assert.equal(result.result.readReceipts.length, 1);
      const receipt = result.result.readReceipts[0];
      assert.equal(receipt.contentType, entity.type);
      assert.equal(receipt.contentId, entity.id);
      assert.equal(receipt.contentRevision, 1);
      assert.equal(receipt.readerRole, readerRole);
      assert.ok(Number.isFinite(Date.parse(receipt.readAt)));
      firstReads.set(entity.id, {readerRole, envelope, result, receipt});
      const replay = ok(await post(reader, payload, envelope));
      assert.equal(replay.replayed, true);
      assert.deepEqual(replay.result, result.result);
      const repeated = ok(await post(reader, payload));
      assert.deepEqual(repeated.result.readReceipts, [receipt], 'new operation for same version preserves identity and time');
    }
    assert.equal(dbReceipts().length, 4);
    audit.notificationCountBeforeReads=notificationCountBeforeReads;
    audit.notificationCountAfterReadRepeats=query("SELECT count(*) n FROM notifications")[0].n;
    assert.equal(audit.notificationCountAfterReadRepeats, notificationCountBeforeReads, "explicit or repeated content reads never create duplicate notifications");
    for (const role of ['peng', 'ping']) {
      const ownIds = entities.filter(entity => entity.role === role).map(entity => entity.id).sort();
      assert.deepEqual((await receiptsFor(sessions[role])).map(receipt => receipt.contentId).sort(), ownIds, 'author sees only receipts for own content');
    }
    assert.equal((await receiptsFor(sessions.admin)).length, 4, 'admin can inspect real couple receipts without producing one');
    stage('both-directions-explicit-current-version-post');

    for (const entity of entities) {
      const changed = {...entity.payload, content: entity.payload.content + ' revision two'};
      ok(await call('PUT', entity.path, lab.command(sessions[entity.role], changed, 1), sessions[entity.role]));
    }
    const afterEdits = dbReceipts();
    assert.equal(afterEdits.length, 2, 'comment edits invalidate receipts; note edits preserve old-version history');
    assert.ok(afterEdits.every(receipt => receipt.content_type === 'small_note' && receipt.content_revision === 1));
    for (const entity of entities) {
      const {readerRole} = firstReads.get(entity.id);
      const reader = sessions[readerRole];
      assert.deepEqual(ok(await post(reader, visible([item(entity, 1)]))).result.readReceipts, []);
      const detail = await get(entity.path, reader);
      assert.equal(detail.revision, 2);
    }
    assert.deepEqual(dbReceipts(), afterEdits, 'old-version posts and updated detail GETs cannot silently refresh receipt versions');
    stage('edits-and-stale-version-refusal');
    for (const entity of entities) {
      const first = firstReads.get(entity.id);
      const reader = sessions[first.readerRole];
      const current = ok(await post(reader, visible([item(entity, 2)]))).result.readReceipts[0];
      assert.equal(current.contentRevision, 2);
      if (entity.type === 'small_note') assert.equal(current.id, first.receipt.id);
      const beforeReplay = dbReceipts();
      const oldReplay = ok(await post(reader, first.envelope.payload, first.envelope));
      assert.equal(oldReplay.replayed, true);
      assert.deepEqual(oldReplay.result, first.result.result, 'old exact operation replays its frozen result');
      assert.deepEqual(dbReceipts(), beforeReplay, 'frozen old result must not downgrade current persisted receipt');
      const mismatch = await post(reader, visible([item(entity, 2)]), {...first.envelope, payload: visible([item(entity, 2)])});
      assert.equal(mismatch.status, 409);
      assert.equal(mismatch.data.code, 'IDEMPOTENCY_MISMATCH');
      assert.deepEqual(dbReceipts(), beforeReplay);
      const operation = await get('/api/v1/operations/' + first.envelope.operationId, reader);
      assert.deepEqual(operation.result, first.result.result);
      assert.equal((await call('GET', '/api/v1/operations/' + first.envelope.operationId, undefined, sessions[entity.role])).status, 404);
    }
    assert.equal(dbReceipts().length, 4);
    assert.ok(dbReceipts().every(receipt => receipt.content_revision === 2));
    stage('current-reread-and-immutable-old-operation-replay');

    const note = entities.find(entity => entity.type === 'small_note' && entity.role === 'peng');
    const comment = entities.find(entity => entity.type === 'entry_comment' && entity.role === 'peng');
    ok(await call('DELETE', note.path, lab.command(sessions.admin, {noteId: note.id}, 2), sessions.admin));
    ok(await call('DELETE', comment.path, lab.command(sessions.peng, {entryId, confirm: '这个操作无法撤销。'}, 2), sessions.peng));
    for (const entity of [note, comment]) {
      const tombstone = await get(entity.path, sessions.ping);
      assert.equal(tombstone.content, null);
      assert.ok(tombstone.deletedAt);
      for (const revision of [2, 3]) assert.deepEqual(ok(await post(sessions.ping, visible([item(entity, revision)]))).result.readReceipts, []);
      assert.equal(dbReceipts().some(receipt => receipt.content_id === entity.id), false);
    }
    stage('deleted-note-and-comment-refuse-new-receipts');

    const survivingComment = entities.find(entity => entity.type === 'entry_comment' && entity.role === 'ping');
    ok(await call('DELETE', '/api/v1/entries/' + entryId, lab.command(sessions.peng, {entryId}, 1), sessions.peng));
    assert.equal((await call('GET', '/api/v2/entries/' + entryId, undefined, sessions.peng)).status, 404);
    for (const path of [commentList, survivingComment.path]) {
      const response = await call('GET', path, undefined, sessions.peng);
      assert.equal(response.status, 409);
      assert.equal(response.data.code, 'ENTRY_DELETED');
    }
    const afterParentDeleted = dbReceipts();
    assert.equal(afterParentDeleted.some(receipt => receipt.content_type === 'entry_comment'), false);
    assert.deepEqual(ok(await post(sessions.peng, visible([item(survivingComment, 2)]))).result.readReceipts, []);
    assert.deepEqual(dbReceipts(), afterParentDeleted);
    stage('unreadable-deleted-parent-blocks-comment-receipt');

    // Restore permits current surviving content; it never revives a deleted child.
    ok(await call('POST', '/api/v1/entries/' + entryId + '/restore', lab.command(sessions.peng, {entryId}, 2), sessions.peng));
    assert.equal((await get(commentList, sessions.peng)).comments.some(row => row.id === comment.id), false);
    assert.deepEqual(ok(await post(sessions.ping, visible([item(comment, 3)]))).result.readReceipts, []);
    const freshRead = visible([item(survivingComment, 2)]);
    const rollbackEnvelope = lab.command(sessions.peng, freshRead);
    await lab.control('failTransaction');
    const rollback = await post(sessions.peng, freshRead, rollbackEnvelope);
    assert.equal(rollback.status, 503);
    assert.equal(rollback.data.code, 'TRANSACTION_ABORTED');
    assert.deepEqual(dbReceipts(), afterParentDeleted);
    assert.equal((await call('GET', '/api/v1/operations/' + rollbackEnvelope.operationId, undefined, sessions.peng)).status, 404);
    assert.equal(ok(await post(sessions.peng, freshRead, rollbackEnvelope)).result.readReceipts[0].contentRevision, 2);
    stage('restore-surviving-child-and-atomic-receipt-retry');

    // Revoking the same device session must fence an otherwise replayable request.
    const staleSession = sessions.ping;
    const staleOperation = firstReads.get(note.id).envelope;
    sessions.ping = await lab.login('ping', staleSession);
    const beforeRevokedReplay = dbReceipts();
    const revoked = await call('POST', receiptPath, staleOperation, staleSession);
    assert.equal(revoked.status, 401);
    assert.equal(revoked.data.code, 'UNAUTHENTICATED');
    assert.deepEqual(dbReceipts(), beforeRevokedReplay);
    stage('revoked-session-cannot-replay');
    audit.complete = true;
  } finally {
    evidence('receipt-audit-1023', audit);
    await lab.stop();
  }
});
