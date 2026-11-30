import {monthlyDDL,monthlyTriggers,monthlyTriggerNames} from '../../features/monthly-schema.mjs';
import {importMonthlyMemories} from '../../import/monthly-memories.mjs';
export {monthlyDDL,monthlyTriggers};
export function migrateMonthly(db){
 return db.transaction(()=>{
 db.exec(monthlyDDL);
 if((db.prepare('SELECT schema_version FROM dataset_meta').get()?.schema_version??0)<14){const root=db.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get();if(root)importMonthlyMemories(db,JSON.parse(root.payload));}
 for(const name of monthlyTriggerNames)db.exec(`DROP TRIGGER IF EXISTS ${name}`);
 db.exec(monthlyTriggers);
 }).immediate();
}
