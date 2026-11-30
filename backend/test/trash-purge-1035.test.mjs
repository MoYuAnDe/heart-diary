import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import crypto from 'node:crypto';
import {DatabaseSync} from 'node:sqlite';
import {executeCommand} from '../src/commands/execute.mjs';
import {readEntries} from '../src/entries/queries.mjs';
import {readHistory} from '../src/history/service.mjs';
import {listTrash} from '../src/trash/service.mjs';
import {openMedia} from '../src/media/read.mjs';

const now=Date.parse('2026-11-04T04:00:00Z'),ctx={role:'peng',deviceId:'synthetic1035-device',datasetEpoch:'synthetic1035-epoch'};
let sequence=0;
function database(){
 const sqlite=new DatabaseSync(':memory:');
 const db={prepare:sql=>sqlite.prepare(sql),exec:sql=>sqlite.exec(sql),close:()=>sqlite.close(),transaction:fn=>{const run=()=>{sqlite.exec('BEGIN IMMEDIATE');try{const value=fn();sqlite.exec('COMMIT');return value}catch(e){sqlite.exec('ROLLBACK');throw e}};run.immediate=run;return run}};
 db.exec(fs.readFileSync(new URL('../src/db/schema.sql',import.meta.url),'utf8'));db.exec('PRAGMA foreign_keys=ON');
 db.prepare('INSERT INTO dataset_meta VALUES (?,16)').run('synthetic1035-root');
 const entry=id=>({id,owner_role:'peng',date:'2026-11-04',text:'synthetic1035-'+id});
 db.prepare('INSERT INTO diary VALUES (?,?,0)').run('couple-lab',JSON.stringify({entries:[entry('synthetic1035-A'),entry('synthetic1035-B')],extension:{keep:true}}));
 for(const id of ['synthetic1035-A','synthetic1035-B'])db.prepare('INSERT INTO entity_versions VALUES (?,?,?,?,?)').run('couple-lab','entry',id,1,now);
 return db;
}
const envelope=(revision=2,payload={entryId:'synthetic1035-A',confirm:'这个操作无法撤销。'},actor=ctx)=>({operationId:'synthetic1035-op-'+ ++sequence,deviceId:actor.deviceId,datasetEpoch:actor.datasetEpoch,expectedRevision:revision,payload});
const command=(db,e,method='POST',suffix='/purge',actor=ctx,abort=()=>false)=>executeCommand(db,actor,e,method,'/api/v1/entries/'+e.payload.entryId+suffix,now,abort);
const remove=db=>command(db,envelope(1,{entryId:'synthetic1035-A'}),'DELETE','');
const snapshot=db=>JSON.stringify(db.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name").all().map(({name})=>[name,db.prepare('SELECT * FROM '+name).all()]));
const rejects=(fn,status,code)=>assert.throws(fn,e=>e.status===status&&e.code===code);

test('single trash purge removes its content and history, leaves B and a durable explicit marker, and hides it from trash/history',()=>{
 const db=database();try{remove(db);const b=readEntries(db).find(e=>e.id==='synthetic1035-B');const result=command(db,envelope());
 assert.deepEqual(result,{status:200,result:{id:'synthetic1035-A',revision:3,deleted:true,purged:true},replayed:false});
 assert.deepEqual(readEntries(db),[b]);assert.equal(db.prepare('SELECT count(*) n FROM entity_history WHERE entity_id=?').get('synthetic1035-A').n,0);
 assert.equal(db.prepare("SELECT revision FROM entity_versions WHERE entity_type='entry_purge' AND entity_id=?").get('synthetic1035-A').revision,3);
 assert.deepEqual(listTrash(db,ctx),[]);rejects(()=>readHistory(db,ctx,'synthetic1035-A'),409,'ENTRY_PURGED');
 assert.deepEqual(JSON.parse(db.prepare('SELECT payload FROM diary').get().payload).extension,{keep:true});
 }finally{db.close()}
});

test('purge requires exact confirmation, matching path, original owner/admin, a deleted record and current revision',()=>{
 for(const [role,revision,payload,status,code] of [
  ['peng',2,{entryId:'synthetic1035-A'},400,'INVALID_COMMAND'],
  ['peng',2,{entryId:'synthetic1035-A',confirm:'wrong'},400,'INVALID_COMMAND'],
  ['ping',2,{entryId:'synthetic1035-A',confirm:'这个操作无法撤销。'},403,'FORBIDDEN'],
  ['peng',1,{entryId:'synthetic1035-A',confirm:'这个操作无法撤销。'},409,'REVISION_CONFLICT'],
  ['admin',2,{entryId:'unknown1035',confirm:'这个操作无法撤销。'},404,'NOT_FOUND']]){
  const db=database();try{remove(db);const actor={...ctx,role},before=snapshot(db);rejects(()=>command(db,envelope(revision,payload,actor),'POST','/purge',actor),status,code);assert.equal(snapshot(db),before)}finally{db.close()}
 }
 const db=database();try{rejects(()=>command(db,envelope(1)),409,'ENTRY_NOT_DELETED');remove(db);command(db,envelope(2,{entryId:'synthetic1035-A'}),'POST','/restore');rejects(()=>command(db,envelope()),409,'ENTRY_NOT_DELETED');assert.equal(readEntries(db).length,2)}finally{db.close()}
});

test('same operation retries/replays and fresh repeated purge are inert, while mismatch and every late write fail',()=>{
 const db=database();try{const deleteEnvelope=envelope(1,{entryId:'synthetic1035-A'}),del=command(db,deleteEnvelope,'DELETE',''),e=envelope();const before=snapshot(db);rejects(()=>command(db,e,'POST','/purge',ctx,()=>true),503,'TRANSACTION_ABORTED');assert.equal(snapshot(db),before);
 command(db,e);const after=snapshot(db);assert.equal(command(db,e).replayed,true);assert.equal(snapshot(db),after);
 assert.deepEqual(command(db,envelope()).result,{id:'synthetic1035-A',revision:3,deleted:true,purged:true});
 const repeated=snapshot(db);rejects(()=>command(db,{...e,expectedRevision:1}),409,'IDEMPOTENCY_MISMATCH');
 for(const [method,suffix,payload,revision] of [['POST','/restore',{entryId:'synthetic1035-A'},2],['DELETE','',{entryId:'synthetic1035-A'},2],['PUT','',{entryId:'synthetic1035-A',date:'2026-11-04',text:'late1035'},null]])rejects(()=>command(db,envelope(revision,payload),method,suffix),409,'ENTRY_PURGED');
 rejects(()=>command(db,deleteEnvelope,'DELETE',''),409,'ENTRY_PURGED');
 const v2={apiVersion:2,...envelope(null,{entryId:'synthetic1035-A',date:'2026-11-04',time:null,text:'offline1035',why:'',mood:null,moodOptionId:null,stickerId:null,favorite:false,memorial:false,photos:[],expectedOrderRevision:0})};
 rejects(()=>executeCommand(db,ctx,v2,'PUT','/api/v2/entries/synthetic1035-A',now,()=>false),409,'ENTRY_PURGED');
 assert.equal(snapshot(db),repeated);assert.equal(del.status,200);
 }finally{db.close()}
});

test('purge revokes history-only media access before conditional/range responses while retaining original and variant files',()=>{
 const db=database(),directory=fs.mkdtempSync(path.join(os.tmpdir(),'synthetic1035-media-'));try{
 const bytes=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAusB9Wl6ZL8AAAAASUVORK5CYII=','base64'),hash=crypto.createHash('sha256').update(bytes).digest('hex');
 for(const name of ['original.png','preview.png','thumb.png'])fs.writeFileSync(path.join(directory,name),bytes);
 db.prepare('INSERT INTO media_assets VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)').run('synthetic1035-history-asset','admin','original.png',bytes.length,hash,'image/png',1,1,'upload',hash,1,'verified',now);
 for(const variant of ['preview','thumb'])db.prepare('INSERT INTO media_variants VALUES (?,?,?,?,?,?,?,?,?)').run('synthetic1035-history-asset',variant,'synthetic1035',variant+'.png',bytes.length,hash,1,1,'ready');
 db.prepare('INSERT INTO media_links VALUES (?,?,?,?,?,?,?,NULL)').run('synthetic1035-history-link','couple-lab','entry','synthetic1035-A','synthetic1035-history-asset',0,1);
 remove(db);assert.equal(openMedia(db,ctx,directory,'synthetic1035-history-asset','original',{}).status,200);command(db,envelope());
 for(const variant of ['original','preview','thumb'])for(const headers of [{},{range:'bytes=0-3'},{'if-none-match':'"'+hash+'"'}])rejects(()=>openMedia(db,ctx,directory,'synthetic1035-history-asset',variant,headers),403,'FORBIDDEN');
 for(const name of ['original.png','preview.png','thumb.png'])assert.deepEqual(fs.readFileSync(path.join(directory,name)),bytes);
 }finally{db.close();for(const name of ['original.png','preview.png','thumb.png']){const file=path.join(directory,name);if(fs.existsSync(file))fs.unlinkSync(file)}fs.rmdirSync(directory)}
});

test('purge retains all physical media/album rows but removes only A associations, comments, history and notification data',()=>{
 const db=database();try{
 const hash='a'.repeat(64);db.prepare('INSERT INTO media_assets VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)').run('synthetic1035-shared','admin','originals/synthetic1035-shared/'+hash,1,hash,'image/png',1,1,'upload',hash,1,'verified',now);
 for(const [id,type,owner] of [['synthetic1035-linkA','entry','synthetic1035-A'],['synthetic1035-linkB','entry','synthetic1035-B'],['synthetic1035-linkAlbum','album-photo','synthetic1035-album']])db.prepare('INSERT INTO media_links VALUES (?,?,?,?,?,?,?,NULL)').run(id,'couple-lab',type,owner,'synthetic1035-shared',0,1);
 db.prepare('INSERT INTO entry_comments VALUES (?,?,?,?,?,NULL,?)').run('synthetic1035-comment','synthetic1035-A','{}','{}',2,now);
 db.prepare('INSERT INTO entry_comment_history VALUES (?,?,?,?,?,?,?,?)').run('synthetic1035-comment-history','synthetic1035-comment',1,2,'peng','synthetic1035-comment-op',now,'{}');
 db.prepare('INSERT INTO read_receipts VALUES (?,?,?,?,?,?,?)').run('synthetic1035-read','entry_comment','synthetic1035-comment','ping','2026-11-04T00:00:00Z',2,'{}');
 db.prepare('INSERT INTO notifications VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)').run('synthetic1035-notification','synthetic1035-key','ping','peng','entry_comment_created','entry_comment','synthetic1035-comment','synthetic1035-A','sensitive1035',now,null,'{}',1,now);
 remove(db);command(db,envelope());
 for(const table of ['entity_history','history_media','entry_comments','entry_comment_history','read_receipts','notifications'])assert.equal(db.prepare('SELECT count(*) n FROM '+table).get().n,0,table);
 assert.deepEqual(db.prepare('SELECT owner_id FROM media_links ORDER BY owner_id').all().map(r=>r.owner_id),['synthetic1035-B','synthetic1035-album']);assert.equal(db.prepare('SELECT count(*) n FROM media_assets').get().n,1);
 }finally{db.close()}
});

test('purge removes A known live legacy source copies without discarding B provenance or unknown root fields',()=>{
 const db=database();try{
 const root=JSON.parse(db.prepare('SELECT payload FROM diary').get().payload),a={id:'synthetic1035-A',text:'source-secret1035'},b={id:'synthetic1035-B',text:'keep-source1035'},comment={id:'source-comment1035',entryId:a.id,content:'source-reply1035'};
 root.entryMigration={version:2,rulesVersion:2,sourceSchema:14,sourcePayload:{entries:[a,b],entryComments:[comment]},sourcePayloadSha256:'original-source-digest1035',removedEntries:[a],provenance:[{sourceId:a.id,targetId:a.id},{sourceId:b.id,targetId:b.id}]};
 root.entryComments=[comment,{id:'keep-comment1035',entryId:b.id,content:'keep1035'}];
 root.notifications=[{id:'source-notification1035',entityType:'entry_comment',entityId:comment.id,parentEntityId:a.id,preview:'source-preview1035'},{id:'keep-notification1035',entityType:'entry',entityId:b.id}];
 root.readReceipts=[{contentType:'entry_comment',contentId:comment.id},{contentType:'small_note',contentId:'keep-note1035'}];
 db.prepare('UPDATE diary SET payload=?').run(JSON.stringify(root));remove(db);command(db,envelope());
 const after=JSON.parse(db.prepare('SELECT payload FROM diary').get().payload);assert.ok(!JSON.stringify(after).includes('source-secret1035'));assert.ok(!JSON.stringify(after).includes('source-reply1035'));assert.ok(!JSON.stringify(after).includes('source-preview1035'));
 assert.deepEqual(after.entryMigration.sourcePayload.entries,[b]);assert.deepEqual(after.entryMigration.provenance,[{sourceId:b.id,targetId:b.id}]);assert.deepEqual(after.entryComments,[{id:'keep-comment1035',entryId:b.id,content:'keep1035'}]);assert.deepEqual(after.extension,{keep:true});assert.equal(after.notifications.length,1);assert.equal(after.readReceipts.length,1);
 }finally{db.close()}
});
