// Entry commands own the transaction. Keep the existing audit difference
// between unlinking an active wish and removing a deleted wish's old reference.
export function unlinkWishes(db, entryId, operationId, now) {
  for (const row of db.prepare('SELECT * FROM wishes WHERE deleted_at IS NULL').all()) {
    const wish = JSON.parse(row.payload_json);
    if (wish.entry !== entryId) continue;
    delete wish.entry;
    const revision = row.revision + 1;
    db.prepare('UPDATE wishes SET payload_json=?,revision=?,updated_at=? WHERE id=?')
      .run(JSON.stringify(wish), revision, now, row.id);
    db.prepare('INSERT INTO change_log(entity_type,entity_id,revision,operation_id,event_type,at) VALUES (?,?,?,?,?,?)')
      .run('wish', row.id, revision, operationId, 'entry.unlinked', now);
  }
}

export function unlinkDeletedWishes(db, entryId, now) {
  for (const row of db.prepare('SELECT * FROM wishes WHERE deleted_at IS NOT NULL').all()) {
    const wish = JSON.parse(row.payload_json);
    if (wish.entry !== entryId) continue;
    delete wish.entry;
    db.prepare('UPDATE wishes SET payload_json=?,revision=revision+1,updated_at=? WHERE id=?')
      .run(JSON.stringify(wish), now, row.id);
  }
}
