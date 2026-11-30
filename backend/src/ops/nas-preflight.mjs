import fs from 'node:fs';
import path from 'node:path';
import {createHash} from 'node:crypto';
import {checkDescriptor,noSymlink} from '../restore/descriptor.mjs';

const readJson=(file,code)=>{try{return JSON.parse(fs.readFileSync(file,'utf8'));}catch{throw Error(code);}};
function directory(file,code){
 try{if(!fs.lstatSync(file).isDirectory()||fs.lstatSync(file).isSymbolicLink())throw Error();fs.accessSync(file,fs.constants.R_OK);}
 catch{throw Error(code);}
}
export function inspectNasFiles({runtime='/runtime',publication='/publication',updates='/updates',expectedInstance}){
 if(!/^[a-f0-9]{12}$/.test(expectedInstance??''))throw Error('NAS_EXPECTED_INSTANCE_REQUIRED');
 directory(runtime,'NAS_RUNTIME_REQUIRED');directory(publication,'NAS_PUBLICATION_REQUIRED');directory(updates,'NAS_UPDATES_REQUIRED');
 for(const name of ['maintenance.json','backup-gate.json'])if(fs.existsSync(path.join(publication,name)))throw Error('NAS_MAINTENANCE_PRESENT');
 let pub;
 try{pub=checkDescriptor(readJson(noSymlink(publication,'current.json'),'NAS_PUBLICATION_INVALID'));}
 catch{throw Error('NAS_PUBLICATION_INVALID');}
 if(![24,27,28].includes(pub.schemaVersion))throw Error('NAS_SCHEMA_MISMATCH');
 const instance=createHash('sha256').update('heartdiary-data-instance:'+pub.datasetEpoch).digest('hex').slice(0,12);
 if(instance!==expectedInstance)throw Error('NAS_INSTANCE_MISMATCH');
 let credentials;
 try{credentials=readJson(noSymlink(publication,'bootstrap.json'),'NAS_BOOTSTRAP_INVALID');}
 catch{throw Error('NAS_BOOTSTRAP_INVALID');}
 if(!['peng','ping','admin'].every(role=>typeof credentials?.[role]==='string'&&credentials[role].length))throw Error('NAS_BOOTSTRAP_INVALID');
 let db;
 try{db=noSymlink(runtime,pub.dbRelativePath);if(!fs.statSync(db).isFile()||!fs.statSync(db).size)throw Error();fs.accessSync(db,fs.constants.R_OK);}
 catch{throw Error('NAS_DATABASE_REQUIRED');}
 try{directory(noSymlink(runtime,pub.mediaRelativePath),'NAS_MEDIA_REQUIRED');}
 catch{throw Error('NAS_MEDIA_REQUIRED');}
 return {instance,schemaVersion:pub.schemaVersion,publication:pub,database:db};
}

export async function checkNasRuntime(env=process.env){
 const result=inspectNasFiles({expectedInstance:env.HEART_DIARY_EXPECTED_INSTANCE});
 if(env.HEART_DIARY_REQUIRE_DEVICE_BINDING!=='1')throw Error('NAS_DEVICE_BINDING_REQUIRED');
 const {loadRuntimeConfig}=await import('../config/runtime.mjs');
 const config=loadRuntimeConfig(env);
 if(config.mode!=='managed'||!config.adminOrigin)throw Error('NAS_MANAGED_HTTPS_REQUIRED');
 const {validRecipient}=await import('../backup/archive.mjs');
 if(!validRecipient(config.backupRecipient))throw Error('NAS_BACKUP_RECIPIENT_REQUIRED');
 fs.accessSync('/runtime',fs.constants.W_OK);
 fs.accessSync(path.dirname(result.database),fs.constants.W_OK);
 fs.accessSync(path.join('/runtime',result.publication.mediaRelativePath),fs.constants.W_OK);
 const {default:Database}=await import('../db/sqlite.mjs');
 const db=new Database(result.database,{readonly:true,fileMustExist:true});
 try{
  const meta=db.prepare('SELECT root_id,schema_version FROM dataset_meta').all();
  if(meta.length!==1||meta[0].root_id!==result.publication.dataRootId||meta[0].schema_version!==result.schemaVersion)throw Error('NAS_DATABASE_IDENTITY_MISMATCH');
  if(db.pragma('quick_check',{simple:true})!=='ok'||db.pragma('foreign_key_check').length)throw Error('NAS_DATABASE_INTEGRITY_FAILED');
 }finally{db.close();}
 if(fs.existsSync('/updates/latest.json')){
  const {readAndroidManifest}=await import('../updates/android.mjs');
  await readAndroidManifest('/updates',config.adminOrigin);
 }
 return {instance:result.instance,schemaVersion:result.schemaVersion,ready:true};
}
