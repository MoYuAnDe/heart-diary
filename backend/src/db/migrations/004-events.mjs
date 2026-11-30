import {idValid} from '../../auth/authorize.mjs';
export const eventsDDL=`CREATE TABLE IF NOT EXISTS events(id TEXT PRIMARY KEY,payload_json TEXT NOT NULL,revision INTEGER NOT NULL CHECK(revision>=1),deleted_at INTEGER,updated_at INTEGER NOT NULL);`;
export function migrateEvents(db){
 // Existing table means the one-time upgrade already completed; reads never reimport payload.
 if(db.prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name='events'").get())return;
 db.transaction(()=>{db.exec(eventsDDL);const diary=db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get();const payload=diary?JSON.parse(diary.payload):{},events=payload.events??[];if(!Array.isArray(events))throw Error('UNSAFE_LEGACY_EVENTS');const insert=db.prepare('INSERT INTO events VALUES (?,?,1,NULL,0)');
 for(const [legacyOrder,source]of events.entries()){
  if(!source||typeof source!=='object'||Array.isArray(source)||!idValid(source.id))throw Error('UNSAFE_LEGACY_EVENTS');
  const known=['id','title','date','annual','meeting','endDate','sample'],legacyMetadata=Object.fromEntries(Object.entries(source).filter(([k])=>!known.includes(k)));const value={...Object.fromEntries(known.filter(k=>Object.hasOwn(source,k)).map(k=>[k,source[k]])),legacyOrder,legacyMetadata};insert.run(source.id,JSON.stringify(value));
 }
 })();
}
