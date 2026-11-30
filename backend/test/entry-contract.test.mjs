import test from 'node:test';import assert from 'node:assert/strict';
import fs from 'node:fs';
import {parseFavoriteCommand,favoritePatch} from '../src/entries/favorite.mjs';
let parse;try{parse=(await import('../src/entries/contract.mjs')).parseEntryV2}catch(e){if(e.code!=='ERR_MODULE_NOT_FOUND')throw e}
const valid=()=>({apiVersion:2,operationId:'op1',deviceId:'device1',datasetEpoch:'epoch1',expectedRevision:null,payload:{entryId:'entry1',date:'2026-10-22',time:'12:30',text:'合成正文',why:'合成理由',mood:null,moodOptionId:null,stickerId:null,favorite:false,memorial:false,photos:[],expectedOrderRevision:0}});
test('v2 requires own discriminator and rejects unknown envelope/entry fields',()=>{
 assert.equal(typeof parse,'function');assert.equal(parse(valid()).apiVersion,2);
 for(const alter of [x=>delete x.apiVersion,x=>x.apiVersion=1,x=>x.unknown=true,x=>x.payload.unknown=true,x=>Object.setPrototypeOf(x,{apiVersion:2})&&delete x.apiVersion]){const x=valid();alter(x);assert.throws(()=>parse(x),/INVALID_ENTRY/)}
});
test('new diary text and why enforce trimmed UTF16 boundaries rather than code points',()=>{
 assert.equal(typeof parse,'function');for(const [field,n]of [['text',3000],['why',500]]){const x=valid();x.payload[field]='😀'.repeat(n/2);assert.equal(parse(x).payload[field].length,n);x.payload[field]+='x';assert.throws(()=>parse(x),/INVALID_ENTRY/)}
 const x=valid();x.payload.text='  合成  ';assert.equal(parse(x).payload.text,'合成');x.payload.why='why only';x.payload.text=' ';assert.throws(()=>parse(x),/EMPTY_ENTRY/);
});
test('new dates/times are civil strict and arrays use distinct business attachment IDs',()=>{
 assert.equal(typeof parse,'function');for(const value of ['2026-02-29','2026-13-01']){const x=valid();x.payload.date=value;assert.throws(()=>parse(x),/INVALID_ENTRY/)}
 const x=valid();x.payload.time='24:00';assert.throws(()=>parse(x),/INVALID_ENTRY/);x.payload.time=null;x.payload.photos=[{attachmentId:'att1',assetId:'asset1',sortOrder:0}];x.payload.text='';assert.equal(parse(x).payload.photos.length,1);x.payload.photos[0].attachmentId='asset1';assert.throws(()=>parse(x),/INVALID_ENTRY/);
});

const submissionCases=JSON.parse(fs.readFileSync(new URL('../../protocol/fixtures/entry-submission-b2.json',import.meta.url),'utf8'));
function submissionInput(c){
 const x=valid();x.payload.text=c.text;x.payload.why=c.why;x.payload.stickerId=c.stickerId;
 x.payload.photos=Array.from({length:c.photos},(_,i)=>({attachmentId:`att${i}`,assetId:`asset${i}`,sortOrder:i}));
 if(c.omitText)delete x.payload.text;if(c.omitWhy)delete x.payload.why;return x;
}
for(const c of submissionCases)test(`B2 real parser: ${c.name}`,()=>{
 assert.equal(typeof parse,'function');const x=submissionInput(c),original=JSON.stringify(x);
 if(c.accepted){const actual=parse(x);assert.equal(actual.payload.text.length,c.textUnits);assert.equal(actual.payload.why.length,c.whyUnits)}
 else assert.throws(()=>parse(x),/INVALID_ENTRY|EMPTY_ENTRY/);
 assert.equal(JSON.stringify(x),original,'parser must not rewrite the caller input');
});
test('B2 client UI validator and real server parser agree on the same fixtures',{skip:!process.env.B2_ENTRY_CLIENT_RESULTS},()=>{
 const client=JSON.parse(fs.readFileSync(process.env.B2_ENTRY_CLIENT_RESULTS,'utf8'));assert.equal(client.length,submissionCases.length);
 for(const c of submissionCases){const observed=client.find(x=>x.name===c.name);assert.ok(observed,c.name);let actual;try{actual=parse(submissionInput(c))}catch(e){assert.match(e.code,/INVALID_ENTRY|EMPTY_ENTRY/)}
  assert.equal(observed.accepted,!!actual,c.name);if(actual){assert.equal(observed.textUnits,actual.payload.text.length,c.name);assert.equal(observed.whyUnits,actual.payload.why.length,c.name)}
 }
});
test('B2 existing v2 full edits share field limits; favorite commands preserve long historical text',()=>{
 const x=valid();x.expectedRevision=4;x.payload.text='x'.repeat(3001);assert.throws(()=>parse(x),/INVALID_ENTRY/);
 const command=parseFavoriteCommand({apiVersion:2,operationId:'op1',deviceId:'device1',datasetEpoch:'epoch1',expectedRevision:4,payload:{entryId:'entry1',favorite:true,expectedOrderRevision:3}});
 const before={id:'entry1',apiVersion:2,owner_role:'peng',text:'x'.repeat(4000),why:'y'.repeat(700),favorite:false,orderRevision:3};
 const after=favoritePatch({role:'peng'},before,command,4,3);assert.equal(after.text,before.text);assert.equal(after.why,before.why);assert.equal(after.favorite,true);assert.equal(before.favorite,false);
});
