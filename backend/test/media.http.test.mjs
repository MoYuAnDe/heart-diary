import test from 'node:test';import assert from 'node:assert/strict';import {spawnSync} from 'node:child_process';
import {startBusiness,sha,evidence,createEntry} from './support/business-lab.mjs';import {fixtures,begin,receive,complete,uploaded} from './support/media-fixtures.mjs';
test('malformed upload fields return controlled 4xx after authentication; no media publication',async()=>{
 const l=await startBusiness();try{const p=await l.login(),f=fixtures[0];
 for(const fields of [{sha256:[f.H0]},{sha256:{}},{mime:['image/png']},{bytes:'10'},{assetId:{}},{sha256:null}]){
  const r=await begin(l,p,f,undefined,fields);assert.equal(r.status,400);assert.equal(r.data.code,'INVALID_UPLOAD');
 }
 assert.equal((await l.request('POST','/api/v1/uploads',{sha256:[]})).status,401);
 }finally{await l.stop()}
});
for(const f of fixtures)test('immutable original and independent preview/thumb: '+f.mime,async()=>{
 const l=await startBusiness();try{const p=await l.login(),a=await uploaded(l,p,f);assert.equal(sha(f.content),f.H0);
 const original=await l.raw('GET','/api/v1/media/'+a.assetId+'/original',undefined,p);assert.equal(original.status,200);assert.equal(original.headers.get('content-type'),f.mime);const download=Buffer.from(await original.arrayBuffer());assert.equal(sha(download),f.H0);assert.equal(download.length,f.bytes);
 const state=await l.control('mediaInspect',{assetId:a.assetId});assert.equal(state.sha256,f.H0);assert.equal(state.actualSha256,f.H0);assert.equal(state.originalFiles,1);
 for(const [v,max]of [['preview',1280],['thumb',320]]){const r=await l.raw('GET','/api/v1/media/'+a.assetId+'/'+v,undefined,p);assert.equal(r.status,200);const bytes=Buffer.from(await r.arrayBuffer());assert.notEqual(sha(bytes),f.H0);const decoded=spawnSync('python3',['-c','import io,sys,json;from PIL import Image;im=Image.open(io.BytesIO(sys.stdin.buffer.read()));im.load();print(json.dumps(im.size))'],{input:bytes,encoding:'utf8'});assert.equal(decoded.status,0);assert.equal(Math.max(...JSON.parse(decoded.stdout)),max)}
 const range=await l.raw('GET','/api/v1/media/'+a.assetId+'/original',undefined,p,{range:'bytes=0-31'});assert.equal(range.status,206);assert.equal(sha(Buffer.from(await range.arrayBuffer())),sha(f.content.subarray(0,32)));
 const conditional=await l.raw('GET','/api/v1/media/'+a.assetId+'/original',undefined,p,{'if-none-match':original.headers.get('etag')});assert.equal(conditional.status,304);
 const entry=await createEntry(l,p,undefined,a.assetId);assert.equal(entry.status,200);assert.equal((await complete(l,p,a.uploadId)).status,200);
 const q=await l.login('ping'),shared=await l.raw('GET','/api/v1/media/'+a.assetId+'/original',undefined,q,{'if-none-match':original.headers.get('etag')});assert.equal(shared.status,304);
 evidence('hash-chain-'+f.mime.replace('/','-'),{H0:f.H0,Hserver:state.actualSha256,Hdownload:sha(download),bytes:download.length,origin:'frozen synthetic fixture',originalFiles:state.originalFiles,chainScope:'H0 -> Hserver -> Hdownload only'});
 }finally{await l.stop()}
});
test('upload boundary rejects unready, other owner, stale epoch, mismatch and size; auth precedes Range/ETag',async()=>{
 const l=await startBusiness();try{const p=await l.login(),q=await l.login('ping'),f=fixtures[0];
 const b=await begin(l,p,f);assert.equal(b.status,200);const id=b.data.uploadId,asset=b.body.assetId;
 assert.equal((await l.raw('GET','/api/v1/media/'+asset+'/original',undefined,p)).status,409);
 assert.equal((await l.raw('GET','/api/v1/media/'+asset+'/thumb',undefined,p,{'if-none-match':'"'+f.H0+'"'})).status,409);
 assert.equal((await l.raw('GET','/api/v1/media/'+asset+'/thumb',undefined,q,{'if-none-match':'"'+f.H0+'"'})).status,403);
 assert.equal((await l.raw('GET','/api/v1/media/'+'missing-'+asset+'/thumb',undefined,q)).status,404);
 assert.equal((await receive(l,q,id,f.content)).status,403);
 assert.equal((await receive(l,p,id,f.content,{'x-m1-dataset-epoch':'stale'})).status,409);
 const bad=Buffer.from(f.content);bad[bad.length-1]^=1;assert.equal((await receive(l,p,id,bad)).status,422);
 assert.equal((await complete(l,p,id)).status,409);assert.equal((await receive(l,p,id,f.content)).status,200);assert.equal((await complete(l,p,id)).status,200);
 for(const headers of [{range:'bytes=0-1'},{'if-none-match':'"'+f.H0+'"'}])assert.equal((await l.raw('GET','/api/v1/media/'+asset+'/original',undefined,q,headers)).status,403);
 assert.equal((await l.raw('GET','/api/v1/media/'+asset+'/original')).status,401);
 assert.equal((await begin(l,p,f,asset,{sha256:'b'.repeat(64)})).status,409);
 assert.equal((await begin(l,p,f,undefined,{bytes:16777217})).status,413);
 const tiny=await begin(l,p,f,undefined,{bytes:1});assert.equal(tiny.status,200);assert.equal((await receive(l,p,tiny.data.uploadId,Buffer.alloc(16777217))).status,413);
 const wrongMime=await begin(l,p,f,undefined,{mime:'image/jpeg'});assert.equal((await receive(l,p,wrongMime.data.uploadId,f.content)).status,200);assert.equal((await complete(l,p,wrongMime.data.uploadId)).status,422);
 }finally{await l.stop()}
});
