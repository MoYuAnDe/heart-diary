import fs from 'node:fs';import path from 'node:path';
import {createHash} from 'node:crypto';import {spawnSync} from 'node:child_process';
import assert from 'node:assert/strict';import {tmpdir} from 'node:os';import test from 'node:test';
import {openDatabase} from '../src/db/worker.mjs';
import {planSitesMerge,commitSitesMerge,stageSitesMedia,publishSitesMedia,sitesSource} from '../src/import/sites-merge.mjs';
import {openMedia} from '../src/media/read.mjs';
import {serveDiaryPagination} from '../src/entries/pagination.mjs';
import {backupCut,backupPack,rehearseRestore} from '../src/backup/web-worker.mjs';
import {openBackupArchive} from '../src/backup/archive.mjs';
import Database from '../src/db/sqlite.mjs';
const sha=b=>createHash('sha256').update(b).digest('hex');

test('same-day entries, ordered media and provenance survive backup and restore',async t=>{
 const root=fs.mkdtempSync(path.join(tmpdir(),'hd-sites-full-'));
 t.after(()=>fs.rmSync(root,{recursive:true,force:true}));
 const pub={dataRootId:'target',schemaVersion:24,dbRelativePath:'roots/target/db/main.sqlite',mediaRelativePath:'roots/target/media'};
 const db=openDatabase(pub,root), media=path.join(root,pub.mediaRelativePath);
 const src=path.join(root,'source'), stage=path.join(root,'stage'), job=path.join(root,'job'), rest=path.join(root,'restore');
 for(const d of [src,stage,job,rest])fs.mkdirSync(d);
 const files=['red','blue'].map(color=>{
  const img=spawnSync('python3',['-c','from PIL import Image;import sys;Image.new("RGB",(16,16),sys.argv[1]).save(sys.stdout.buffer,"PNG")',color]).stdout;
  fs.writeFileSync(path.join(src,color),img);
  return {fileKey:color,backupPath:color,sha256:sha(img),size:img.length,contentType:'image/png'};
 });
 const photo=(id,fileKey,sortOrder)=>({id,entryId:'b',uploaderRole:'ping',state:'ready',fileKey,sortOrder});
 const data={diary:{payload:{entries:[{id:'a',author:0,date:'2025-08-10',text:'same\n正文',photo:{fileKey:'red'}},
  {id:'b',author:1,date:'2025-08-10',text:'same\n正文',photo:{fileKey:'red'}}]}},
  entryPhotos:[photo('p2','blue',2),photo('p1','red',1)],entryComments:[{id:'c',entryId:'a',role:'ping',content:'comment',deletedAt:'2025-08-12T12:00:00Z'}]};
 const plan=planSitesMerge(db,{data,files,source:sitesSource});
 const getPage=route=>{
  let payload;
  const response={writeHead:status=>assert.equal(status,200),end:bytes=>{payload=JSON.parse(bytes);}};
  assert.equal(serveDiaryPagination(db,{role:'peng',deviceId:'fixture',datasetEpoch:'epoch',authGeneration:'auth'},
    {method:'GET',headers:{}},response,new URL(route,'http://localhost'),Date.now()),true);
  return payload;
 };
 assert.deepEqual(getPage('/api/v3/entry-days?month=2025-08').days,[]);
 const staged=stageSitesMedia(plan,src,stage);
 publishSitesMedia(staged,stage,media);
 const result=commitSitesMerge(db,plan,staged,{jobId:'fixture',source:sitesSource,fingerprint:'b'.repeat(64),at:Date.now()});
 assert.equal(result.added,3);
 const entries=JSON.parse(db.prepare('SELECT payload FROM diary').get().payload).entries;
 assert.equal(entries.length,2);
 assert.equal(entries[1].photos.length,2);
 assert.equal(entries[0].date,entries[1].date);
 assert.deepEqual(getPage('/api/v3/entry-days?month=2025-08').days,[{date:'2025-08-10',count:2}]);
 assert.equal(getPage('/api/v3/entries?date=2025-08-10&author=ping').entries[0].id,entries[1].id);
 for(let i=0;i<2;i++)assert.equal(sha(openMedia(db,{role:'peng'},media,entries[1].photos[i].assetId,'original',{}).bytes),files[i].sha256);
 assert.equal(db.prepare('SELECT count(*) n FROM notifications').get().n,0);
 assert.equal(db.prepare('SELECT count(*) n FROM read_receipts').get().n,0);
 assert.equal(db.prepare('SELECT count(*) n FROM entry_comments WHERE deleted_at IS NOT NULL').get().n,1);
 const at=Date.now(),key=path.join(root,'identity');
 const recipient=spawnSync('age-keygen',['-o',key],{encoding:'utf8'}).stderr.trim().split(' ').at(-1);
 await backupCut({dir:job,base:root,publication:pub,id:'fixture',at});
 await backupPack({dir:job,id:'fixture',at,recipient});
 db.close();
 fs.renameSync(path.join(root,'roots'),path.join(root,'offline'));
 fs.copyFileSync(path.join(job,'archive.age'),path.join(rest,'upload.age'));
 const rehearsal=await rehearseRestore({dir:rest,identityPath:key,schema:24});
 assert.equal(rehearsal.originals,3);
 await openBackupArchive(path.join(job,'archive.age'),path.join(root,'opened'),key);
 const restored=new Database(path.join(root,'opened','business.sqlite'),{readonly:true});
 try{
  assert.equal(restored.prepare('SELECT count(*) n FROM sites_import_map').get().n,3);
  assert.equal(restored.prepare('SELECT count(*) n FROM sites_import_runs').get().n,1);
  const replay=planSitesMerge(restored,{data,files,source:sitesSource});
  assert.equal(replay.preview.counts.skip,3);
 }finally{restored.close();}
});
