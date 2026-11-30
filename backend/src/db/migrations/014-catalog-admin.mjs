export const catalogDDL=`CREATE TABLE IF NOT EXISTS catalog_meta(id TEXT PRIMARY KEY CHECK(id='global'),revision INTEGER NOT NULL CHECK(revision>=1));
CREATE TABLE IF NOT EXISTS catalog_item_meta(kind TEXT NOT NULL CHECK(kind IN ('mood','sticker')),id TEXT NOT NULL,used INTEGER CHECK(used IS NULL OR used IN(0,1)),legacy_label TEXT,created_at TEXT,updated_at TEXT,source_json TEXT NOT NULL,PRIMARY KEY(kind,id));`;
const mark=(kind,expression)=>`UPDATE catalog_item_meta SET used=1 WHERE kind='${kind}' AND id IN (${expression});`;
function statements(table,row){
 if(table==='diary')return ['mood','sticker'].map(kind=>mark(kind,`SELECT json_extract(value,'$.${kind==='mood'?'moodOptionId':'stickerId'}') FROM json_each(${row}.payload,'$.entries')`)).join('\n');
 if(table==='entry_mood_assignments')return mark('mood',`SELECT ${row}.mood_id`);
 const column=table==='entity_history'||table==='entry_comment_history'?'snapshot_json':'payload_json';
 return ['mood','sticker'].map(kind=>{const field=kind==='mood'?'moodOptionId':'stickerId';return mark(kind,`SELECT json_extract(${row}.${column},'$.${field}') UNION SELECT json_extract(${row}.${column},'$.entry.${field}')`)}).join('\n');
}
export const catalogTriggerTables=['diary','entry_mood_assignments','entity_history','small_notes','entry_comments','entry_comment_history'];
export const catalogTriggerNames=catalogTriggerTables.flatMap(t=>['insert','update_old','update_new','delete'].map(e=>'catalog_used_'+t+'_'+e));
export const catalogTriggers=catalogTriggerTables.map(table=>[
 `CREATE TRIGGER IF NOT EXISTS catalog_used_${table}_insert AFTER INSERT ON ${table} BEGIN ${statements(table,'NEW')} END;`,
 `CREATE TRIGGER IF NOT EXISTS catalog_used_${table}_update_old BEFORE UPDATE ON ${table} BEGIN ${statements(table,'OLD')} END;`,
 `CREATE TRIGGER IF NOT EXISTS catalog_used_${table}_update_new AFTER UPDATE ON ${table} BEGIN ${statements(table,'NEW')} END;`,
 `CREATE TRIGGER IF NOT EXISTS catalog_used_${table}_delete BEFORE DELETE ON ${table} BEGIN ${statements(table,'OLD')} END;`
].join('\n')).join('\n');
const boolean=v=>v===true||v===1?1:v===false||v===0?0:null;
const text=v=>typeof v==='string'?v:null;
export function migrateCatalogs(db){return db.transaction(()=>{
 db.exec(catalogDDL);db.prepare("INSERT OR IGNORE INTO catalog_meta VALUES ('global',1)").run();
 const raw=db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get(),diary=raw?JSON.parse(raw.payload):{},copy=diary.entryMigration?.sourcePayload??{};
 for(const [kind,table,keys]of [['mood','entry_moods',['entryMoodOptions','entry_mood_options','entryMoods']],['sticker','stickers',['stickers']]]){
  const source=keys.flatMap(k=>[diary[k],copy[k]]).filter(Array.isArray).flat();
  for(const row of db.prepare('SELECT id FROM '+table).all()){
   const s=source.find(s=>s?.id===row.id),known=s??{};
   db.prepare('INSERT OR IGNORE INTO catalog_item_meta VALUES (?,?,?,?,?,?,?)').run(kind,row.id,boolean(known.hasBeenUsed??known.used),text(known.legacyLabel??known.legacy_label),text(known.createdAt??known.created_at),text(known.updatedAt??known.updated_at),JSON.stringify(known));
  }
 }
 // Backfill known references once and install monotonic guards. This never
 // rewrites a diary body, revision, source timestamp or monthly review token.
 for(const table of catalogTriggerTables){if(!db.prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?").get(table))continue;
  const columns=table==='diary'?'payload':table==='entry_mood_assignments'?'mood_id':table.endsWith('history')?'snapshot_json':'payload_json';
  for(const row of db.prepare('SELECT '+columns+' FROM '+table).all()){
   const values=table==='diary'?JSON.parse(row.payload).entries??[]:table==='entry_mood_assignments'?[{moodOptionId:row.mood_id}]:(()=>{const value=JSON.parse(row[columns]);return [value,value.entry].filter(Boolean)})();
   for(const value of values)for(const [kind,key]of [['mood','moodOptionId'],['sticker','stickerId']])if(typeof value[key]==='string')db.prepare('UPDATE catalog_item_meta SET used=1 WHERE kind=? AND id=?').run(kind,value[key]);
  }
 }
 db.exec(catalogTriggers);
 }).immediate()}
