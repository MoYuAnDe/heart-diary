import {readFileSync} from 'node:fs';

export const paginationFixtures = JSON.parse(readFileSync(
  new URL('../../../protocol/fixtures/arch-02/diary-pagination.json', import.meta.url), 'utf8',
));

export function seedPagination(db, seed, now) {
  db.transaction(() => {
    db.prepare('UPDATE diary SET payload=?,version=version+1 WHERE id=?')
      .run(JSON.stringify({entries: seed.entries}), 'couple-lab');
    const version = db.prepare('INSERT INTO entity_versions VALUES (?,?,?,?,?)');
    for (const row of seed.entries) version.run('couple-lab', 'entry', row.id, row.revision, now);
    const history = db.prepare('INSERT INTO entity_history VALUES (?,?,?,?,?,?,?,?,?,?)');
    const byId = new Map(seed.entries.map(entry => [entry.id, entry]));
    for (const row of seed.history ?? []) {
      const entry = {...byId.get(row.entryId), text: row.text};
      history.run(row.historyId, 'couple-lab', 'entry', row.entryId, row.fromRevision, row.toRevision,
        row.actorRole, 'operation-' + row.historyId, now, JSON.stringify({entry, links: [], deleted: row.deleted}));
    }
    const mood = db.prepare('INSERT INTO daily_moods VALUES (?,?,?,?,1,NULL,?)');
    for (const date of seed.moodOnlyDates ?? []) {
      mood.run('mood-' + date, 'peng', date, JSON.stringify({
        id: 'mood-' + date, role: 'peng', date, moodKey: 'calm', emoji: '😌',
      }), now);
    }
    const note = db.prepare('INSERT INTO small_notes VALUES (?,?,1,NULL,?)');
    for (const date of seed.noteOnlyDates ?? []) {
      note.run('note-' + date, JSON.stringify({
        id: 'note-' + date, date, role: 'ping', content: '合成小纸条', sequence: 1,
        createdAt: new Date(now).toISOString(),
      }), now);
    }
  })();
}
