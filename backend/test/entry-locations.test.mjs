import assert from 'node:assert/strict';
import {mkdirSync, mkdtempSync, rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import test from 'node:test';
import {closure} from '../src/backup/closure.mjs';
import {checkSchema,digests} from '../src/backup/policy.mjs';
import {buildBusinessBundle,copyBusinessDatabase} from '../src/backup/snapshot.mjs';
import {executeCommand} from '../src/commands/execute.mjs';
import Database from '../src/db/sqlite.mjs';
import {openDatabase} from '../src/db/worker.mjs';
import {findActiveEntry} from '../src/entries/queries.mjs';
import * as footprints from '../src/features/footprints.mjs';
import {prepareRestore} from '../src/restore/prepare.mjs';

const now=Date.parse('2026-11-27T10:00:00Z');
const peng={role:'peng',deviceId:'peng-fixture',datasetEpoch:'synthetic-epoch',authGeneration:'synthetic-auth'};
const ping={...peng,role:'ping',deviceId:'ping-fixture'};
const position={latitude:31.24,longitude:121.49,coordinateSystem:'WGS84',
  locatedAt:now-2000,accuracyMeters:15,approximate:false,address:'测试街道'};
const publication={dataRootId:'entry-location-test',dbRelativePath:'main.sqlite',schemaVersion:27};
const payload={entryId:'entry-location-test',date:'2023-03-05',time:null,text:'合成日记',why:'',
  mood:null,moodOptionId:null,stickerId:null,favorite:false,memorial:false,photos:[]};
const save=(db,operationId,revision,changes={},ctx=peng)=>executeCommand(db,ctx,
  {apiVersion:2,operationId,deviceId:ctx.deviceId,datasetEpoch:ctx.datasetEpoch,expectedRevision:revision,
    payload:{...payload,expectedOrderRevision:revision??0,...changes}},'PUT',
  '/api/v2/entries/'+(changes.entryId??payload.entryId),now,()=>false);

test('entry location survives old edits and backup, leaves footprint on removal, and follows an explicit history restore',()=>{
  const base=mkdtempSync(join(tmpdir(),'heart-diary-entry-location-'));
  let db,backup;
  try{
    db=openDatabase(publication,base);
    for(const ctx of [peng,ping]){
      db.prepare("INSERT INTO devices VALUES (?,?,?,'active',1)").run(ctx.deviceId,ctx.role,'synthetic');
      db.prepare(`INSERT INTO auth_installations(installation_id,registration_number,public_key,state,current_device_id,created_at)
        VALUES (?,?,?,'bound',?,1)`).run(ctx.role,ctx.role,'synthetic-'+ctx.role,ctx.deviceId);
    }
    const update=(...args)=>save(db,...args);
    assert.throws(()=>update('unsupported',null,{location:position}),{status:426,code:'ENTRY_LOCATION_UNSUPPORTED'});
    assert.equal(findActiveEntry(db,payload.entryId),undefined);
    const oldBackup=join(base,'old-backup.sqlite');
    copyBusinessDatabase(db,oldBackup,27,digests(db),closure(db));
    backup=openDatabase({...publication,dbRelativePath:'old-backup.sqlite',schemaVersion:28},base);
    assert.equal(checkSchema(backup),28);
    assert.equal(backup.prepare('SELECT count(*) AS count FROM diary_entry_cities').get().count,0);
    closure(backup);
    backup.close();
    backup=null;
    db.close();
    db=openDatabase({...publication,schemaVersion:28},base);
    assert.equal(checkSchema(db),28);
    assert.deepEqual(footprints.readFootprints(db,peng).diaryCities,[]);
    assert.throws(()=>update('invalid',null,{location:{...position,latitude:91}}),{code:'INVALID_ENTRY'});
    assert.throws(()=>update('spoofed-city',null,{location:{...position,city:{code:'110000',name:'北京市'}}}),{code:'INVALID_ENTRY'});
    assert.throws(()=>update('future',null,{location:{...position,locatedAt:now+400000}}),{code:'INVALID_ENTRY_LOCATION'});
    const set=update('set',null,{location:position}).result;
    assert.deepEqual(set.location,{...position,city:{code:'310000',name:'上海市'}});
    assert.equal(findActiveEntry(db,payload.entryId).date,'2023-03-05');
    assert.equal(findActiveEntry(db,payload.entryId).location.locatedAt,position.locatedAt);
    assert.throws(()=>update('not-owner',1,{location:null},ping),{code:'FORBIDDEN'});
    assert.equal(Object.hasOwn(update('legacy-edit',1,{text:'旧客户端正文编辑'}).result,'location'),false);
    const list=(role,params=new URLSearchParams())=>footprints.readCityEntries(db,role,'310000',params,now);
    assert.deepEqual(list(ping).entries,list(peng).entries);
    assert.deepEqual(list(ping).entries[0].location,set.location);
    assert.equal(list(ping).entryCount,1);
    assert.throws(()=>list({role:'admin',deviceId:'admin'}),{code:'FORBIDDEN'});
    assert.throws(()=>list({...ping,deviceId:'not-bound'}),{code:'DEVICE_BINDING_REQUIRED'});
    assert.equal(footprints.readFootprints(db,ping).visitedCount,0);
    assert.equal(footprints.readFootprints(db,ping).diaryCities[0].entryCount,1);
    assert.equal(footprints.readCityPhotos(db,ping,'310000',new URLSearchParams()).entryCount,1);

    const file=join(base,'business.sqlite');
    copyBusinessDatabase(db,file,28,digests(db),closure(db));
    backup=new Database(file);
    assert.equal(checkSchema(backup),28);
    assert.deepEqual(findActiveEntry(backup,payload.entryId).location,set.location);
    closure(backup);
    backup.close();
    backup=null;

    assert.equal(update('remove',2,{location:null}).result.location,null);
    assert.throws(()=>update('stale',2,{location:position}),{code:'REVISION_CONFLICT'});
    assert.equal(update('set',null,{location:position}).replayed,true);
    assert.equal(findActiveEntry(db,payload.entryId).location,undefined);
    assert.equal(list(ping).entryCount,0);
    closure(db);
    const previous=db.prepare('SELECT history_id FROM entity_history WHERE entity_id=? AND to_revision=3').get(payload.entryId);
    executeCommand(db,peng,{operationId:'restore-position',deviceId:peng.deviceId,datasetEpoch:peng.datasetEpoch,
      expectedRevision:3,payload:{entryId:payload.entryId,historyId:previous.history_id}},'POST',
      '/api/v1/entries/'+payload.entryId+'/restore',now,()=>false,join(base,'media'));
    assert.deepEqual(list(ping).entries[0].location,set.location);
    assert.equal(update('move',4,{location:{...position,latitude:39.91,longitude:116.40,approximate:true}}).result.location.address,null);
    assert.equal(list(ping).entryCount,0);
    assert.equal(footprints.readFootprints(db,ping).diaryCities[0].code,'110000');
    assert.equal(update('unmapped',5,{location:{...position,latitude:0,longitude:0,address:null}}).result.location.city,null);
    assert.deepEqual(footprints.readFootprints(db,ping).diaryCities,[]);
    assert.equal(findActiveEntry(db,payload.entryId).location.latitude,0);
    assert.equal(update('move-back',6,{location:position}).result.location.city.code,'310000');
    executeCommand(db,peng,{operationId:'delete-entry',deviceId:peng.deviceId,datasetEpoch:peng.datasetEpoch,
      expectedRevision:7,payload:{entryId:payload.entryId}},'DELETE',
      '/api/v1/entries/'+payload.entryId,now,()=>false,join(base,'media'));
    assert.equal(list(ping).entryCount,0);
    closure(db);
    executeCommand(db,peng,{operationId:'purge-entry',deviceId:peng.deviceId,datasetEpoch:peng.datasetEpoch,
      expectedRevision:8,payload:{entryId:payload.entryId,confirm:'这个操作无法撤销。'}},'POST',
      '/api/v1/entries/'+payload.entryId+'/purge',now,()=>false);
    assert.equal(db.prepare("SELECT count(*) AS count FROM operation_receipts WHERE json_type(result_json,'$.location') IS NOT NULL").get().count,0);
    closure(db);
  }finally{
    backup?.close();
    db?.close();
    rmSync(base,{recursive:true,force:true});
  }
});

test('independent restore of Schema 27 and 28 business bundles keeps the correct diary city index',
  {skip:process.platform==='win32'?'The production backup writer requires directory fsync.':false},async()=>{
    const base=mkdtempSync(join(tmpdir(),'heart-diary-entry-location-restore-'));
    try{
      for(const schemaVersion of [27,28]){
        const source=join(base,'source-'+schemaVersion);
        const pub={...publication,schemaVersion};
        const db=openDatabase(pub,source);
        const raw=join(source,'raw.sqlite');
        let expectedLocation;
        try{
          const result=save(db,'create',null,schemaVersion===28?{location:position}:{}).result;
          expectedLocation=result.location;
          await db.backup(raw);
        }finally{db.close()}
        const bundle=join(source,'bundle'),restore=join(base,'restore-'+schemaVersion);
        mkdirSync(bundle);
        mkdirSync(join(restore,'control'),{recursive:true});
        const backup=await buildBusinessBundle(raw,bundle,{pub,backupId:'diary-location-'+schemaVersion,mediaRoot:source});
        assert.equal(backup.verified.ok,true);
        const prepared=prepareRestore(restore,bundle,null,{isolated:true,schemaVersion:28}).publication;
        const restored=new Database(join(restore,prepared.dbRelativePath),{readonly:true,fileMustExist:true});
        try{
          assert.equal(checkSchema(restored),28);
          assert.deepEqual(findActiveEntry(restored,payload.entryId).location,expectedLocation);
          assert.deepEqual(restored.prepare('SELECT entry_id,city_code FROM diary_entry_cities').all(),
            schemaVersion===28?[{entry_id:payload.entryId,city_code:'310000'}]:[]);
          closure(restored);
        }finally{restored.close()}
      }
    }finally{rmSync(base,{recursive:true,force:true})}
  });
