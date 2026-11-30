import {publicEntry} from '../entries/projection.mjs';

export function decodeSnapshot(value) {
  const parsed = JSON.parse(value);
  return parsed.entry ? parsed : {entry: parsed, links: [], deleted: false};
}

export function publicHistorySnapshot(value) {
  const snapshot = decodeSnapshot(value);
  return {...snapshot, entry: publicEntry(snapshot.entry)};
}
