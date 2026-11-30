import fs from 'node:fs';
import {identity} from '../backup/verify.mjs';
import {syncDir} from '../media/publish.mjs';

export function snapshotCorruptDescriptor(base,id){
 if(!/^preserve-[a-f0-9-]{36}$/.test(id))throw Error('PRESERVATION_INVALID');
 const parent=base+'/control/corrupt-preservations';fs.mkdirSync(parent,{recursive:true,mode:0o700});
 if(fs.lstatSync(parent).isSymbolicLink())throw Error('PRESERVATION_INVALID');
 fs.chmodSync(parent,0o700);const dir=parent+'/'+id;fs.mkdirSync(dir,{mode:0o700});
 const relativePath='control/corrupt-preservations/'+id+'/current.json',file=base+'/'+relativePath;
 fs.copyFileSync(base+'/control/current.json',file,fs.constants.COPYFILE_EXCL);fs.chmodSync(file,0o600);
 const fd=fs.openSync(file,'r');try{fs.fsyncSync(fd)}finally{fs.closeSync(fd)}syncDir(dir);syncDir(parent);syncDir(base+'/control');
 return{relativePath,...identity(file)};
}

// A partial material list cannot authorize leaving an unchecked corrupt root behind.
export function assertCorruptPreservation(base,pub,record,preservationId){
 if(!record||record.kind!=='corrupt-preservation'||record.backupSuccess!==false||record.inPlace!==true||record.preservationId!==preservationId||record.publicationId!==pub.publicationId||!Array.isArray(record.files)||!Array.isArray(record.sidecars))throw Error('CORRUPT_PRESERVATION_REQUIRED');
 const actual=[];
 function walk(dir,relative){for(const e of fs.readdirSync(dir,{withFileTypes:true})){
  if(e.isSymbolicLink())throw Error('PRESERVATION_INVALID');
  const rel=relative+'/'+e.name;
  if(e.isDirectory())walk(dir+'/'+e.name,rel);else actual.push({relativePath:rel,...identity(dir+'/'+e.name)});
 }}
 const root='roots/'+pub.dataRootId;walk(base+'/'+root,root);
 const snapshot=record.descriptorSnapshot,relativePath='control/corrupt-preservations/'+preservationId+'/current.json';
 if(!/^preserve-[a-f0-9-]{36}$/.test(preservationId)||snapshot?.relativePath!==relativePath)throw Error('PRESERVATION_INVALID');
 for(const rel of['control/corrupt-preservations','control/corrupt-preservations/'+preservationId,relativePath])if(!fs.existsSync(base+'/'+rel)||fs.lstatSync(base+'/'+rel).isSymbolicLink())throw Error('PRESERVATION_CHANGED');
 const s=fs.statSync(base+'/'+relativePath),archived=identity(base+'/'+relativePath),source=identity(base+'/control/current.json');
 if(!s.isFile()||s.uid!==0||(s.mode&0o777)!==0o600||snapshot.bytes!==archived.bytes||snapshot.sha256!==archived.sha256||source.bytes!==archived.bytes||source.sha256!==archived.sha256)throw Error('PRESERVATION_CHANGED');
 actual.push({relativePath,...archived});
 const expected=new Map(actual.map(f=>[f.relativePath,f]));
 if(record.files.length!==actual.length||new Set(record.files.map(f=>f?.relativePath)).size!==record.files.length)throw Error('PRESERVATION_CHANGED');
 for(const f of record.files){const a=expected.get(f?.relativePath);if(!a||f.bytes!==a.bytes||f.sha256!==a.sha256)throw Error('PRESERVATION_CHANGED')}
 const sidecars=['-wal','-shm'].map(suffix=>({suffix,present:fs.existsSync(base+'/'+pub.dbRelativePath+suffix)}));
 if(record.sidecars.length!==2||sidecars.some(a=>record.sidecars.filter(s=>s?.suffix===a.suffix&&s.present===a.present).length!==1))throw Error('PRESERVATION_CHANGED');
 return true;
}
