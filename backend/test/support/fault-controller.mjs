export const FAULT_NAMES=Object.freeze([...Array.from({length:10},(_,i)=>`C02-F${String(i+1).padStart(2,'0')}`),'media.temp-synced','media.published','media.db-committed','response.held','viewer.force-preview']);
export function createFaultController(enabled){
 const paused=new Map();
 function check(name){if(!enabled)throw new Error('FAULTS_DISABLED');if(!FAULT_NAMES.includes(name))throw new Error('UNKNOWN_FAULT')}
 return {
  pauseAt(name){check(name);if(paused.has(name))throw new Error('FAULT_ALREADY_PAUSED');let release;const waiting=new Promise(resolve=>{release=resolve});paused.set(name,{waiting,release});return waiting},
  release(name){check(name);const entry=paused.get(name);if(!entry)throw new Error('FAULT_NOT_PAUSED');paused.delete(name);entry.release()},
  waitFor(name){return paused.get(name)?.waiting??Promise.resolve()}
 };
}
