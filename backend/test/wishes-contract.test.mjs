import test from 'node:test';import assert from 'node:assert/strict';
import {parseWishCommand,mergeWish,validateWish} from '../src/features/wishes-contract.mjs';
const now=Date.parse('2026-10-27T16:30:00Z'),ctx={role:'peng'};
const p={wishId:'w',text:'  一起旅行  ',done:true,entryId:null};
const envelope=payload=>({operationId:'o',deviceId:'d',datasetEpoch:'e',expectedRevision:null,payload});
test('strict commands reject forged ownership/time, bad links, bad dates, empty or UTF16 oversized text',()=>{
 assert.equal(parseWishCommand('PUT','w',envelope(p)).payload.text,'一起旅行');
 for(const extra of [{addedBy:'ping'},{completedByRole:'ping'},{completedAt:'2020-01-01'},{entryId:3},{text:' '},{text:'😀'.repeat(51)},{doneDate:'2026-02-30'},{done:'2020-01-01'}])assert.throws(()=>parseWishCommand('PUT','w',envelope({...p,...extra})));
 assert.throws(()=>parseWishCommand('DELETE','w',envelope({wishId:'w',text:'x'})));
});
test('completion belongs to session, date is Beijing, admin maintenance preserves completion, cancel clears',()=>{
 const a=mergeWish(null,p,ctx,now,0);assert.equal(a.addedBy,'peng');assert.equal(a.done,'2026-10-28');assert.equal(a.completedByRole,'peng');assert.equal(a.completedAt,new Date(now).toISOString());
 const b=mergeWish(a,{...p,text:'编辑'}, {role:'ping'},now+86400000,1);assert.equal(b.done,a.done);assert.equal(b.completedByRole,'peng');assert.equal(b.completedAt,a.completedAt);assert.equal(b.addedBy,'peng');assert.equal(b.legacyOrder,1);
 const c=mergeWish(b,{...p,doneDate:'2020-02-29'},{role:'admin'},now,2);assert.equal(c.done,'2020-02-29');assert.equal(c.completedAt,a.completedAt);
 assert.throws(()=>mergeWish(b,{...p,doneDate:'2020-02-29'},ctx,now,3),e=>e.status===403);
 const d=mergeWish(c,{...p,done:false},ctx,now,3);for(const k of ['done','completedByRole','completedAt'])assert.equal(Object.hasOwn(d,k),false);
 const e=mergeWish(d,p,{role:'ping'},now,4);assert.equal(e.completedByRole,'ping');
});
test('legacy missing ownership remains unknown on edit/link; new admin is unknown; extensions preserved',()=>{
 const old={id:'w',text:'旧',done:'2020-01-01',legacyOrder:0,legacyMetadata:{future:{x:1}}};
 const a=mergeWish(old,{...p,entryId:'entry'},ctx,now,2);for(const k of ['addedBy','completedAt','completedByRole'])assert.equal(Object.hasOwn(a,k),false);assert.deepEqual(a.legacyMetadata,old.legacyMetadata);assert.equal(a.entry,'entry');
 assert.equal(Object.hasOwn(mergeWish(null,p,{role:'admin'},now,0),'addedBy'),false);assert.equal(validateWish({id:'old'}),false);
});
