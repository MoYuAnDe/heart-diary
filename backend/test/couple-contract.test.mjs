import test from 'node:test';
import assert from 'node:assert/strict';
import {parseCoupleCommand,daysTogether,selectHomeEntries,businessDate,validProfile} from '../src/features/couple-contract.mjs';
const profile={operationId:'op-1',deviceId:'dev-1',datasetEpoch:'epoch-1',expectedRevision:null,payload:{name:'  示例成员甲  ',avatarAssetId:null}};
test('profile trims only the submitted display name and keeps the fixed role outside payload',()=>{assert.deepEqual(parseCoupleCommand('/api/v2/profiles/peng',profile).payload,{name:'示例成员甲',avatarAssetId:null})});
for(const name of ['', '  ', '一'.repeat(13), '😀'.repeat(7), 12, null])test('invalid name '+JSON.stringify(name),()=>assert.throws(()=>parseCoupleCommand('/api/v2/profiles/peng',{...profile,payload:{...profile.payload,name}})));
test('UTF16 name limit accepts six supplementary characters',()=>assert.equal(parseCoupleCommand('/api/v2/profiles/ping',{...profile,payload:{name:'😀'.repeat(6),avatarAssetId:'asset-1'}}).payload.name.length,12));
test('unknown fields, inherited authority and unsafe revisions are refused',()=>{
 for(const x of [{...profile,role:'admin'},{...profile,expectedRevision:0},{...profile,expectedRevision:1.5},{...profile,expectedRevision:Number.MAX_SAFE_INTEGER+1},{...profile,payload:{...profile.payload,role:'ping'}},Object.assign(Object.create({deviceId:'dev-1'}),{operationId:'op-1',datasetEpoch:'epoch-1',expectedRevision:null,payload:profile.payload})])assert.throws(()=>parseCoupleCommand('/api/v2/profiles/peng',x));
});
test('only the two profiles and the relationship start are writable routes',()=>{for(const path of ['/api/v2/profiles/admin','/api/v2/profiles/peng/x','https://other/api/v2/start'])assert.throws(()=>parseCoupleCommand(path,profile))});
test('relationship start validates real calendar dates',()=>{
 const put=date=>parseCoupleCommand('/api/v2/start',{...profile,payload:{date}});
 assert.equal(put('2024-02-29').payload.date,'2024-02-29');for(const date of ['2025-02-29','2026-04-31','2026-1-01',null])assert.throws(()=>put(date));
});
test('unknown start stays unknown, first day is one and future start is zero',()=>{assert.equal(daysTogether(null,'2026-10-27'),null);assert.equal(daysTogether('2026-10-27','2026-10-27'),1);assert.equal(daysTogether('2026-10-26','2026-10-27'),2);assert.equal(daysTogether('2026-10-28','2026-10-27'),0)});
test('business date uses Shanghai across the UTC day boundary',()=>assert.equal(businessDate(Date.parse('2026-10-26T16:01:00Z')),'2026-10-27'));
const e=(id,date,time='12:00',legacyOrder=0)=>({id,date,time,legacyOrder});
test('home follows today, preceding two days, then single latest older entry; excludes future',()=>{
 const rows=[e('older','2026-10-20'),e('yesterday','2026-10-26'),e('before','2026-10-25'),e('today','2026-10-27'),e('future','2026-10-28')];
 assert.deepEqual(selectHomeEntries(rows,'2026-10-27').entries.map(x=>x.id),['today']);
 assert.deepEqual(selectHomeEntries(rows.filter(x=>x.id!=='today'),'2026-10-27').entries.map(x=>x.id),['yesterday','before']);
 assert.deepEqual(selectHomeEntries([e('a','2026-10-21'),e('b','2026-10-21','13:00'),e('c','2026-10-20')],'2026-10-27').entries.map(x=>x.id),['b']);
 assert.deepEqual(selectHomeEntries([rows[4]],'2026-10-27'),{mode:'empty',entries:[]});
});
test('backup profile fields do not accept unknown metadata or invented roles',()=>{assert.equal(validProfile({role:'peng',name:'成员甲',avatar_asset_id:null,revision:1,updated_at:1}),true);assert.equal(validProfile({role:'peng',name:'成员甲',avatar_asset_id:null,revision:1,updated_at:1,password:'secret'}),false)});
