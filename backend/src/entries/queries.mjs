import {fail} from '../auth/authorize.mjs';

export function readEntries(db) {
  return JSON.parse(db.prepare('SELECT payload FROM diary WHERE id=?').get('couple-lab').payload).entries;
}

export function findActiveEntry(db, id) {
  return readEntries(db).find(entry => entry.id === id);
}

export function ownerFor(db, id) {
  const entry = findActiveEntry(db, id);
  return entry?.owner_role ?? db.prepare('SELECT owner_role FROM tombstones WHERE entity_id=? AND restored_revision IS NULL').get(id)?.owner_role;
}

// The entity type is the durable purge marker, including in restored backups.
export function purgeMarker(db, id) {
  return db.prepare("SELECT * FROM entity_versions WHERE couple_id='couple-lab' AND entity_type='entry_purge' AND entity_id=?").get(id);
}

export function assertNotPurged(db, id) {
  if (purgeMarker(db, id)) fail(409, 'ENTRY_PURGED');
}
