import assert from 'node:assert/strict';
import test from 'node:test';
import Database from 'better-sqlite3';
import {readNotes} from '../src/features/notes.mjs';

test('a story date has its own note pages, in history order even after deleting the anchor', () => {
  const db = new Database(':memory:');
  try {
    db.exec('CREATE TABLE small_notes(id TEXT PRIMARY KEY,payload_json TEXT,revision INTEGER,deleted_at INTEGER,updated_at INTEGER)');
    const insert = db.prepare('INSERT INTO small_notes VALUES (?,?,1,NULL,0)');
    const day = '2026-11-08';
    const at = Date.parse('2026-11-08T16:01:00Z');
    for (let i = 0; i < 24; i++) {
      const role = i % 2 ? 'ping' : 'peng';
      const id = `note:${role}:00000000-0000-4000-8000-${String(i).padStart(12, '0')}`;
      insert.run(id, JSON.stringify({id, date: i === 22 ? '2026-11-09' : i === 23 ? '2026-11-07' : day, role, sequence: i, content: `纸条 ${i}`, createdAt: '2026-11-08T03:00:00Z', updatedAt: '2026-11-08T03:00:00Z', stickerId: null}));
    }
    const peng = {role:'peng'}, ping = {role:'ping'};
    const first = readNotes(db, peng, at, null, day);
    assert.equal(first.date, day);
    assert.equal(first.today, '2026-11-09');
    assert.deepEqual(first.notes.map(n => n.sequence), Array.from({length:20}, (_, i) => 21 - i));
    db.prepare('UPDATE small_notes SET deleted_at=1 WHERE id=?').run(first.notes.at(-1).id);
    const second = readNotes(db, ping, at, first.nextCursor, day);
    assert.deepEqual(second.notes.map(n => n.sequence), [1, 0]);
    assert.equal(second.nextCursor, null);
    assert.throws(() => readNotes(db, ping, at, first.nextCursor, '2026-11-07'), e => e.status === 409);
    assert.throws(() => readNotes(db, peng, at, null, '2026-02-30'), e => e.status === 400);
    assert.equal(readNotes(db, peng, at).notes[0].sequence, 22);
    assert.deepEqual(readNotes(db, ping, at, null, '2026-11-06').notes, []);
  } finally { db.close(); }
});
