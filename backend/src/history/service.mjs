import {authorize,fail} from '../auth/authorize.mjs';
import {ownerFor,assertNotPurged} from '../entries/queries.mjs';
import {publicHistorySnapshot} from './snapshot.mjs';

export function readHistory(db,ctx,id){const owner=ownerFor(db,id);if(!owner)fail(404,'NOT_FOUND');authorize(ctx,owner);assertNotPurged(db,id);return db.prepare('SELECT * FROM entity_history WHERE entity_id=? ORDER BY to_revision,history_id').all(id).map(h=>({historyId:h.history_id,fromRevision:h.from_revision,toRevision:h.to_revision,actorRole:h.actor_role,snapshot:publicHistorySnapshot(h.snapshot_json)}))}
