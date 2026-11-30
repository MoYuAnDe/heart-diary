import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import Database from '../src/db/sqlite.mjs';
import {openDatabase} from '../src/db/worker.mjs';
import {checkSchema,digests,rows} from '../src/backup/policy.mjs';
import {closure} from '../src/backup/closure.mjs';
import {copyBusinessDatabase} from '../src/backup/snapshot.mjs';
import {moduleDeclaration,verifyModuleBundle} from '../src/backup/modules.mjs';
import {executeAlbumCommand} from '../src/features/album.mjs';
import {executeAlbumCommentCommand,readAlbumComments} from '../src/features/album-comments.mjs';
import {readAdminDeletions} from '../src/admin/audit.mjs';

test('v20 to v21 keeps old records and the normal business copy preserves new photo comment deletion evidence',t=>{
  const directory=fs.mkdtempSync(path.join(os.tmpdir(),'photo-comment-deletions-'));
  t.after(()=>fs.rmSync(directory,{recursive:true,force:true}));
  const publication={schemaVersion:20,dataRootId:'isolated-1054',datasetEpoch:'epoch-1054',
    dbRelativePath:'roots/isolated-1054/db/main.sqlite'};
  const ctx={role:'peng',deviceId:'peng-fixture-1054',datasetEpoch:publication.datasetEpoch};
  const withAudit=pub=>({...ctx,adminAudit:{publication:pub,meta:{requestId:'audit-fixture-1054'}}});
  const command=(payload,expectedRevision=null)=>({operationId:randomUUID(),deviceId:ctx.deviceId,
    datasetEpoch:ctx.datasetEpoch,expectedRevision,payload});
  const now=1_800_000_000_000,photoId='photo-fixture',assetId='asset-fixture',sha='a'.repeat(64);
  const photo={albumId:photoId,assetId,photoDate:'2026-10-20',datePrecision:'day',caption:'合成照片说明',originalFilename:null};
  const oldCommentId=randomUUID(),newCommentId=randomUUID();
  let db=openDatabase(publication,directory);
  try{
    db.prepare('INSERT INTO media_assets VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)').run(
      assetId,'peng','originals/'+assetId+'/'+sha,50,sha,'image/png',4,4,'upload',sha,1,'verified',now);
    executeAlbumCommand(db,withAudit(publication),command(photo),'PUT',photoId,now);
    executeAlbumCommentCommand(db,withAudit(publication),command({commentId:oldCommentId,content:'Schema 20 合成旧留言'}),
      'POST',photoId,null,now+1);
    const confirm={confirm:'这个操作无法撤销。'};
    executeAlbumCommentCommand(db,withAudit(publication),command(confirm,1),'DELETE',photoId,oldCommentId,now+2);
    const before=digests(db),metadata=db.prepare('SELECT * FROM dataset_meta').get();
    assert.equal(checkSchema(db),20);
    db.close();

    const upgraded={...publication,schemaVersion:21};
    db=openDatabase(upgraded,directory);
    assert.equal(checkSchema(db),21);
    assert.deepEqual(db.prepare('SELECT * FROM dataset_meta').get(),{...metadata,schema_version:21});
    const {album_comment_delete_history:empty,...same}=digests(db);
    assert.deepEqual(same,before);
    assert.equal(empty.rows,0);
    assert.equal(readAlbumComments(db,ctx,photoId,oldCommentId).content,null);
    assert.equal(readAdminDeletions(db,new URLSearchParams('type=album_comment')).events[0].summary,null);

    const actor=withAudit(upgraded);
    executeAlbumCommentCommand(db,actor,command({commentId:newCommentId,content:'删除之前已保存的合成正文'}),
      'POST',photoId,null,now+3);
    executeAlbumCommentCommand(db,actor,command(confirm,1),'DELETE',photoId,newCommentId,now+4);
    const expected=rows(db,'album_comment_delete_history');
    assert.equal(expected.length,1);
    assert.equal(expected[0].comment_id,newCommentId);
    assert.equal(expected[0].content,'删除之前已保存的合成正文');
    assert.equal(rows(db,'album_comments').find(c=>c.id===newCommentId).content,null);
    const bundle=moduleDeclaration(21);
    assert.equal(bundle.moduleSchemaVersions['album-comment-deletions'],1);
    assert.equal(verifyModuleBundle({...bundle,source:{schemaVersion:21}}),true);
    const copy=path.join(directory,'business.sqlite');
    copyBusinessDatabase(db,copy,21,digests(db),closure(db));
    const restored=new Database(copy,{readonly:true});
    try{
      assert.equal(checkSchema(restored),21);
      assert.deepEqual(rows(restored,'album_comment_delete_history'),expected);
      assert.deepEqual(digests(restored),digests(db));
      assert.equal(restored.prepare('SELECT count(*) AS n FROM operation_receipts').get().n,0);
      assert.equal(closure(restored).assets.length,1);
    }finally{restored.close();}
  }finally{if(db.open)db.close();}
});
