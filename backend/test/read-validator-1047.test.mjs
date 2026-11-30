import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import {once} from 'node:events';
import {sendReadableJson} from '../src/read-validator.mjs';

test('authenticated representations transfer zero body bytes when unchanged and a new body when updated',async t=>{
 let body={entries:[{id:'test',revision:1}]};
 const srv=http.createServer((req,res)=>{if(req.headers.authorization!=='Bearer fixture'){res.writeHead(401);res.end();return};sendReadableJson(req,res,body)});
 srv.listen(0,'127.0.0.1');await once(srv,'listening');t.after(()=>srv.close());
 const url='http://127.0.0.1:'+srv.address().port;
 const first=await fetch(url,{headers:{authorization:'Bearer fixture'}});
 assert.equal(first.status,200);assert.deepEqual(await first.json(),body);
 const tag=first.headers.get('etag');assert.match(tag,/^"[a-f0-9]{64}"$/);
 const condition={'if-none-match':tag,authorization:'Bearer fixture'};
 const hit=await fetch(url,{headers:condition});assert.equal(hit.status,304);assert.equal((await hit.arrayBuffer()).byteLength,0);
 const denied=await fetch(url,{headers:{'if-none-match':tag}});assert.equal(denied.status,401);
 body={entries:[{id:'test',revision:2}]};
 const changed=await fetch(url,{headers:condition});assert.equal(changed.status,200);assert.notEqual(changed.headers.get('etag'),tag);assert.deepEqual(await changed.json(),body);
});
