import {idValid} from '../../auth/authorize.mjs';
export const wishesDDL=`CREATE TABLE IF NOT EXISTS wishes(id TEXT PRIMARY KEY,payload_json TEXT NOT NULL,revision INTEGER NOT NULL CHECK(revision>=1),deleted_at INTEGER,updated_at INTEGER NOT NULL);`;
export function migrateWishes(db){
 if(db.prepare("SELECT 1 FROM sqlite_master WHERE type='table' AND name='wishes'").get())return;
 db.transaction(()=>{db.exec(wishesDDL);const diary=db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get(),payload=diary?JSON.parse(diary.payload):{},wishes=payload.wishes??[];if(!Array.isArray(wishes))throw Error('UNSAFE_LEGACY_WISHES');const insert=db.prepare('INSERT INTO wishes VALUES (?,?,1,NULL,0)');
 for(const [legacyOrder,source]of wishes.entries()){
  if(!source||typeof source!=='object'||Array.isArray(source)||!idValid(source.id))throw Error('UNSAFE_LEGACY_WISHES');
  const known=['id','text','done','entry','addedBy','completedByRole','completedAt','sample'],legacyMetadata=Object.fromEntries(Object.entries(source).filter(([k])=>!known.includes(k)));const value={...Object.fromEntries(known.filter(k=>Object.hasOwn(source,k)).map(k=>[k,source[k]])),legacyOrder,legacyMetadata};insert.run(source.id,JSON.stringify(value));
 }
 })();
}
