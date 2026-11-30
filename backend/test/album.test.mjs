import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import Database from '../../tools/runtime/database.mjs';
import {schemaDDL,checkSchema} from '../src/backup/policy.mjs';
import {backupModule,moduleDeclaration} from '../src/backup/modules.mjs';
import {closure} from '../src/backup/closure.mjs';
import {insertQuestionBundle,convertQuestions} from '../src/db/migrations/008-questions.mjs';
import {openMedia} from '../src/media/read.mjs';
const ctx=role=>({role,deviceId:role+'-device',datasetEpoch:'epoch'}),now=1793318400000;
const env=(role,payload,expectedRevision=null,operationId=crypto.randomUUID())=>({operationId,deviceId:ctx(role).deviceId,datasetEpoch:'epoch',expectedRevision,payload});
function db(){const d=new Database(':memory:');d.pragma('foreign_keys=ON');d.exec(schemaDDL(13));d.prepare('INSERT INTO diary VALUES (?,?,0)').run('couple-lab','{"entries":[]}');insertQuestionBundle(d,convertQuestions({diary:{entries:[]}}));return d}
function asset(d,id='original',owner='peng',bytes=Buffer.from('synthetic original')){const hash=crypto.createHash('sha256').update(bytes).digest('hex');d.prepare('INSERT INTO media_assets VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)').run(id,owner,'originals/'+id+'/'+hash,bytes.length,hash,'image/png',1,1,'upload',hash,1,'verified',now);return{id,hash,bytes}}
const payload=(id,assetId='original',photoDate='2026-10-30',datePrecision='day')=>({albumId:id,assetId,photoDate,datePrecision,caption:'  原始说明\n',originalFilename:'照片.png',originalTakenAt:null});

test('schema13 adds the album module while exact schema12 remains readable',()=>{
 const d=db();try{assert.equal(checkSchema(d),13);assert.equal(moduleDeclaration(13).includedModules.length,14);assert.equal(moduleDeclaration(13).moduleSchemaVersions['album-photos'],1);assert.ok(backupModule('album-photos',1).validate([]));closure(d)}finally{d.close()}
 const old=new Database(':memory:');try{old.exec(schemaDDL(12));assert.equal(checkSchema(old),12);assert.equal(moduleDeclaration(12).includedModules.length,13)}finally{old.close()}
});

test('identical album and diary IDs keep independent media links when diary is created edited or deleted',async()=>{
 const d=db(),m=await import('../src/features/album.mjs'),{saveEntry}=await import('../src/entries/service.mjs');try{
 asset(d);const id='same-id';d.prepare('INSERT INTO dataset_meta VALUES (?,13)').run('root');m.executeAlbumCommand(d,ctx('peng'),env('peng',payload(id)),'PUT',id,now);
 for(const [method,expectedRevision,text]of [['PUT',null,'new'],['PUT',1,'edited'],['DELETE',2,'']]){saveEntry(d,ctx('peng'),env('peng',{entryId:id,date:'2026-10-30',text},expectedRevision),method,now);assert.equal(d.prepare("SELECT count(*) n FROM media_links WHERE owner_type='album-photo' AND owner_id=? AND deleted_at IS NULL").get(id).n,1);assert.equal(m.readAlbumPhoto(d,ctx('peng'),id).revision,1)}
 assert.equal(d.prepare('SELECT count(*) n FROM album_photo_history').get().n,0);
 }finally{d.close()}
});

test('album commands preserve raw caption and precision, authorize before receipts, CAS, retry and transaction rollback',async()=>{
 const d=db(),{executeAlbumCommand:execute,readAlbumPhoto:read}=await import('../src/features/album.mjs');try{
 asset(d);const p=payload('photo'),command=env('peng',p),first=execute(d,ctx('peng'),command,'PUT','photo',now);
 assert.deepEqual(first.result,{kind:'album-photo',id:'photo',revision:1});assert.equal(read(d,ctx('ping'),'photo').canEdit,false);assert.equal(read(d,ctx('admin'),'photo').canEdit,true);assert.equal(read(d,ctx('peng'),'photo').caption,p.caption);assert.equal(read(d,ctx('peng'),'photo').hasOriginal,true);
 assert.equal(execute(d,ctx('peng'),command,'PUT','photo',now).replayed,true);assert.equal(d.prepare('SELECT count(*) n FROM album_photos').get().n,1);
 const edit={albumId:'photo',photoDate:'2020',datePrecision:'year',caption:'e\u0301'.repeat(200)};
 assert.throws(()=>execute(d,ctx('ping'),env('ping',edit,1),'PATCH','photo',now),e=>e.code==='FORBIDDEN');
 assert.throws(()=>execute(d,ctx('peng'),{...command,deviceId:'wrong'},'PUT','photo',now),e=>e.code==='DEVICE_MISMATCH');
 assert.throws(()=>execute(d,ctx('peng'),{...command,datasetEpoch:'old'},'PUT','photo',now),e=>e.code==='DATASET_CHANGED');
 assert.throws(()=>execute(d,ctx('peng'),{...command,payload:{...p,caption:'changed'}},'PUT','photo',now),e=>e.code==='IDEMPOTENCY_MISMATCH');
 const rejected=env('peng',edit,1);assert.throws(()=>execute(d,ctx('peng'),rejected,'PATCH','photo',now,()=>true),e=>e.code==='TRANSACTION_ABORTED');assert.equal(read(d,ctx('peng'),'photo').revision,1);assert.equal(d.prepare('SELECT count(*) n FROM operation_receipts WHERE operation_id=?').get(rejected.operationId).n,0);
 execute(d,ctx('admin'),env('admin',edit,1),'PATCH','photo',now+1);const after=read(d,ctx('peng'),'photo');assert.equal(after.photoDate,'2020');assert.equal(after.datePrecision,'year');assert.equal(after.revision,2);assert.equal(after.uploaderRole,'peng');assert.equal(after.originalFilename,p.originalFilename);assert.equal(after.createdAt,new Date(now).toISOString());
 assert.throws(()=>execute(d,ctx('peng'),env('peng',edit,1),'PATCH','photo',now),e=>e.code==='REVISION_CONFLICT');assert.equal(d.prepare('SELECT count(*) n FROM notifications').get().n,0);closure(d);
 }finally{d.close()}
});

test('all roles create and only uploader or admin edit/delete; deletion hides album but preserves shared original media',async()=>{
 const d=db(),dir=fs.mkdtempSync(path.join(os.tmpdir(),'album-')),m=await import('../src/features/album.mjs');try{
 for(const role of ['peng','ping','admin']){const a=asset(d,role,role);fs.mkdirSync(dir+'/originals/'+a.id,{recursive:true});fs.writeFileSync(dir+'/originals/'+a.id+'/'+a.hash,a.bytes);m.executeAlbumCommand(d,ctx(role),env(role,payload(role,role)),'PUT',role,now);assert.equal(openMedia(d,ctx('ping'),dir,role,'original',{}).status,200)}
 const deletion=env('peng',{albumId:'peng',confirm:true},1);m.executeAlbumCommand(d,ctx('peng'),deletion,'DELETE','peng',now+1);assert.equal(m.executeAlbumCommand(d,ctx('peng'),deletion,'DELETE','peng',now+2).replayed,true);
 assert.throws(()=>m.readAlbumPhoto(d,ctx('peng'),'peng'),e=>e.code==='NOT_FOUND');assert.throws(()=>openMedia(d,ctx('ping'),dir,'peng','original',{}),e=>e.code==='FORBIDDEN');assert.equal(openMedia(d,ctx('peng'),dir,'peng','original',{}).status,200);assert.ok(fs.existsSync(dir+'/originals/peng/'+d.prepare('SELECT sha256 FROM media_assets WHERE asset_id=?').get('peng').sha256));
 // One uploaded original can be attached independently to multiple album identities.
 m.executeAlbumCommand(d,ctx('peng'),env('peng',payload('shared','peng')),'PUT','shared',now);assert.equal(openMedia(d,ctx('ping'),dir,'peng','original',{}).status,200);
 assert.throws(()=>m.executeAlbumCommand(d,ctx('ping'),env('ping',{albumId:'shared',confirm:true},1),'DELETE','shared',now),e=>e.code==='FORBIDDEN');
 m.executeAlbumCommand(d,ctx('admin'),env('admin',{albumId:'shared',confirm:true},1),'DELETE','shared',now);assert.throws(()=>m.executeAlbumCommand(d,ctx('peng'),env('peng',payload('shared','peng'),2),'PUT','shared',now),e=>e.code==='ALBUM_DELETED');closure(d);
 }finally{d.close();fs.rmSync(dir,{recursive:true})}
});

test('album caption unicode and bounded UTF16, strict date precision and immutable fields',async()=>{
 const d=db(),{parseAlbumCommand:parse}=await import('../src/features/album-contract.mjs');try{
 const valid=[['2020','year'],['2020-02','month'],['2020-02-29','day'],[null,'unknown']];for(const [date,precision]of valid)assert.equal(parse('PUT','p',env('peng',payload('p','original',date,precision))).payload.photoDate,date);
 assert.equal(parse('PUT','p',env('peng',{...payload('p'),originalFilename:null})).payload.originalFilename,null);
 for(const originalFilename of ['', 'x'.repeat(256),3,{}])assert.throws(()=>parse('PUT','p',env('peng',{...payload('p'),originalFilename})),e=>e.code==='INVALID_ALBUM');
 const caption='e'+'\u0301'.repeat(9999);assert.equal(parse('PUT','p',env('peng',{...payload('p'),caption})).payload.caption,caption);
 for(const caption of ['中'.repeat(201),'e'+'\u0301'.repeat(10000)])assert.throws(()=>parse('PUT','p',env('peng',{...payload('p'),caption})),e=>e.code==='INVALID_ALBUM');
 for(const [date,precision]of [['2021-02-29','day'],['2020-02-30','day'],['2020-1','month'],['2020-01-01','year'],['2020','unknown'],['0000','year'],['2020-01-01T00:00:00Z','day']])assert.throws(()=>parse('PUT','p',env('peng',payload('p','original',date,precision))),e=>e.code==='INVALID_ALBUM');
 for(const extra of [{uploaderRole:'ping'},{sortOrder:2},{createdAt:'2000'},{hasOriginal:true}])assert.throws(()=>parse('PUT','p',env('peng',{...payload('p'),...extra})));
 for(const extra of [{assetId:'other'},{originalFilename:'new'},{originalTakenAt:'2000'}])assert.throws(()=>parse('PATCH','p',env('peng',{albumId:'p',photoDate:null,datePrecision:'unknown',caption:'',...extra},1)));
 assert.throws(()=>parse('DELETE','p',env('peng',{albumId:'p',confirm:false},1)));assert.throws(()=>parse('PUT','../p',env('peng',payload('../p'))));
 }finally{d.close()}
});

test('known compressed-only legacy bytes cannot become an original through a new album ID even after deletion',async()=>{
 const d=db(),m=await import('../src/features/album.mjs'),{importAlbumPhotos}=await import('../src/db/migrations/012-album.mjs');try{
 asset(d);importAlbumPhotos(d,{albumPhotos:[{id:'compressed-only',fileKey:'album/old/display.jpg',caption:'display only'}]},{keyMap:{'album/old/display.jpg':{assetId:'original',hasOriginal:false}}});
 const command=env('peng',payload('promoted'));assert.throws(()=>m.executeAlbumCommand(d,ctx('peng'),command,'PUT','promoted',now),e=>e.code==='ORIGINAL_REQUIRED');assert.equal(d.prepare('SELECT count(*) n FROM operation_receipts WHERE operation_id=?').get(command.operationId).n,0);assert.equal(d.prepare('SELECT count(*) n FROM album_photos').get().n,1);
 m.executeAlbumCommand(d,ctx('admin'),env('admin',{albumId:'compressed-only',confirm:true},1),'DELETE','compressed-only',now);
 assert.throws(()=>m.executeAlbumCommand(d,ctx('admin'),env('admin',payload('promoted')),'PUT','promoted',now),e=>e.code==='ORIGINAL_REQUIRED');assert.equal(d.prepare('SELECT count(*) n FROM album_photos').get().n,1);
 }finally{d.close()}
});

test('album fixed36 pages keep V57 tie order and support exclusive year month day filters without fake dates',async()=>{
 const d=db(),m=await import('../src/features/album.mjs');try{asset(d);for(let n=0;n<80;n++){const id='p'+String(n).padStart(3,'0');m.executeAlbumCommand(d,ctx('peng'),env('peng',payload(id)),'PUT',id,now)}
 for(const [id,date,precision]of [['year','2026','year'],['month','2026-10','month'],['unknown',null,'unknown'],['old','2025-12-31','day']])m.executeAlbumCommand(d,ctx('peng'),env('peng',payload(id,'original',date,precision)),'PUT',id,now);
 const q=s=>new URLSearchParams(s),first=m.readAlbum(d,ctx('peng'),q(''));assert.equal(first.photos.length,36);assert.equal(first.photos[0].id,'p079');assert.equal(first.dayCounts['2026-10-30'],80);let page=first,seen=[];while(true){seen.push(...page.photos.map(p=>p.id));if(page.nextCursor===null)break;page=m.readAlbum(d,ctx('peng'),q('cursor='+page.nextCursor))}assert.equal(new Set(seen).size,84);assert.equal(seen.at(-1),'unknown');
 const anchor=first.photos.at(-1);m.executeAlbumCommand(d,ctx('peng'),env('peng',{albumId:anchor.id,confirm:true},1),'DELETE',anchor.id,now);assert.equal(m.readAlbum(d,ctx('peng'),q('cursor='+first.nextCursor)).photos[0].id,'p043');
 const all=filter=>{let result=[],cursor;do{const params=q(filter);if(cursor)params.set('cursor',cursor);const p=m.readAlbum(d,ctx('peng'),params);result.push(...p.photos);cursor=p.nextCursor}while(cursor);return result};assert.equal(all('year=2026').length,81);assert.equal(all('month=2026-10').length,80);assert.equal(all('date=2026-10-30').length,79);
 for(const invalid of ['year=2026&month=2026-10','date=2021-02-29','limit=1','year=2026&year=2025','cursor=','cursor=!','month=2026-13'])assert.throws(()=>m.readAlbum(d,ctx('peng'),q(invalid)),e=>e.status===400);
 assert.throws(()=>m.readAlbum(d,ctx('peng'),q('year=2025&cursor='+first.nextCursor)),e=>e.code==='INVALID_CURSOR');
 }finally{d.close()}
});

test('legacy albumPhotos deterministic import preserves IDs raw unknown dates/uploader keys order timestamps and reuses mapped assets',async()=>{
 const d=db(),{importAlbumPhotos,convertAlbumPhotos}=await import('../src/db/migrations/012-album.mjs');try{asset(d);const source=[{id:'legacy:photo',fileKey:'album/old/display.jpg',thumbnailKey:'album/old/thumb.jpg',uploaderRole:'unknown-original',photoDate:'not-a-date',caption:'  old\n',sortOrder:9,originalFilename:'old.jpg',originalTakenAt:null,createdAt:null,updatedAt:null,future:{raw:[1,2]}},{id:'valid',file_key:'legacy-original',photo_date:'2000-02-29',uploader_role:'ping',caption:'day',sort_order:3,original_filename:'source.png',created_at:'2000-02-29T12:00:00Z',updated_at:'2000-03-01T12:00:00Z'}],keyMap={'album/old/display.jpg':{assetId:'original',hasOriginal:false},'legacy-original':{assetId:'original',hasOriginal:true}},input={albumPhotos:source};
 const converted=convertAlbumPhotos(input,{keyMap});assert.equal(JSON.parse(converted[0].payload_json).photoDate,null);assert.equal(JSON.parse(converted[0].payload_json).uploaderRole,null);assert.deepEqual(JSON.parse(converted[0].source_json),source[0]);
 assert.equal(importAlbumPhotos(d,input,{keyMap}).imported,2);assert.equal(importAlbumPhotos(d,input,{keyMap}).imported,0);assert.equal(d.prepare('SELECT count(*) n FROM media_assets').get().n,1);assert.equal(d.prepare('SELECT count(*) n FROM notifications').get().n,0);const rows=d.prepare('SELECT * FROM album_photos ORDER BY id').all();assert.ok(backupModule('album-photos',1).validate(rows));closure(d);
 const {readAlbumPhoto}=await import('../src/features/album.mjs');const unknown=readAlbumPhoto(d,ctx('peng'),'legacy:photo');assert.equal(unknown.hasOriginal,false);assert.equal(unknown.canEdit,false);assert.equal(unknown.createdAt,null);assert.equal(unknown.datePrecision,'unknown');assert.equal(readAlbumPhoto(d,ctx('ping'),'valid').photoDate,'2000-02-29');
 assert.throws(()=>importAlbumPhotos(d,{albumPhotos:[source[0],source[0]]},{keyMap}),/DUPLICATE_ALBUM_ID/);assert.equal(d.prepare('SELECT count(*) n FROM album_photos').get().n,2);
 assert.throws(()=>importAlbumPhotos(d,{albumPhotos:[{...source[0],caption:'changed'}]},{keyMap}),/ALBUM_IMPORT_COLLISION/);assert.throws(()=>convertAlbumPhotos(input,{keyMap:{}}),/ALBUM_MEDIA_MAPPING_REQUIRED/);
 const {executeAlbumCommand}=await import('../src/features/album.mjs');executeAlbumCommand(d,ctx('admin'),env('admin',{albumId:'legacy:photo',photoDate:'2001',datePrecision:'year',caption:'maintained after migration'},1),'PATCH','legacy:photo',now);assert.equal(importAlbumPhotos(d,input,{keyMap}).imported,0);assert.equal(readAlbumPhoto(d,ctx('admin'),'legacy:photo').caption,'maintained after migration');
 }finally{d.close()}
});
