import fs from 'node:fs';import crypto from 'node:crypto';import {fork,spawnSync} from 'node:child_process';import {fileURLToPath} from 'node:url';
import {startBusiness,createEntry,publication,uid,sha,evidence} from './business-lab.mjs';import {fixtures,uploaded,begin} from './media-fixtures.mjs';
export {sha,evidence,publication,fixtures};
export const root='/runtime/roots/business-b';
const modulePath=n=>fileURLToPath(new URL(n,import.meta.url));
export function asUser(uid,gid,script,args=[]){const r=spawnSync(process.execPath,[modulePath('./run-as.mjs'),String(uid),String(gid),script,...args],{env:{PATH:process.env.PATH,PYTHONPATH:'/opt/python'},encoding:'utf8',timeout:15000,maxBuffer:1024*1024});evidence('child-'+crypto.randomBytes(6).toString('hex'),{uid,gid,module:script.startsWith('data:')?'restricted-inline-test':script,args,status:r.status,signal:r.signal,error:r.error?.code,stdoutBytes:Buffer.byteLength(r.stdout??''),stderrBytes:Buffer.byteLength(r.stderr??'')});return r}
export async function seed(){const l=await startBusiness({managed:true});const p=await l.login(),assets=[];
 for(const f of fixtures)assets.push(await uploaded(l,p,f));
 const A=await createEntry(l,p,uid('current'),assets[0].assetId);if(A.status!==200)throw Error('SEED_CREATE');
 const change=await l.request('PUT','/api/v1/entries/'+A.id,l.command(p,{entryId:A.id,date:'2026-10-21',text:'synthetic-new-current',assetId:assets[1].assetId},1),p);if(change.status!==200)throw Error('SEED_CHANGE');
 const T=await createEntry(l,p,uid('trash'),assets[0].assetId);const del=await l.request('DELETE','/api/v1/entries/'+T.id,l.command(p,{entryId:T.id},1),p);if(del.status!==200)throw Error('SEED_DELETE');
 const unattached=await uploaded(l,p,fixtures[0]);await begin(l,p,fixtures[1]);
 return {l,p,A,T,assets,unattached};
}
export function gate(name='backup-gate.json',on=true){const p='/publication/'+name;if(on){fs.writeFileSync(p,JSON.stringify({id:uid('gate'),publicationId:publication.publicationId,dataRootId:publication.dataRootId,state:'BACKUP'}),{mode:0o640});fs.chownSync(p,0,20000)}else if(fs.existsSync(p))fs.unlinkSync(p)}
export function backup(id=uid('backup'),extra={}){const config={backupId:id,sourceRoot:'/source',publication,canaryRegistry:'/vault/registry.json',...extra};const file='/publication/config-'+id+'.json';fs.writeFileSync(file,JSON.stringify(config),{mode:0o644});
 const r=asUser(10002,10003,modulePath('./backup-worker-fixture.mjs'),[file]);let report;try{report=JSON.parse(r.stdout.trim())}catch{report={ok:false,code:'WORKER_INVALID_REPORT'}}
 // This fixed worker emits sanitized backup facts/errors, never credentials or canary values.
 evidence('backup-native-'+id,{uid:10002,status:r.status,signal:r.signal,stdout:r.stdout??'',stderr:r.stderr??''});
 if(report.ok){const denial=asUser(10001,20000,'data:text/javascript,'+encodeURIComponent("import fs from 'node:fs';let n=0;for(const f of [()=>fs.readFileSync('/vault/work/"+id+"/raw.sqlite'),()=>fs.rmSync('/vault/completed/"+id+"/COMPLETE')])try{f()}catch(e){if(e.code==='EACCES')n++}console.log(JSON.stringify({rawApiDenied:n===2,vaultDeleteApiDenied:n===2,uid:process.getuid(),capEff:fs.readFileSync('/proc/self/status','utf8').match(/CapEff:\\s+(\\w+)/)[1]}));if(n!==2)process.exitCode=1"));const perms=JSON.parse(denial.stdout);report={...report,...perms,uid:10002,permissions:perms};if(denial.status!==0)throw Error('API_VAULT_PERMISSION_FAILURE')}
 return {status:r.status,report,id};
}
export function workerAsync(config){const file='/publication/config-'+uid('async')+'.json';fs.writeFileSync(file,JSON.stringify(config),{mode:0o644});const child=fork(modulePath('./run-as.mjs'),['10002','10003',modulePath('./backup-worker-fixture.mjs'),file],{env:{PATH:process.env.PATH},stdio:['ignore','pipe','ignore','ipc']});return child}
export function initManaged(){process.umask(0o027);process.setgroups([20000]);fs.chownSync('/runtime/roots',0,20000);fs.chmodSync('/runtime/roots',0o2750);fs.chmodSync('/publication',0o750);fs.chownSync('/publication',0,20000);fs.mkdirSync('/vault',{recursive:true});fs.chownSync('/vault',10002,10003);fs.chmodSync('/vault',0o750);
 fs.mkdirSync('/runtime/roots/results',{recursive:true});fs.chmodSync(root,0o2750);
 const init=asUser(10001,20000,'data:text/javascript,'+encodeURIComponent("import fs from 'node:fs';fs.mkdirSync('/runtime/roots/business-b/db',{recursive:true,mode:0o2750});"));if(init.status!==0)throw Error('SOURCE_INIT_FAILED');
 const registry=asUser(10002,10003,'data:text/javascript,'+encodeURIComponent("import fs from 'node:fs';import crypto from 'node:crypto';if(!fs.existsSync('/vault/registry.json'))fs.writeFileSync('/vault/registry.json',JSON.stringify(Array.from({length:6},()=>crypto.randomBytes(32).toString('hex'))),{mode:0o640});"));if(registry.status!==0)throw Error('REGISTRY_INIT_FAILED');
}
