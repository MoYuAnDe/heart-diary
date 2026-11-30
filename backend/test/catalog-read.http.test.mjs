import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import Database from '../src/db/sqlite.mjs';
import {publication,sha,startBusiness,uid} from './support/business-lab.mjs';

const endpoint='/api/v2/catalogs',rich=endpoint+'?media=1',limit=1_220_000;
const bytes=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a/8sAAAAASUVORK5CYII=','base64');
const descriptor={sha256:sha(bytes),bytes:bytes.length,width:1,height:1,generatorVersion:'sticker-test-1'};
const mediaRoot='/runtime/'+publication.mediaRelativePath;

async function fixture(t){
 assert.equal(publication.publicationId,'pub-b');
 assert.equal(publication.dataRootId,'business-b');
 const l=await startBusiness();t.after(()=>l.stop());
 const db=new Database('/runtime/'+publication.dbRelativePath);db.pragma('foreign_keys=ON');db.pragma('busy_timeout=5000');
 const prefix=uid('catalog-read'),like=prefix+'%',dirs=[];
 t.after(()=>{try{db.transaction(()=>{
  db.prepare('DELETE FROM entry_comment_history WHERE history_id LIKE ?').run(like);
  db.prepare('DELETE FROM entry_comments WHERE id LIKE ?').run(like);
  db.prepare('DELETE FROM entity_history WHERE history_id LIKE ?').run(like);
  db.prepare('DELETE FROM small_notes WHERE id LIKE ?').run(like);
  db.prepare('DELETE FROM media_links WHERE link_id LIKE ?').run(like);
  db.prepare('DELETE FROM tombstones WHERE entity_id LIKE ?').run(like);
  db.prepare('DELETE FROM stickers WHERE id LIKE ?').run(like);
  db.prepare('DELETE FROM media_variants WHERE asset_id LIKE ?').run(like);
  db.prepare('DELETE FROM media_assets WHERE asset_id LIKE ?').run(like);
  db.prepare('DELETE FROM entry_moods WHERE id LIKE ?').run(like);
 })();}finally{db.close();for(const dir of dirs)fs.rmSync(dir,{recursive:true,force:true});}});
 const get=async (url,session,etag)=>{
  const response=await l.raw('GET',url,undefined,session,etag?{'if-none-match':etag}:{});
  const body=await response.text();
  return {status:response.status,etag:response.headers.get('etag'),cacheControl:response.headers.get('cache-control'),body,data:body?JSON.parse(body):null};
 };
 const assetStatement=db.prepare('INSERT INTO media_assets VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)');
 const stickerStatement=db.prepare('INSERT INTO stickers VALUES (?,?,?,?,?,?)');
 const variantStatement=db.prepare('INSERT INTO media_variants VALUES (?,?,?,?,?,?,?,?,?)');
 const seed=(name,{enabled=1,stickerState='ready',state='verified',variants=['thumb','preview'],disk=false,label=name,sourceVerified=1,sourceSha=descriptor.sha256}={})=>{
  const assetId=prefix+'-asset-'+name,stickerId=prefix+'-sticker-'+name;
  assetStatement.run(assetId,'admin','originals/'+assetId+'/source',bytes.length,descriptor.sha256,'image/png',1,1,'sticker-upload',sourceSha,sourceVerified,state,1);
  stickerStatement.run(stickerId,label,assetId,enabled,stickerState,100);
  for(const variant of variants){
   const relative='variants/'+assetId+'/'+variant+'.png';
   variantStatement.run(assetId,variant,descriptor.generatorVersion,relative,bytes.length,descriptor.sha256,1,1,'ready');
   if(disk){const dir=path.dirname(mediaRoot+'/'+relative);fs.mkdirSync(dir,{recursive:true});dirs.push(dir);fs.writeFileSync(mediaRoot+'/'+relative,bytes);}
  }
  return {assetId,stickerId};
 };
 const legacy=()=>JSON.stringify({moods:db.prepare('SELECT id,label,enabled,sort_order FROM entry_moods ORDER BY sort_order,id').all(),stickers:db.prepare('SELECT id,label,asset_id,enabled,state,sort_order FROM stickers ORDER BY sort_order,id').all()});
 return {l,db,prefix,get,seed,legacy};
}

test('only the exact opt-in adds deterministic variant metadata; legacy bytes and ETag stay unchanged',async t=>{
 const {l,db,get,seed,legacy}=await fixture(t),p=await l.login(),row=seed('visible',{variants:['thumb']});
 const plain=await get(endpoint,p),expected=legacy();assert.equal(plain.status,200);assert.equal(plain.body,expected);assert.equal(plain.etag,'"'+sha(expected)+'"');
 for(const query of ['?media=0','?media=1&media=1','?media=1&other=1','?media=%31','?other=1']){
  const response=await get(endpoint+query,p);assert.equal(response.status,200);assert.equal(response.body,expected);assert.equal(response.etag,plain.etag);
 }
 const response=await get(rich,p,plain.etag);assert.equal(response.status,200);assert.notEqual(response.etag,plain.etag);
 assert.deepEqual(Object.keys(response.data),['moods','stickers','catalogFormat','catalogRevision','stickerMedia']);
 assert.equal(response.data.catalogFormat,1);assert.equal(response.data.catalogRevision,db.prepare("SELECT revision FROM catalog_meta WHERE id='global'").get().revision);
 assert.deepEqual({moods:response.data.moods,stickers:response.data.stickers},JSON.parse(expected));
 assert.deepEqual(response.data.stickerMedia[row.assetId],{thumb:descriptor});
 assert.equal(response.etag,'"'+sha(response.body)+'"');assert.equal(response.cacheControl,'private, no-store');
 const unchanged=await get(rich,p,response.etag);assert.equal(unchanged.status,304);assert.equal(unchanged.body,'');assert.equal(unchanged.etag,response.etag);
 assert.equal((await get(rich,undefined,response.etag)).status,401);
 assert.equal((await get(endpoint,undefined,plain.etag)).status,401);
 assert.equal((await get(rich,{token:'invalid'},response.etag)).status,401);
});

test('rich metadata follows media access for disabled and historical stickers; missing or unready variants are omitted',async t=>{
 const {l,db,prefix,get,seed}=await fixture(t),p=await l.login('peng'),q=await l.login('ping'),admin=await l.login('admin');
 const disabled=seed('disabled',{enabled:0,disk:true}),history=seed('history',{enabled:0,disk:true}),shared=seed('shared',{enabled:0,disk:true}),tombstone=seed('tombstone',{enabled:0,disk:true}),restored=seed('restored',{enabled:0,disk:true}),unready=seed('unready',{state:'uploading'}),unverified=seed('unverified',{sourceVerified:0}),wrongSha=seed('wrong-sha',{sourceSha:'0'.repeat(64)}),pending=seed('pending',{stickerState:'pending',disk:true}),partial=seed('partial');
 const comment=prefix+'-comment',tombstoneId=prefix+'-deleted',restoredId=prefix+'-restored';
 db.prepare('INSERT INTO entry_comments VALUES (?,?,?,?,?,?,?)').run(comment,'synthetic-unrelated-B','{}','{}',2,null,1);
 const insertHistory=db.prepare('INSERT INTO entry_comment_history VALUES (?,?,?,?,?,?,?,?)');
 insertHistory.run(prefix+'-history',comment,1,2,'peng',prefix+'-op',1,JSON.stringify({stickerId:history.stickerId}));
 const insertTombstone=db.prepare('INSERT INTO tombstones VALUES (?,?,?,?,?,?,?,?)');
 insertTombstone.run('couple-lab','entry',tombstoneId,'peng',1,1,'peng',null);
 insertTombstone.run('couple-lab','entry',restoredId,'peng',1,1,'peng',2);
 for(const [id,row] of [[tombstoneId,tombstone],[restoredId,restored]])db.prepare('INSERT INTO entry_comments VALUES (?,?,?,?,?,?,?)').run(id,id,JSON.stringify({stickerId:row.stickerId}),'{}',2,1,1);
 db.prepare('INSERT INTO small_notes VALUES (?,?,?,?,?)').run(prefix+'-note',JSON.stringify({stickerId:shared.stickerId}),1,1,1);
 db.prepare("UPDATE media_variants SET state='pending' WHERE asset_id=? AND variant='preview'").run(partial.assetId);
 const summary=async session=>{const r=await get(rich,session);assert.equal(r.status,200);return r;};
 const pBefore=await summary(p),qBefore=await get(rich,q,pBefore.etag),a=await summary(admin);
 assert.equal(qBefore.status,200);assert.notEqual(pBefore.etag,qBefore.etag);
 for(const r of [pBefore,qBefore,a]){
  assert.deepEqual(r.data.stickerMedia[shared.assetId],{preview:descriptor,thumb:descriptor});
  assert.deepEqual(r.data.stickerMedia[partial.assetId],{thumb:descriptor});
  assert.equal(r.data.stickerMedia[unready.assetId],undefined);
  assert.equal(r.data.stickerMedia[pending.assetId],undefined);
 }
 for(const [row,allowed] of [[disabled,[]],[history,[p,admin]],[shared,[p,q,admin]],[tombstone,[p,admin]],[restored,[admin]],[unverified,[]],[wrongSha,[]]]){
  for(const [session,manifest] of [[p,pBefore],[q,qBefore],[admin,a]])assert.equal(Object.hasOwn(manifest.data.stickerMedia,row.assetId),allowed.includes(session),row.assetId+' '+session.role);
 }
 const url=row=>'/api/v1/media/'+row.assetId+'/thumb';
 for(const [row,pStatus,qStatus] of [[disabled,403,403],[history,200,403],[shared,200,200],[tombstone,200,403],[restored,403,403]]){
  assert.equal((await l.raw('GET',url(row),undefined,p)).status,pStatus);
  assert.equal((await l.raw('GET',url(row),undefined,q,{'if-none-match':'"'+descriptor.sha256+'"'})).status,qStatus===200?304:qStatus);
 }
 assert.equal((await l.raw('GET',url(disabled),undefined,admin)).status,200);
 const historyCore=pBefore.data.stickers.find(s=>s.id===history.stickerId);
 db.prepare('DELETE FROM entry_comment_history WHERE history_id=?').run(prefix+'-history');
 const after=await get(rich,p,pBefore.etag);assert.equal(after.status,200);assert.notEqual(after.etag,pBefore.etag);
 assert.deepEqual(after.data.stickers.find(s=>s.id===history.stickerId),historyCore);
 assert.equal(after.data.stickerMedia[history.assetId],undefined);
 assert.equal((await l.raw('GET',url(history),undefined,p,{'if-none-match':'"'+descriptor.sha256+'"'})).status,403);
 const logout=await l.raw('POST','/api/v1/logout',undefined,p);assert.equal(logout.status,200);
 assert.equal((await get(rich,p,after.etag)).status,401);
});

test('same asset variant digest and generator changes invalidate only the rich directory',async t=>{
 const {l,db,get,seed}=await fixture(t),p=await l.login(),{assetId}=seed('regenerated');
 const plain=await get(endpoint,p),before=await get(rich,p);assert.equal(before.status,200);
 const regenerated='f'.repeat(64);db.prepare("UPDATE media_variants SET sha256=?,bytes=42,width=4,height=3 WHERE asset_id=? AND variant='thumb'").run(regenerated,assetId);
 const after=await get(rich,p,before.etag);assert.equal(after.status,200);assert.notEqual(after.etag,before.etag);
 assert.equal(after.data.catalogRevision,before.data.catalogRevision);assert.deepEqual(after.data.stickerMedia[assetId],{preview:descriptor,thumb:{...descriptor,sha256:regenerated,bytes:42,width:4,height:3}});
 db.prepare("UPDATE media_variants SET generator_version='sticker-test-2' WHERE asset_id=? AND variant='thumb'").run(assetId);
 const generator=await get(rich,p,after.etag);assert.equal(generator.status,200);assert.notEqual(generator.etag,after.etag);assert.equal(generator.data.stickerMedia[assetId].thumb.generatorVersion,'sticker-test-2');
 assert.equal((await get(endpoint,p,plain.etag)).status,304);assert.equal((await get(rich,p,generator.etag)).status,304);
 db.prepare('DELETE FROM stickers WHERE asset_id=?').run(assetId);
 const removed=await get(rich,p,generator.etag);assert.equal(removed.status,200);assert.notEqual(removed.etag,generator.etag);assert.equal(removed.data.stickerMedia[assetId],undefined);
});

test('rich directory enforces the UTF-8 byte ceiling without limiting the unchanged plain directory',async t=>{
 const {l,db,prefix,get,seed,legacy}=await fixture(t),p=await l.login();
 const fill=prefix+'-mood',insert=db.prepare('INSERT INTO entry_moods VALUES (?,?,1,100)');
 db.transaction(()=>{for(let i=0;i<100;i++)seed('large-'+i);insert.run(fill,'');})();
 const before=await get(rich,p);assert.equal(before.status,200);
 const budget=limit-Buffer.byteLength(before.body),label='测'.repeat(Math.floor(budget/3))+'x'.repeat(budget%3);
 assert.ok(budget>0);const update=db.prepare('UPDATE entry_moods SET label=? WHERE id=?');update.run(label,fill);
 const exact=await get(rich,p);assert.equal(exact.status,200);assert.equal(Buffer.byteLength(exact.body),limit);
 update.run(label+'界',fill);
 const plain=await get(endpoint,p);assert.equal(plain.status,200);assert.equal(plain.body,legacy());assert.ok(Buffer.byteLength(plain.body)<limit);
 const rejected=await get(rich,p,exact.etag);assert.equal(rejected.status,413);assert.equal(rejected.body,'{"code":"CATALOG_MANIFEST_LIMIT"}');assert.equal(rejected.etag,null);
 assert.equal((await get(rich,undefined,exact.etag)).status,401);
});
