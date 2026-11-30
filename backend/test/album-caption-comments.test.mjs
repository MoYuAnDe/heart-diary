import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import {DatabaseSync} from 'node:sqlite';
import {readAlbumComments,executeAlbumCommentCommand} from '../src/features/album-comments.mjs';
import {readAlbum,readAlbumPhoto,executeAlbumCommand} from '../src/features/album.mjs';
import {albumCommentsDDL} from '../src/db/migrations/017-album-comments.mjs';
import {albumCommentDeletionsDDL} from '../src/db/migrations/020-album-comment-deletions.mjs';

const peng={role:'peng',deviceId:'device',datasetEpoch:'epoch'};
const ping={...peng,role:'ping'};
const photo='legacy:photo';
const first='11111111-1111-4111-8111-111111111111';
const reply='22222222-2222-4222-8222-222222222222';
const createdAt='2021-03-12T00:00:00.000Z';
function fixture(t,caption,uploaderRole='peng') {
 const db=new DatabaseSync(':memory:');
 t.after(()=>db.close());
 db.exec(fs.readFileSync(new URL('../src/db/schema.sql',import.meta.url),'utf8'));
 db.exec(albumCommentsDDL+albumCommentDeletionsDDL);
 db.prepare('INSERT INTO dataset_meta VALUES (?,?)').run('fixture',24);
 db.prepare('INSERT INTO media_assets VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)')
  .run('asset','peng','originals/asset/hash',1,'hash','image/jpeg',1,1,'upload','hash',1,'verified',0);
 db.prepare('INSERT INTO album_photos VALUES (?,?,?,?,?,?,?)')
  .run(photo,'asset',JSON.stringify({id:photo,caption,uploaderRole,captionAuthorRole:uploaderRole,createdAt,mediaProvenance:{kind:'upload'}}),'{}',1,null,0);
 db.transaction=fn=>({immediate:()=>{
  db.exec('BEGIN IMMEDIATE');
  try{const result=fn();db.exec('COMMIT');return result;}catch(error){db.exec('ROLLBACK');throw error;}
 }});
 return db;
}
const read=(db,ctx=peng)=>readAlbumComments(db,ctx,photo);
const seed=(db,id,role,content,stamp=Date.parse(createdAt)+1)=>db.prepare('INSERT INTO album_comments VALUES (?,?,?,?,?,?,?,NULL)')
 .run(id,photo,role,content,stamp,stamp,1);
function change(db,actor,id,method,payload,expectedRevision,operationId,abort){
 return executeAlbumCommentCommand(db,actor,{deviceId:actor.deviceId,datasetEpoch:actor.datasetEpoch,
  payload,expectedRevision,operationId},method,photo,id,Date.parse(createdAt)+100,abort);
}

test('album list exposes live comment presence for both roles, including old captions',t=>{
 const db=fixture(t,'\t \n');
 const presence=actor=>readAlbum(db,actor).photos[0].hasComments;
 assert.equal(presence(peng),false);
 assert.equal(presence(ping),false);
 change(db,ping,null,'POST',{commentId:reply,content:'一条有效留言'},null,'comment-create');
 assert.equal(presence(peng),true);
 assert.equal(presence(ping),true);
 change(db,ping,reply,'DELETE',{confirm:'这个操作无法撤销。'},1,'comment-delete');
 assert.equal(presence(peng),false);
 assert.equal(presence(ping),false);

 const legacy=fixture(t,'旧说明');
 const caption=read(legacy).captionComment;
 assert.equal(readAlbum(legacy,ping).photos[0].hasComments,true);
 change(legacy,peng,caption.id,'DELETE',{confirm:'这个操作无法撤销。'},1,'caption-delete');
 assert.equal(readAlbum(legacy,ping).photos[0].hasComments,false);
 legacy.prepare("UPDATE album_photos SET payload_json=json_remove(json_set(payload_json,'$.caption','原说明'),'$.captionCommentId')").run();
 assert.equal(read(legacy).captionComment,null);
 assert.equal(readAlbum(legacy,ping).photos[0].hasComments,false);
});

test('empty captions stay empty and unattributed historical text stays intact',t=>{
 const empty=fixture(t,'');
 assert.deepEqual(read(empty),{photoId:photo,comments:[],captionComment:null});
 const old=fixture(t,'  旧说明\n原样保留  ',null);
 seed(old,reply,'ping','回复');
 const legacy=read(old).captionComment;
 assert.equal(legacy.content,'  旧说明\n原样保留  ');
 assert.equal(legacy.role,null);
 assert.equal(legacy.canEdit,false);
 assert.deepEqual(read(old,ping).captionComment,legacy);
 assert.deepEqual(read(old).comments.map(row=>row.id),[reply]);
 assert.throws(()=>change(old,peng,legacy.id,'PATCH',{content:'改写'},1,'edit'),{status:403});
});

test('both roles read the same caption; only its owner can update and delete it',t=>{
 const db=fixture(t,'最早的说明');
 seed(db,reply,'ping','回复');
 const caption=read(db).captionComment;
 assert.equal(read(db,ping).captionComment.id,caption.id);
 assert.equal(read(db,ping).captionComment.canEdit,false);
 assert.equal(caption.canDelete,true);
 assert.throws(()=>change(db,ping,caption.id,'PATCH',{content:'越权'},1,'deny'),{status:403});
 assert.throws(()=>change(db,peng,caption.id,'PATCH',{content:'撤销事务'},1,'abort',()=>true),{status:503});
 assert.equal(read(db).captionComment.content,'最早的说明');
 change(db,peng,caption.id,'PATCH',{content:'更新后的首条留言'},1,'update');
 assert.equal(read(db,ping).captionComment.content,'更新后的首条留言');
 assert.equal(readAlbumPhoto(db,ping,photo).caption,'更新后的首条留言');
 change(db,peng,caption.id,'DELETE',{confirm:'这个操作无法撤销。'},2,'remove');
 assert.equal(change(db,peng,caption.id,'DELETE',{confirm:'这个操作无法撤销。'},2,'remove').replayed,true);
 assert.equal(read(db,ping).captionComment,null);
 assert.equal(readAlbumPhoto(db,ping,photo).caption,'');
 assert.deepEqual(read(db,ping).comments.map(row=>row.id),[reply]);
});

test('a legacy photo editor can set the caption after a first-comment deletion',t=>{
 const db=fixture(t,'旧说明');
 const caption=read(db).captionComment;
 change(db,peng,caption.id,'DELETE',{confirm:'这个操作无法撤销。'},1,'remove');
 const visible=readAlbumPhoto(db,peng,photo);
 executeAlbumCommand(db,peng,{operationId:'old-client-change',deviceId:peng.deviceId,datasetEpoch:peng.datasetEpoch,
  expectedRevision:visible.revision,payload:{albumId:photo,caption:'旧说明',photoDate:null,datePrecision:'unknown'}},'PATCH',photo,Date.parse(createdAt)+200);
 assert.equal(read(db,ping).captionComment.content,'旧说明');
 assert.notEqual(read(db,ping).captionComment.id,caption.id);
});

test('legacy uploader alone does not grant ownership of an imported caption',t=>{
 const db=fixture(t,'迁入的说明');
 db.prepare("UPDATE album_photos SET payload_json=json_remove(json_set(payload_json,'$.mediaProvenance.kind','legacy-mapping'),'$.captionAuthorRole') WHERE id=?").run(photo);
 assert.equal(read(db).captionComment.canEdit,false);
 assert.equal(read(db).captionComment.role,null);
 assert.equal(read(db).captionComment.createdAt,null);
});

test('a corresponding real comment retains first position after edit and cannot resurrect on delete',t=>{
 const db=fixture(t,'历史说明');
 seed(db,reply,'ping','其他留言',0);
 seed(db,first,'peng','历史说明');
 assert.equal(read(db).captionComment.id,first);
 change(db,peng,first,'PATCH',{content:'已编辑'},1,'edit');
 assert.equal(read(db,ping).captionComment.id,first);
 assert.equal(read(db,ping).captionComment.content,'已编辑');
 change(db,peng,first,'DELETE',{confirm:'这个操作无法撤销。'},2,'delete');
 assert.equal(read(db,ping).captionComment,null);
});

test('an old client updating a photo caption invalidates an in-flight comment edit',t=>{
 const db=fixture(t,'旧说明');
 const caption=read(db).captionComment;
 db.prepare("UPDATE album_photos SET revision=2,payload_json=json_set(payload_json,'$.caption','刚更新的说明') WHERE id=?").run(photo);
 assert.throws(()=>change(db,peng,caption.id,'PATCH',{content:'旧版本编辑'},caption.revision,'stale'),{status:409,code:'REVISION_CONFLICT'});
 assert.equal(read(db,ping).captionComment.content,'刚更新的说明');
});
