import assert from 'node:assert/strict';
import {once} from 'node:events';
import {createServer} from 'node:http';
import {writeFileSync} from 'node:fs';
import {contractHttp} from './arch-01-http.mjs';
import {seedCredentials} from '../../src/auth/sessions.mjs';
import {fail} from '../../src/auth/authorize.mjs';
assert.equal(process.argv[2], '--synthetic-loopback');
const services={serveAndroidUpdates:async()=>false,createDeviceChallenge:()=>fail(426,'SCHEMA_UPGRADE_REQUIRED')};
for(const path of ['features/couple','features/events','features/wishes','features/suggestions','features/notes','features/questions','features/daily-moods','features/comments','features/notifications','features/notifications-contract','features/album','features/album-contract','features/album-comments','features/album-comments-contract','features/comments-contract','features/notes-contract','features/suggestions-contract','features/message-stream','catalogs/entry-moods','catalogs/stickers','catalogs/admin'])Object.assign(services,await import('../../src/'+path+'.mjs'));
const cleanup=[];const {db,handler}=contractHttp({after:f=>cleanup.push(f)},{schemaVersion:20,now:Date.now,services});
const passwords={peng:'ux1064-peng-synthetic',ping:'ux1064-ping-synthetic',admin:'ux1064-admin-synthetic'};
seedCredentials(db,passwords);
for(let i=0;i<28;i++){
 const id='ux1064-'+String(i).padStart(2,'0'); const stamp=new Date().toISOString();
 db.prepare('INSERT INTO wishes VALUES (?,?,1,NULL,?)').run('wish-'+id,JSON.stringify({id:'wish-'+id,text:'合成愿望 '+i,addedBy:'peng',done:null,entry:null,legacyOrder:i}),Date.now());
 db.prepare('INSERT INTO events VALUES (?,?,1,NULL,?)').run('event-'+id,JSON.stringify({id:'event-'+id,title:'合成纪念日 '+i,date:'2028-11-20',annual:false,meeting:false,endDate:'',legacyOrder:i}),Date.now());
 db.prepare('INSERT INTO suggestions VALUES (?,?,?,1,?)').run('suggestion-'+id,JSON.stringify({id:'suggestion-'+id,title:'合成建议 '+i,description:'合成内容',authorRole:'peng',status:'idea',createdAt:stamp,updatedAt:stamp,completedAt:null,processingNote:'',legacyOrder:i}),'{}',Date.now());
}
let gate=null;
function fixtureReply(res,status,body){res.writeHead(status,{'content-type':'application/json'});res.end(JSON.stringify(body));}
const server=createServer(async(req,res)=>{try{
 const url=new URL(req.url,'http://127.0.0.1');
 if(url.pathname.startsWith('/__fixture/')){
  if(url.pathname==='/__fixture/hold'&&req.method==='POST'){
   const path=url.searchParams.get('path');assert.ok(['/api/v2/wishes','/api/v2/suggestions'].includes(path));assert.equal(gate,null);
   let release;const wait=new Promise(resolve=>{release=resolve});gate={path,blocked:false,wait,release};fixtureReply(res,200,{held:path});return;
  }
  if(url.pathname==='/__fixture/release'&&req.method==='POST'){gate?.release();gate=null;fixtureReply(res,200,{released:true});return;}
  if(url.pathname==='/__fixture/status'&&req.method==='GET'){fixtureReply(res,200,{blocked:gate?.blocked??false});return;}
  fixtureReply(res,404,{code:'NOT_FOUND'});return;
 }
 if(gate&&req.method==='GET'&&url.pathname===gate.path){const current=gate;current.blocked=true;await current.wait;}
 await handler(req,res);process.stdout.write(JSON.stringify({method:req.method,path:req.url,status:res.statusCode})+'\n')}catch(e){process.stderr.write(String(e)+'\n');res.destroy()}});
server.listen(0,'127.0.0.1');await once(server,'listening');
writeFileSync(process.env.UX1064_RECEIPT ?? new URL('../../../.cache/ux-1064/synthetic-service.json',import.meta.url),JSON.stringify({pid:process.pid,port:server.address().port,synthetic:true}));
writeFileSync(process.env.UX1064_CREDENTIALS ?? new URL('../../../.cache/ux-1064/test-credentials.json',import.meta.url),JSON.stringify(passwords));
console.log(JSON.stringify({ready:true,port:server.address().port,synthetic:true}));
for(const signal of ['SIGINT','SIGTERM'])process.once(signal,()=>server.close(()=>{cleanup.forEach(f=>f());process.exit(0)}));
