import {fork} from 'node:child_process';import fs from 'node:fs';import crypto from 'node:crypto';import {fileURLToPath} from 'node:url';
export const sha=b=>crypto.createHash('sha256').update(b).digest('hex');
export const publication=JSON.parse(fs.readFileSync('/publication/current.json'));
const passwords=JSON.parse(fs.readFileSync('/publication/bootstrap.json'));
export const uid=prefix=>prefix+'-'+crypto.randomBytes(6).toString('hex');
const events=[];export function evidence(name,value){fs.mkdirSync('/runtime/roots/results',{recursive:true});fs.writeFileSync('/runtime/roots/results/'+name+'.json',JSON.stringify(value,null,2)+'\n')}
export async function startBusiness(options={}){
 let child;let url;const pending=new Map();let sequence=0;const hits=new Map();let pid;
 async function launch(){await new Promise((resolve,reject)=>{
  const server=fileURLToPath(new URL('../../src/server.mjs',import.meta.url));
  child=fork(options.managed?fileURLToPath(new URL('./run-as.mjs',import.meta.url)):server,options.managed?['10001','20000',server]:[],{env:{PATH:process.env.PATH??'/usr/local/bin:/usr/bin:/bin',PYTHONPATH:'/opt/python',M1_TEST_MODE:'1',...(options.managed?{M1_PUBLICATION_MODE:'managed'}:{}),...(options.requireDeviceBinding?{HEART_DIARY_REQUIRE_DEVICE_BINDING:'1'}:{})},stdio:['ignore','ignore','ignore','ipc']});
  pid=child.pid;const timer=setTimeout(()=>{child.kill('SIGKILL');reject(Error('BUSINESS_START_TIMEOUT'))},5000);
  child.on('message',m=>{if(m.event==='ready'){clearTimeout(timer);url=m.baseUrl;events.push({event:'ready',pid});resolve()}else if(m.event==='hit'){hits.get(m.name)?.();events.push({event:'hit',name:m.name,pid})}else if(pending.has(m.id)){const p=pending.get(m.id);pending.delete(m.id);m.ok?p.resolve(m.value):p.reject(Error(m.code))}});
  child.once('error',()=>{clearTimeout(timer);reject(Error('BUSINESS_START_FAILED'))});child.once('exit',()=>{clearTimeout(timer);reject(Error('BUSINESS_CHILD_EXIT'));for(const p of pending.values())p.reject(Error('CHILD_EXIT'));pending.clear()});
 })}
 async function control(command,value){const id=++sequence;return await new Promise((resolve,reject)=>{pending.set(id,{resolve,reject});child.send({id,command,...value})})}
 const lab={get pid(){return pid},get baseUrl(){return url},async request(method,path,body,session,headers={}){const r=await fetch(url+path,{method,headers:{...(body!==undefined?{'content-type':'application/json'}:{}),...(session?{authorization:'Bearer '+session.token}:{}),...headers},body:body===undefined?undefined:JSON.stringify(body)});const data=await r.json();events.push({method,path:path.replace(/[a-f0-9]{12}/g,'ID'),status:r.status,code:data.code});return {status:r.status,data,headers:r.headers}},
 async raw(method,path,bytes,session,headers={}){return fetch(url+path,{method,headers:{...(session?{authorization:'Bearer '+session.token}:{}),...headers},body:bytes})},
 async login(role='peng',device){const r=await lab.request('POST','/api/v1/login',{role,password:passwords[role],...(device?{deviceId:device.deviceId,deviceCredential:device.deviceCredential}:{})});if(r.status!==200)throw Error('LOGIN_STATUS_'+r.status);return r.data},
 command(session,payload,expectedRevision=null,operationId=uid('op')){return {operationId,deviceId:session.deviceId,datasetEpoch:publication.datasetEpoch,expectedRevision,payload}},
 control,pauseAt:async name=>{await control('pause',{name})},waitFor:name=>new Promise(resolve=>hits.set(name,resolve)),release:async name=>control('release',{name}),
 async kill(){const c=child;await new Promise(resolve=>{c.once('exit',resolve);c.kill('SIGKILL')});events.push({event:'SIGKILL',pid});child=null},async restart(){await launch()},
 async stop(){if(child){const c=child;await new Promise(resolve=>{const t=setTimeout(()=>c.kill('SIGKILL'),2000);c.once('exit',()=>{clearTimeout(t);resolve()});c.kill('SIGTERM')});child=null}evidence('http-events-'+process.pid,events)}};
 await launch();return lab;
}
export async function createEntry(lab,session,id=uid('entry'),assetId){const envelope=lab.command(session,{entryId:id,date:'2026-10-21',text:'synthetic-text',...(assetId?{assetId}:{})});return {id,envelope,...await lab.request('PUT','/api/v1/entries/'+id,envelope,session)}};
