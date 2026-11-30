import fs from 'node:fs';import path from 'node:path';import {fork} from 'node:child_process';import {fileURLToPath} from 'node:url';
import {FAULT_NAMES} from './fault-controller.mjs';
export async function startLab({runId,faults=false}){
 if(!/^[A-Za-z0-9_-]{1,80}$/.test(runId??''))throw new Error('INVALID_RUN_ID');
 const root='/runtime/roots/harness-'+runId;const pending=new Map();const events=[];let child=null,sequence=0;
 const result={baseUrl:null,rootPaths:{root},faultsEnabled:faults===true};
 function record(event){events.push(event);fs.writeFileSync(path.join(root,'fault-evidence.json'),JSON.stringify({registered:FAULT_NAMES,businessCrashCoverage:'NOT_IMPLEMENTED',events},null,2))}
 async function launch(){
  await new Promise((resolve,reject)=>{
   child=fork(fileURLToPath(new URL('./lab-worker.mjs',import.meta.url)),[root],{env:{PATH:process.env.PATH??'/usr/local/bin:/usr/bin:/bin',M1_TEST_MODE:faults===true?'1':'0'},stdio:['ignore','ignore','ignore','ipc']});
   const timer=setTimeout(()=>{child.kill('SIGKILL');reject(new Error('HARNESS_START_TIMEOUT'))},5000);
   child.on('message',message=>{
    if(message.event==='ready'){clearTimeout(timer);result.baseUrl=message.baseUrl;record({event:'ready',...message.state});resolve()}
    else if(pending.has(message.id)){const p=pending.get(message.id);pending.delete(message.id);message.ok?p.resolve():p.reject(new Error(message.code))}
   });
   child.once('error',()=>{clearTimeout(timer);reject(new Error('HARNESS_CHILD_FAILED'))});
   child.once('exit',(code,signal)=>{clearTimeout(timer);for(const p of pending.values())p.reject(new Error('HARNESS_CHILD_EXITED'));pending.clear();record({event:'exit',code,signal});reject(new Error('HARNESS_CHILD_EXITED'))});
  });
 }
 function command(action,name){
  if(!faults)return Promise.reject(new Error('FAULTS_DISABLED'));
  if(!FAULT_NAMES.includes(name))return Promise.reject(new Error('UNKNOWN_FAULT'));
  if(!child||child.exitCode!==null||child.signalCode)return Promise.reject(new Error('HARNESS_NOT_RUNNING'));
  const id=++sequence;return new Promise((resolve,reject)=>{pending.set(id,{resolve,reject});child.send({id,command:action,name});record({event:action,name,pid:child.pid})});
 }
 result.pauseAt=name=>command('pause',name);result.release=name=>command('release',name);
 result.killAt=async name=>{await result.pauseAt(name);const target=child;await new Promise(resolve=>{target.once('exit',resolve);target.kill('SIGKILL')});child=null};
 result.stop=async()=>{if(!child)return;const target=child;child=null;if(target.exitCode!==null||target.signalCode)return;await new Promise(resolve=>{const timer=setTimeout(()=>target.kill('SIGKILL'),2000);target.once('exit',()=>{clearTimeout(timer);resolve()});target.kill('SIGTERM')})};
 result.restart=async()=>{if(child)throw new Error('STOP_CHILD_BEFORE_RESTART');await launch()};
 await launch();return result;
}
