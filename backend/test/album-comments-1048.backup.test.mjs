import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import crypto from 'node:crypto';
import {fileURLToPath} from 'node:url';
import {spawnSync} from 'node:child_process';
import Database from '../../tools/runtime/database.mjs';
import {openDatabase} from '../src/db/worker.mjs';
import {importAlbumPhotos} from '../src/db/migrations/012-album.mjs';
import {checkSchema,digests,rows} from '../src/backup/policy.mjs';
import {verifyBundle,identity} from '../src/backup/verify.mjs';
import {prepareRestore} from '../src/restore/prepare.mjs';
import {readAlbumPhoto} from '../src/features/album.mjs';
import {executeAlbumCommentCommand,readAlbumComments} from '../src/features/album-comments.mjs';

const modulePath=(name)=>fileURLToPath(new URL(name,import.meta.url));
const publication={
 protocolVersion:1,publicationId:'album-backup-1048',parentPublicationId:null,dataRootId:'album-source-1048',
 datasetEpoch:'source-epoch-1048',authGeneration:'source-auth-1048',schemaVersion:17,
 dbRelativePath:'roots/album-source-1048/db/main.sqlite',mediaRelativePath:'roots/album-source-1048/media',
 rootManifestSha256:'0'.repeat(64)
};
const png=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=','base64');
const sha=crypto.createHash('sha256').update(png).digest('hex'),asset='album-fixture-1048';
const relative='originals/'+asset+'/'+sha;
const oldPhoto={id:'legacy:fixture-1048',fileKey:'album/legacy-1048.jpg',caption:'  旧说明\n未记录作者及时间 ',uploaderRole:'unknown',createdAt:null,updatedAt:null};
const photoId=oldPhoto.id;
const peng={role:'peng',deviceId:'peng-fixture-1048',datasetEpoch:publication.datasetEpoch};
const ping={role:'ping',deviceId:'ping-fixture-1048',datasetEpoch:publication.datasetEpoch};
const envelope=(ctx,payload,expectedRevision=null)=>({operationId:crypto.randomUUID(),deviceId:ctx.deviceId,datasetEpoch:ctx.datasetEpoch,expectedRevision,payload});
function room(p,uid=0,gid=20000,mode=0o2750){fs.mkdirSync(p,{recursive:true,mode});fs.chownSync(p,uid,gid);fs.chmodSync(p,mode)}
function share(p){fs.chownSync(p,0,20000);fs.chmodSync(p,0o640)}
function snapshot(pub,id){
 const config='/publication/'+id+'.json';
 fs.writeFileSync(config,JSON.stringify({backupId:id,sourceRoot:'/source',publication:pub}));
 fs.writeFileSync('/publication/backup-gate.json',JSON.stringify({publicationId:pub.publicationId,dataRootId:pub.dataRootId,state:'BACKUP'}));
 share(config);share('/publication/backup-gate.json');
 const r=spawnSync(process.execPath,[modulePath('./support/run-as.mjs'),'10002','10003',modulePath('../src/backup/worker.mjs'),config],{encoding:'utf8',timeout:30000});
 assert.equal(r.status,0,r.stdout||r.stderr||String(r.error));
 const output=JSON.parse(r.stdout);
 assert.equal(output.sourceWriteDenied,true);
 assert.equal(output.sourceUnchanged,true);
 return verifyBundle(output.bundle);
}

test('native v17 → v18 migration and backup-only fresh-root recovery preserve the photo, caption, comments and tombstones',()=>{
 // Run only in an isolated test container: /runtime is a new scratch volume and /source its read-only alias.
 assert.ok(fs.existsSync('/source'));
 assert.deepEqual(fs.readdirSync('/runtime'),[]);
 assert.deepEqual(fs.readdirSync('/publication'),[]);
 process.umask(0o027);
 room('/runtime');room('/runtime/roots');room('/runtime/roots/'+publication.dataRootId);room('/runtime/roots/'+publication.dataRootId+'/db');
 room('/publication');room('/vault',10002,10003,0o750);
 const sourcePath='/runtime/'+publication.dbRelativePath,original='/runtime/'+publication.mediaRelativePath+'/'+relative;
 room(original.slice(0,original.lastIndexOf('/')));fs.writeFileSync(original,png);share(original);
 let db=openDatabase(publication);const fixed=1760000000000;
 try{
  assert.equal(checkSchema(db),17);
  db.prepare('INSERT INTO media_assets VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)').run(asset,'peng',relative,png.length,sha,'image/png',1,1,'upload',sha,1,'verified',0);
  assert.equal(importAlbumPhotos(db,{albumPhotos:[oldPhoto]},{keyMap:{[oldPhoto.fileKey]:{assetId:asset,hasOriginal:true}}}).imported,1);
  const before=digests(db),rawAlbum=rows(db,'album_photos');
  for(const suffix of ['', '-wal', '-shm'])share(sourcePath+suffix);
  const oldBackup=snapshot(publication,'album-1048-schema17');
  assert.deepEqual(oldBackup.manifest.businessDigests,before);
  assert.equal(oldBackup.manifest.includedModules.includes('album-comments'),false);
  db.close();
  const upgraded={...publication,schemaVersion:18};
  db=openDatabase(upgraded);
  assert.equal(checkSchema(db),18);
  assert.equal(db.prepare('SELECT schema_version FROM dataset_meta').get().schema_version,18);
  assert.deepEqual(rows(db,'album_photos'),rawAlbum);
  assert.deepEqual(readAlbumComments(db,peng,photoId).comments,[]);
  assert.deepEqual(Object.fromEntries(Object.entries(digests(db)).filter(([name])=>name!=='album_comments')),before);
  const a=crypto.randomUUID(),b=crypto.randomUUID();
  const write=(ctx,method,id,payload,revision=null)=>executeAlbumCommentCommand(db,ctx,envelope(ctx,payload,revision),method,photoId,id,fixed);
  write(peng,'POST',null,{commentId:a,content:'保存并恢复的合成留言'});
  write(ping,'POST',null,{commentId:b,content:'删除后的合成留言'});
  write(ping,'DELETE',b,{confirm:'这个操作无法撤销。'},1);
  const expected=rows(db,'album_comments');
  for(const suffix of ['', '-wal', '-shm'])share(sourcePath+suffix);
  const backup=snapshot(upgraded,'album-1048-schema18');
  assert.deepEqual(backup.manifest.businessDigests,digests(db));
  assert.equal(backup.manifest.source.schemaVersion,18);
  assert.equal(backup.manifest.moduleSchemaVersions['album-comments'],1);
  assert.ok(backup.manifest.requiredCapabilities.includes('album-comments-v1'));
  assert.equal(backup.manifest.businessDigests.album_comments.rows,2);
  assert.equal(backup.authRows,0);
  const bundle='/vault/completed/'+backup.manifest.backupId;
  const fresh='/runtime/experiments/album-restore-1048';
  room(fresh+'/control');room(fresh+'/roots');
  const legacyRoot='/runtime/experiments/album-legacy-restore-1048';
  room(legacyRoot+'/control');room(legacyRoot+'/roots');
  const legacyPublication=prepareRestore(legacyRoot,'/vault/completed/'+oldBackup.manifest.backupId,null).publication;
  const legacyDb=new Database(legacyRoot+'/'+legacyPublication.dbRelativePath,{readonly:true});
  try{
   assert.equal(checkSchema(legacyDb),17);
   assert.deepEqual(rows(legacyDb,'album_photos'),rawAlbum);
   assert.equal(readAlbumPhoto(legacyDb,ping,photoId).caption,oldPhoto.caption);
  }finally{legacyDb.close()}
  const restored=prepareRestore(fresh,bundle,null).publication;
  assert.notEqual(restored.datasetEpoch,upgraded.datasetEpoch);
  assert.equal(restored.schemaVersion,18);
  const restoredDb=new Database(fresh+'/'+restored.dbRelativePath);
  try{
   assert.deepEqual(digests(restoredDb),backup.manifest.businessDigests);
   assert.deepEqual(rows(restoredDb,'album_photos'),rawAlbum);
   assert.deepEqual(rows(restoredDb,'album_comments'),expected);
   assert.deepEqual(readAlbumComments(restoredDb,ping,photoId).comments.map(c=>[c.id,c.content,c.canEdit]),[[a,'保存并恢复的合成留言',false]]);
   assert.equal(readAlbumComments(restoredDb,ping,photoId,b).content,null);
   assert.equal(readAlbumPhoto(restoredDb,ping,photoId).caption,oldPhoto.caption);
   assert.equal(readAlbumPhoto(restoredDb,ping,photoId).createdAt,null);
   assert.deepEqual(identity(fresh+'/'+restored.mediaRelativePath+'/'+relative),{bytes:png.length,sha256:sha});
   assert.equal(restoredDb.prepare('SELECT count(*) n FROM operation_receipts').get().n,0);
   const restoredRole={...ping,datasetEpoch:restored.datasetEpoch};
   const revive=ctx=>executeAlbumCommentCommand(restoredDb,restoredRole,envelope(ctx,{commentId:b,content:'revival attempt'}),'POST',photoId,null,fixed);
   assert.throws(()=>revive(ping),{code:'DATASET_CHANGED'});
   assert.throws(()=>revive(restoredRole),{code:'COMMENT_DELETED'});
  }finally{restoredDb.close()}
 }finally{if(db.open)db.close()}
});
