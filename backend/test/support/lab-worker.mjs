import fs from 'node:fs';import path from 'node:path';import http from 'node:http';import crypto from 'node:crypto';
import {createFaultController} from './fault-controller.mjs';
const root=process.argv[2];if(!/^\/runtime\/roots\/harness-[A-Za-z0-9_-]+$/.test(root))throw new Error('HARNESS_ROOT_REQUIRED');
fs.mkdirSync(root,{recursive:true,mode:0o700});
const stateFile=path.join(root,'checkpoint.json');const old=fs.existsSync(stateFile)?JSON.parse(fs.readFileSync(stateFile)):{checkpointId:crypto.randomUUID(),generation:0};
const state={checkpointId:old.checkpointId,generation:old.generation+1,pid:process.pid};
const next=stateFile+'.next-'+process.pid;const fd=fs.openSync(next,'wx',0o600);fs.writeSync(fd,JSON.stringify(state));fs.fsyncSync(fd);fs.closeSync(fd);fs.renameSync(next,stateFile);const dir=fs.openSync(root,'r');fs.fsyncSync(dir);fs.closeSync(dir);
const controller=createFaultController(process.env.M1_TEST_MODE==='1');
const server=http.createServer(async(request,response)=>{
 if(request.method!=='GET'||request.url!=='/probe'){response.writeHead(404);response.end();return}
 await controller.waitFor('response.held');response.setHeader('content-type','application/json');response.end(JSON.stringify(state));
});
server.listen(0,'127.0.0.1',()=>process.send({event:'ready',baseUrl:`http://127.0.0.1:${server.address().port}`,state}));
process.on('message',message=>{
 try{
  if(message.command==='pause')controller.pauseAt(message.name);
  else if(message.command==='release')controller.release(message.name);
  else throw new Error('UNKNOWN_COMMAND');
  process.send({id:message.id,ok:true});
 }catch(error){process.send({id:message.id,ok:false,code:error.message})}
});
process.on('SIGTERM',()=>server.close(()=>process.exit(0)));
process.on('disconnect',()=>{server.closeAllConnections();server.close(()=>process.exit(0));setTimeout(()=>process.exit(0),200).unref()});
