import fs from 'node:fs';import {fileIdentity,ensureDir} from './publish.mjs';
export function reconcileMedia(db,root){
 ensureDir(root+'/staging');ensureDir(root+'/originals');ensureDir(root+'/variants');
 const report=[];
 for(const i of db.prepare('SELECT i.*,a.relative_key,a.state asset_state FROM upload_intents i JOIN media_assets a ON a.asset_id=i.asset_id').all()){
  const original=root+'/'+i.relative_key,temp=root+'/'+i.temp_path;let state=i.state;
  if(fs.existsSync(original)){const f=fileIdentity(original);if(f.sha256!==i.expected_sha256||f.bytes!==i.expected_bytes)throw Error('ORIGINAL_INTEGRITY_FAILURE');state=i.asset_state==='verified'?'verified':'published'}
  else if(i.asset_state==='verified')throw Error('REFERENCED_ORIGINAL_MISSING');
  else if(fs.existsSync(temp)){const f=fileIdentity(temp);state=f.sha256===i.expected_sha256&&f.bytes===i.expected_bytes?'received':'interrupted'}
  else if(i.state==='receiving')state='interrupted';
  db.prepare('UPDATE upload_intents SET state=? WHERE upload_id=?').run(state,i.upload_id);
  report.push({assetId:i.asset_id,uploadId:i.upload_id,from:i.state,to:state,originalPresent:fs.existsSync(original),tempPresent:fs.existsSync(temp),action:'preserve; no physical original cleanup'});
 }
 return {items:report,unreferencedPolicy:'retain for reconciliation',physicalDeletion:false};
}
