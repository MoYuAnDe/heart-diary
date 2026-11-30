import assert from 'node:assert/strict';
import fs from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {createHash} from 'node:crypto';
import {spawnSync} from 'node:child_process';
import test from 'node:test';
import {openDatabase} from '../src/db/worker.mjs';
import {planSitesMerge,commitSitesMerge,stageSitesMedia,publishSitesMedia,sitesSource} from '../src/import/sites-merge.mjs';
import {closure} from '../src/backup/closure.mjs';
import {openMedia} from '../src/media/read.mjs';
import {putPrivateDraft,putPrivateDraftFile} from '../src/features/private-drafts.mjs';

function fixture(t,schemaVersion=24) {
  const base=fs.mkdtempSync(join(tmpdir(),'hd-sites-authoritative-'));
  const db=openDatabase({schemaVersion,dataRootId:'fixture',dbRelativePath:'db.sqlite'},base);
  t.after(()=>{db.close();fs.rmSync(base,{recursive:true,force:true});});
  return db;
}
const entry=(text='source diary')=>({id:'source-entry',date:'2026-11-18',time:'10:02',text,why:'',author:0,authorRole:'peng'});
const input=(text='source diary',extra={})=>({source:sitesSource,files:[],data:{diary:{payload:{entries:[entry(text)]}},...extra}});
const apply=(db,p,id)=>commitSitesMerge(db,p,[],{jobId:id,source:sitesSource,fingerprint:id.padEnd(64,'a'),at:1795050000000});
const sha256=bytes=>createHash('sha256').update(bytes).digest('hex');
const stamp='2026-11-18T10:02:00Z';

function mediaFixture(t){
  const root=fs.mkdtempSync(join(tmpdir(),'hd-sites-authoritative-media-'));
  t.after(()=>fs.rmSync(root,{recursive:true,force:true}));
  const bundle=join(root,'bundle'),mediaRoot=join(root,'media');fs.mkdirSync(bundle);
  const files=['red','blue','green'].map(color=>{
    const generated=spawnSync('python3',['-c','from PIL import Image;import sys;Image.new("RGB",(12,12),sys.argv[1]).save(sys.stdout.buffer,"PNG")',color]);
    assert.equal(generated.status,0,generated.stderr.toString());
    const bytes=generated.stdout,backupPath=color+'.png';fs.writeFileSync(join(bundle,backupPath),bytes);
    return {fileKey:color,backupPath,sha256:sha256(bytes),size:bytes.length,contentType:'image/png'};
  });
  const applyMedia=(db,p,id)=>{
    const stage=join(root,'stage-'+id),staged=stageSitesMedia(p,bundle,stage);
    publishSitesMedia(staged,stage,mediaRoot);
    return commitSitesMerge(db,p,staged,{jobId:id,source:sitesSource,fingerprint:sha256(id),at:1795050000000});
  };
  return {files,mediaRoot,applyMedia};
}

function tableState(db,tables){
  return Object.fromEntries(tables.map(table=>[table,db.prepare('SELECT * FROM '+table).all().sort((a,b)=>JSON.stringify(a).localeCompare(JSON.stringify(b)))]));
}
const fullDatabaseState=db=>tableState(db,db.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name").all().map(r=>r.name));

test('backup priority replaces proven source content with history and remains idempotent',t=>{
  const db=fixture(t),first=planSitesMerge(db,input());
  apply(db,first,'first');
  const changed=planSitesMerge(db,{...input('new source text'),conflictPolicy:'prefer-backup'});
  assert.equal(changed.preview.counts.replace,1);
  const result=apply(db,changed,'second');
  assert.equal(result.replaced,1);
  const target=JSON.parse(db.prepare('SELECT payload FROM diary').get().payload).entries[0];
  assert.equal(target.text,'new source text');
  assert.equal(db.prepare('SELECT revision FROM entity_versions').get().revision,2);
  assert.equal(JSON.parse(db.prepare('SELECT snapshot_json FROM entity_history').get().snapshot_json).entry.text,'source diary');
  assert.equal(db.prepare('SELECT count(*) n FROM notifications').get().n,0);
  assert.deepEqual(apply(db,changed,'second'),result);
  assert.equal(planSitesMerge(db,{...input('new source text'),conflictPolicy:'prefer-backup'}).preview.counts.skip,1);
  assert.equal(db.prepare('SELECT count(*) n FROM sites_import_runs').get().n,2);
  closure(db);
});

test('source priority does not change the author of an existing object',t=>{
  const db=fixture(t);apply(db,planSitesMerge(db,input()),'first');
  const changed=input('wrong owner');changed.data.diary.payload.entries[0].author=1;changed.data.diary.payload.entries[0].authorRole='ping';
  const p=planSitesMerge(db,{...changed,conflictPolicy:'prefer-backup'});
  assert.equal(p.preview.counts.conflict,1);
  assert.equal(p.preview.counts.replace,0);
  assert.throws(()=>apply(db,p,'wrong-owner'),/SITES_REVIEW_BLOCKED/);
  assert.equal(JSON.parse(db.prepare('SELECT payload FROM diary').get().payload).entries[0].authorRole,'peng');
});

test('all source mood options are imported with their enabled state even when unreferenced',t=>{
  const db=fixture(t),p=planSitesMerge(db,{source:sitesSource,files:[],data:{diary:{payload:{entries:[]}},entryMoodOptions:[
    {id:'unused-on',label:'calm',enabled:true,sortOrder:1},
    {id:'unused-off',label:'retired',enabled:false,sortOrder:2}]}});
  assert.equal(p.preview.counts.add,2);
  apply(db,p,'catalog');
  assert.deepEqual(db.prepare("SELECT label,enabled FROM entry_moods WHERE id IN (SELECT target_id FROM sites_import_map WHERE kind='mood') ORDER BY sort_order").all(),[{label:'calm',enabled:1},{label:'retired',enabled:0}]);
  closure(db);
});

test('a profile change invalidates a preview and a failed import leaves no partial write',t=>{
  const db=fixture(t),p=planSitesMerge(db,input());
  db.prepare("INSERT INTO profiles VALUES ('peng','changed',NULL,1,0)").run();
  assert.throws(()=>apply(db,p,'stale'),/BACKUP_TARGET_CHANGED/);
  assert.equal(db.prepare('SELECT count(*) n FROM entity_versions').get().n,0);
  assert.equal(db.prepare('SELECT count(*) n FROM sites_import_runs').get().n,0);
});

test('a Schema 27 footprint change invalidates an existing import preview',t=>{
  const db=fixture(t,27),p=planSitesMerge(db,input());
  db.prepare("INSERT INTO visited_cities VALUES ('310000',NULL,'',1,0,0,NULL)").run();
  assert.throws(()=>apply(db,p,'stale-footprints'),/BACKUP_TARGET_CHANGED/);
  assert.equal(db.prepare('SELECT count(*) n FROM sites_import_runs').get().n,0);
});

test('replacing source photos retains old originals, historical attachment identities and media closure',t=>{
  const db=fixture(t),{files,mediaRoot,applyMedia}=mediaFixture(t);
  const photo=(id,fileKey,sortOrder)=>({id,entryId:'source-entry',uploaderRole:'peng',state:'ready',fileKey,sortOrder});
  const first={...input(),files,data:{...input().data,entryPhotos:[photo('photo-a','red',0),photo('photo-b','blue',1)]}};
  applyMedia(db,planSitesMerge(db,first),'photos-first');
  const before=JSON.parse(db.prepare('SELECT payload FROM diary').get().payload).entries[0];
  const second={...first,conflictPolicy:'prefer-backup',data:{...first.data,entryPhotos:[photo('photo-b','blue',0),photo('photo-a','green',1)]}};
  const p=planSitesMerge(db,second);assert.equal(p.preview.counts.replace,1);applyMedia(db,p,'photos-replace');
  const current=JSON.parse(db.prepare('SELECT payload FROM diary').get().payload).entries[0];
  const snapshot=JSON.parse(db.prepare('SELECT snapshot_json FROM entity_history').get().snapshot_json);
  assert.deepEqual(snapshot.entry.photos,before.photos);
  const hashFor=id=>db.prepare('SELECT sha256 FROM media_assets WHERE asset_id=?').get(id).sha256;
  assert.deepEqual(current.photos.map(p=>hashFor(p.assetId)),[files[1].sha256,files[2].sha256]);
  assert.deepEqual(snapshot.entry.photos.map(p=>hashFor(p.assetId)),[files[0].sha256,files[1].sha256]);
  assert.equal(current.photos[0].attachmentId,before.photos[1].attachmentId);
  assert.notEqual(current.photos[1].attachmentId,before.photos[0].attachmentId);
  assert.deepEqual(db.prepare('SELECT asset_id FROM history_media ORDER BY asset_id').all().map(r=>r.asset_id),before.photos.map(p=>p.assetId).sort());
  assert.equal(db.prepare('SELECT state FROM entry_photos WHERE attachment_id=?').get(before.photos[0].attachmentId).state,'detached');
  assert.deepEqual(closure(db).assets.map(a=>a.sha256).sort(),files.map(f=>f.sha256).sort());
  assert.equal(sha256(openMedia(db,{role:'peng'},mediaRoot,before.photos[0].assetId,'original',{}).bytes),files[0].sha256);
  assert.equal(planSitesMerge(db,second).preview.counts.skip,1);
});

test('replacing comments records every prior payload with consecutive revisions without rewriting the parent',t=>{
  const db=fixture(t),comment=content=>({id:'source-comment',entryId:'source-entry',role:'ping',content,createdAt:stamp,updatedAt:stamp,legacy:false,stickerId:null,moodOptionId:null});
  const sourceInput=content=>({...input(),conflictPolicy:'prefer-backup',data:{...input().data,entryComments:[comment(content)]}});
  apply(db,planSitesMerge(db,sourceInput('first comment')),'comment-first');
  for(const [index,content] of ['second comment','third comment'].entries()){
    const p=planSitesMerge(db,sourceInput(content));assert.equal(p.preview.modules.comment.replace,1);assert.equal(p.preview.modules.entry.skip,1);
    apply(db,p,'comment-update-'+index);closure(db);
  }
  const row=db.prepare('SELECT * FROM entry_comments').get(),history=db.prepare('SELECT * FROM entry_comment_history ORDER BY from_revision').all();
  assert.equal(row.revision,3);assert.equal(JSON.parse(row.payload_json).content,'third comment');
  assert.deepEqual(history.map(h=>[h.from_revision,h.to_revision,JSON.parse(h.snapshot_json).content]),[[1,2,'first comment'],[2,3,'second comment']]);
  assert.equal(db.prepare('SELECT count(*) n FROM entity_history').get().n,0);
  assert.equal(db.prepare('SELECT revision FROM entity_versions').get().revision,1);
  assert.equal(planSitesMerge(db,sourceInput('third comment')).preview.counts.skip,2);
});

test('a business write failure rolls back earlier media, catalog, entry, comment, maps and audit writes',t=>{
  const db=fixture(t),{files,applyMedia}=mediaFixture(t);
  db.exec("CREATE TRIGGER reject_profile_fixture BEFORE INSERT ON profiles BEGIN SELECT RAISE(ABORT,'fixture_business_failure'); END;");
  const before=fullDatabaseState(db);
  const data={diary:{payload:{entries:[{...entry(),photo:{fileKey:'red'},moodOptionId:'new-mood'}],profiles:[{name:'P',avatar:{fileKey:'blue'}},{name:'Q',avatar:null}]}},
    entryMoodOptions:[{id:'new-mood',label:'calm',enabled:true,sortOrder:0}],entryComments:[{id:'new-comment',entryId:'source-entry',role:'ping',content:'synthetic comment',createdAt:stamp,updatedAt:stamp}]};
  const p=planSitesMerge(db,{source:sitesSource,files,data});assert.equal(p.preview.blocked,false);
  assert.throws(()=>applyMedia(db,p,'rollback-mid-business'),/fixture_business_failure/);
  assert.deepEqual(fullDatabaseState(db),before);
  assert.equal(db.prepare('SELECT count(*) n FROM sites_import_runs').get().n,0);
  db.exec('DROP TRIGGER reject_profile_fixture');
  closure(db);
});

test('historical notification import leaves existing identity, drafts and delivery queues byte-for-byte unchanged',t=>{
  const db=fixture(t);apply(db,planSitesMerge(db,input()),'existing-entry');
  const existingEntry=JSON.parse(db.prepare('SELECT payload FROM diary').get().payload).entries[0].id;
  db.prepare('INSERT INTO credentials VALUES (?,?,?)').run('peng','fixture-password-hash','{"fixture":true}');
  db.prepare('INSERT INTO devices VALUES (?,?,?,?,?)').run('device-existing','peng','fixture-credential-hash','active',1);
  db.prepare('INSERT INTO device_sessions VALUES (?,?,?,?,?,?,?,?,?)').run('session-existing','peng','device-existing','fixture-token-hash',4,'epoch-existing','auth-existing',null,9999999999999);
  db.prepare('INSERT INTO auth_device_activity VALUES (?,?,?,?)').run('device-existing','Existing phone',3,4);
  db.prepare('INSERT INTO auth_installations VALUES (?,?,?,?,?,?,?,?,?,?,?,?)').run('install-existing','registration-existing','fixture-public-key','Existing phone','bound','device-existing',3,2,null,1,2,4);
  db.prepare('INSERT INTO login_attempts VALUES (?,?,?)').run('attempt-existing',2,100);
  const ctx={role:'peng',deviceId:'device-existing',datasetEpoch:'epoch-existing'},draftBytes=Buffer.from('synthetic retained draft attachment'),draftHash=sha256(draftBytes);
  putPrivateDraftFile(db,ctx,draftHash,draftBytes);
  putPrivateDraft(db,ctx,'diary','draft-existing',{mutationId:'mutation-existing',parentMutationId:null,editedAt:1795050000000,targetId:null,state:'active',content:{text:'private unsent fixture'},attachments:[draftHash]},1795050000000);
  db.prepare('INSERT INTO notifications VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)').run('native-notice','native-event','ping','peng','entry_created','entry',existingEntry,null,'native unread',1,null,'{}',1,null);
  const protectedTables=['credentials','devices','device_sessions','auth_device_activity','auth_installations','auth_device_challenges','login_attempts','private_draft_files','private_draft_revisions','private_draft_heads'];
  const securityBefore=tableState(db,protectedTables),deliveryTables=['message_stream_heads','message_stream_entries'],deliveryBefore=tableState(db,deliveryTables);
  const data={diary:{payload:{entries:[{...entry(),id:'incoming-entry'}]}},notifications:[{id:'historical-unread',eventKey:'historical-event',recipientRole:'ping',actorRole:'peng',type:'entry_created',entityType:'entry',entityId:'incoming-entry',createdAt:stamp,readAt:null,metadata:{}}]};
  const p=planSitesMerge(db,{source:sitesSource,data,files:[],conflictPolicy:'prefer-backup'});assert.equal(p.preview.blocked,false);apply(db,p,'history-into-nonempty');
  assert.deepEqual(tableState(db,protectedTables),securityBefore);
  const imported=db.prepare("SELECT n.* FROM notifications n JOIN sites_import_map m ON m.target_id=n.id AND m.kind='notification' WHERE m.source_id='historical-unread'").get();
  assert.equal(imported.read_at,null);assert.equal(db.prepare('SELECT count(*) n FROM notifications').get().n,2);closure(db);
  assert.deepEqual(tableState(db,deliveryTables),deliveryBefore);
});

test('changing a mapped sticker image cannot silently replace the image shown by historical entries',t=>{
  const db=fixture(t),{files,applyMedia}=mediaFixture(t);
  const sourceInput=color=>({source:sitesSource,files,conflictPolicy:'prefer-backup',data:{diary:{payload:{entries:[{...entry(),stickerId:'source-sticker'}]}},
    stickers:[{id:'source-sticker',name:'synthetic sticker',fileKey:color,state:'ready',enabled:true,sortOrder:0}]}});
  applyMedia(db,planSitesMerge(db,sourceInput('red')),'sticker-initial');
  const first=JSON.parse(db.prepare('SELECT payload FROM diary').get().payload).entries[0],oldSticker=first.stickerId,
    stickerHash=id=>db.prepare('SELECT a.sha256 FROM stickers s JOIN media_assets a ON a.asset_id=s.asset_id WHERE s.id=?').get(id)?.sha256;
  assert.equal(stickerHash(oldSticker),files[0].sha256);
  const p=planSitesMerge(db,sourceInput('blue'));
  if(p.preview.blocked){
    assert.ok(p.preview.items.some(i=>['conflict','unsupported'].includes(i.action)));
    assert.throws(()=>applyMedia(db,p,'sticker-change'),/SITES_REVIEW_BLOCKED/);
    assert.equal(stickerHash(oldSticker),files[0].sha256);closure(db);return;
  }
  applyMedia(db,p,'sticker-change');
  const historical=JSON.parse(db.prepare('SELECT snapshot_json FROM entity_history ORDER BY to_revision LIMIT 1').get().snapshot_json).entry;
  assert.equal(stickerHash(historical.stickerId),files[0].sha256,'historical entry must still resolve to the original red sticker');
  const current=JSON.parse(db.prepare('SELECT payload FROM diary').get().payload).entries[0];
  assert.equal(stickerHash(current.stickerId),files[1].sha256);
  assert.ok(closure(db).assets.some(a=>a.sha256===files[0].sha256),'the historical original must remain in backup media closure');
});

test('unknown business modules and inconsistent source counts block the whole preview',t=>{
  const db=fixture(t);
  assert.equal(planSitesMerge(db,{...input(),counts:{diary:1,entries:1}}).preview.blocked,false);
  for(const extra of [
    {data:{...input().data,futureFeatureRecords:[{id:'future'}]}},
    {counts:{entries:1,smallNotes:4}},
    {data:{diary:{payload:{entries:[entry()],futurePayloadRecords:[{id:'future'}]}}}},
    {data:{...input().data,entryPhotos:[{id:'orphan-photo',entryId:'absent-entry',state:'ready',fileKey:'missing',uploaderRole:'peng',sortOrder:0}]}}
  ]){
    const p=planSitesMerge(db,{...input(),...extra,conflictPolicy:'prefer-backup'});
    assert.equal(p.preview.blocked,true);assert.ok(p.preview.counts.unsupported>0);
    assert.throws(()=>apply(db,p,'unknown-module'),/SITES_REVIEW_BLOCKED/);
  }
  assert.equal(db.prepare('SELECT count(*) n FROM entity_versions').get().n,0);
});

test('a source deletion preserves both replaced content and its own latest pre-delete text and photos',t=>{
  const db=fixture(t),{files,applyMedia}=mediaFixture(t);
  const first={...input(),files,data:{diary:{payload:{entries:[{...entry('old target'),photo:{fileKey:'red'}}]}}}};
  applyMedia(db,planSitesMerge(db,first),'before-source-delete');
  const deleted={...first,conflictPolicy:'prefer-backup',data:{diary:{payload:{entries:[{...entry('source deletion content'),photo:{fileKey:'blue'},removed:true,deletedAt:stamp}]}}}};
  const p=planSitesMerge(db,deleted);assert.equal(p.preview.blocked,false);applyMedia(db,p,'source-delete');
  const history=db.prepare('SELECT from_revision,to_revision,snapshot_json FROM entity_history ORDER BY from_revision').all();
  assert.deepEqual(history.map(h=>[h.from_revision,h.to_revision,JSON.parse(h.snapshot_json).entry.text]),[[1,2,'old target'],[2,3,'source deletion content']]);
  assert.equal(db.prepare('SELECT revision FROM entity_versions').get().revision,3);
  assert.equal(db.prepare('SELECT deleted_revision FROM tombstones').get().deleted_revision,3);
  const hashes=history.map(h=>JSON.parse(h.snapshot_json).entry.photos[0].assetId).map(id=>db.prepare('SELECT sha256 FROM media_assets WHERE asset_id=?').get(id).sha256);
  assert.deepEqual(hashes,[files[0].sha256,files[1].sha256]);closure(db);
  const replay=planSitesMerge(db,deleted);assert.equal(replay.preview.counts.skip,1);assert.equal(replay.preview.blocked,false);
});
