import {validDailyMoodRow} from '../../features/daily-moods-contract.mjs';
export const dailyMoodsDDL="CREATE TABLE IF NOT EXISTS daily_moods(id TEXT PRIMARY KEY,role TEXT NOT NULL CHECK(role IN ('peng','ping')),date TEXT NOT NULL,payload_json TEXT NOT NULL,revision INTEGER NOT NULL CHECK(revision>=1),deleted_at INTEGER,updated_at INTEGER NOT NULL,UNIQUE(role,date));";
// Only explicit daily_moods source rows are accepted; never derive a mood from diary.
export function convertDailyMoods({originalV57=[]}={}){
 if(!Array.isArray(originalV57))throw Error('UNSAFE_LEGACY_DAILY_MOODS');const ids=new Set(),slots=new Set(),rows=[];
 for(const source of originalV57){if(!source||typeof source!=='object'||Array.isArray(source))throw Error('UNSAFE_LEGACY_DAILY_MOODS');const n={...source,moodKey:source.mood_key??source.moodKey,createdAt:source.created_at??source.createdAt,updatedAt:source.updated_at??source.updatedAt,legacyMetadata:{...(source.legacyMetadata??{}),...source}},deleted=source.deleted_at??source.deletedAt??null;
 const row={id:n.id,role:n.role,date:n.date,payload_json:JSON.stringify(n),revision:source.revision??1,deleted_at:typeof deleted==='string'?Date.parse(deleted):deleted,updated_at:Date.parse(n.updatedAt)};
 if(!validDailyMoodRow(row)||ids.has(n.id)||slots.has(n.role+':'+n.date))throw Error('UNSAFE_LEGACY_DAILY_MOODS');ids.add(n.id);slots.add(n.role+':'+n.date);rows.push(row)}return rows;
}
export function migrateDailyMoods(db){db.transaction(()=>{db.exec(dailyMoodsDDL)})();}
