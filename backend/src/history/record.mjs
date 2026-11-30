import {randomUUID} from 'node:crypto';

// Called within the same transaction as the entry mutation and its receipt.
export function recordHistory(db, ctx, before, links, fromRevision, toRevision, operationId, now, deleted = false) {
  if (!before) return null;
  const historyId = randomUUID();
  const snapshot = JSON.stringify({entry: before, links, deleted});
  db.prepare('INSERT INTO entity_history VALUES (?,?,?,?,?,?,?,?,?,?)')
    .run(historyId, 'couple-lab', 'entry', before.id, fromRevision, toRevision, ctx.role, operationId, now, snapshot);
  for (const assetId of new Set(links.map(link => link.asset_id))) {
    db.prepare('INSERT INTO history_media VALUES (?,?)').run(historyId, assetId);
  }
  return historyId;
}
