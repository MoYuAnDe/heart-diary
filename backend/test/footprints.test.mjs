import assert from 'node:assert/strict';
import {mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync} from 'node:fs';
import {createHash} from 'node:crypto';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import test from 'node:test';
import {openDatabase} from '../src/db/worker.mjs';
import {rollbackFootprints} from '../src/db/migrations/026-footprints.mjs';
import {checkSchema, digests} from '../src/backup/policy.mjs';
import {copyBusinessDatabase} from '../src/backup/snapshot.mjs';
import {validateSchema} from '../src/protocol/contracts.mjs';
import Database from '../src/db/sqlite.mjs';
import {
  readFootprints, changeVisitedCity, readPhotoLocation, savePhotoLocation,
  readCityPhotos, classifyCity, scanPhotoLocation,
} from '../src/features/footprints.mjs';

test('Schema 25 upgrades with old album IDs intact, and private city and photo records remain independent', () => {
  const base = mkdtempSync(join(tmpdir(), 'heart-diary-footprints-'));
  const pub = {dataRootId:'footprints-test', dbRelativePath:'roots/test/main.sqlite', schemaVersion:25};
  let db;
  try {
    db = openDatabase(pub, base);
    assert.equal(checkSchema(db),25);
    db.prepare("INSERT INTO devices VALUES ('test-peng','peng','hash','active',1)").run();
    db.prepare("INSERT INTO devices VALUES ('test-ping','ping','hash','active',1)").run();
    for (const role of ['peng','ping']) db.prepare(
      "INSERT INTO auth_installations(installation_id,registration_number,public_key,state,current_device_id,created_at) VALUES (?,?,?,'bound',?,1)"
    ).run(role, role, role, 'test-'+role);
    db.prepare("INSERT INTO media_assets VALUES ('original','peng','originals/original/hash',123,'hash','image/jpeg',8,8,'upload','hash',1,'verified',1)").run();
    const payload={id:'old-photo',assetId:'original',photoDate:'2020-02-02',datePrecision:'day',caption:'合成照片',sortOrder:0,hasOriginal:true};
    db.prepare("INSERT INTO album_photos VALUES ('old-photo','original',?,'{}',1,NULL,1)").run(JSON.stringify(payload));
    db.close();
    db = openDatabase({...pub,schemaVersion:26}, base);
    assert.equal(checkSchema(db),26);
    const peng={role:'peng',deviceId:'test-peng'};
    const ping={role:'ping',deviceId:'test-ping'};
    assert.throws(()=>readFootprints(db,{role:'peng',deviceId:'unbound'}),{code:'DEVICE_BINDING_REQUIRED'});
    assert.throws(()=>readPhotoLocation(db,{role:'admin',deviceId:'test-peng'},'old-photo'),{code:'FORBIDDEN'});
    assert.equal(readPhotoLocation(db,peng,'old-photo').location,null);
    assert.equal(classifyCity(121.49,31.24),'310000');
    assert.equal(classifyCity(0,0),null);
    const city=changeVisitedCity(db,peng,'310000',{expectedRevision:null,firstVisitDate:'2020-02-02',note:'合成记录'},10);
    assert.throws(()=>changeVisitedCity(db,ping,'310000',{expectedRevision:null,firstVisitDate:null,note:''},11),{code:'REVISION_CONFLICT'});
    const location=savePhotoLocation(db,ping,'old-photo',{expectedRevision:null,cityCode:'310000',place:'外滩',address:null},12);
    assert.equal(location.latitude,null);
    assert.equal(location.status,'confirmed');
    assert.equal(readFootprints(db,peng).photoCount,1);
    assert.equal(readFootprints(db,peng).associatedPhotoCount,1);
    assert.deepEqual(readFootprints(db,peng).visited[0].mapPhotos,[
      {id:'old-photo',assetId:'original',latitude:null,longitude:null},
    ]);
    assert.equal(readCityPhotos(db,peng,'310000',new URLSearchParams()).photos[0].id,'old-photo');
    assert.throws(()=>changeVisitedCity(db,peng,'310000',{expectedRevision:city.revision,remove:true},13),{code:'INVALID_CITY_CHANGE'});
    changeVisitedCity(db,peng,'310000',{expectedRevision:city.revision,remove:true,confirm:true},13);
    assert.equal(readFootprints(db,ping).visitedCount,0);
    assert.equal(readFootprints(db,ping).associatedPhotoCount,1);
    assert.equal(readCityPhotos(db,peng,'310000',new URLSearchParams()).photos[0].id,'old-photo');
    savePhotoLocation(db,peng,'old-photo',{expectedRevision:location.revision,clear:true},14);
    assert.equal(readFootprints(db,ping).photoCount,0);
    assert.equal(db.prepare("SELECT revision FROM album_photos WHERE id='old-photo'").get().revision,1);
  } finally {
    db?.close();
    rmSync(base,{recursive:true,force:true});
  }
});

test('map summary caps each city at three authorized thumbnail references', () => {
  const base=mkdtempSync(join(tmpdir(),'heart-diary-footprint-map-photos-'));
  const db=openDatabase({dataRootId:'map-photos',dbRelativePath:'main.sqlite',schemaVersion:26},base);
  try {
    db.prepare("INSERT INTO devices VALUES ('bound','peng','hash','active',1)").run();
    db.prepare(`INSERT INTO auth_installations(installation_id,registration_number,public_key,state,current_device_id,created_at)
                VALUES ('key','registration','public','bound','bound',1)`).run();
    db.prepare("INSERT INTO media_assets VALUES ('asset','peng','originals/asset/hash',123,'hash','image/jpeg',8,8,'upload','hash',1,'verified',1)").run();
    const ctx={role:'peng',deviceId:'bound'};
    changeVisitedCity(db,ctx,'310000',{expectedRevision:null,firstVisitDate:null,note:''},1);
    for (let i=1;i<=4;i++) {
      const id=`photo-${i}`;
      db.prepare("INSERT INTO album_photos VALUES (?,'asset',?,'{}',1,NULL,1)")
        .run(id,JSON.stringify({id,assetId:'asset',photoDate:'2020-02-02',sortOrder:0}));
      savePhotoLocation(db,ctx,id,{expectedRevision:null,cityCode:'310000',place:null,address:null},i+1);
    }
    const [city]=readFootprints(db,ctx).visited;
    assert.equal(city.photoCount,4);
    assert.equal(city.mapPhotos.length,3);
    assert.deepEqual(city.mapPhotos.map(photo=>photo.id),['photo-4','photo-3','photo-2']);
  } finally {
    db.close();
    rmSync(base,{recursive:true,force:true});
  }
});

test('Shanghai summary and detail share confirmed photos while Guangzhou has no cover', () => {
  const base=mkdtempSync(join(tmpdir(),'heart-diary-city-cover-'));
  const db=openDatabase({dataRootId:'city-cover',dbRelativePath:'main.sqlite',schemaVersion:26},base);
  try {
    for (const role of ['peng','ping']) {
      db.prepare("INSERT INTO devices VALUES (?,?,'hash','active',1)").run(role,role);
      db.prepare(`INSERT INTO auth_installations(installation_id,registration_number,public_key,state,current_device_id,created_at)
        VALUES (?,?,?,'bound',?,1)`).run(role,role,role,role);
    }
    const ctx={role:'peng',deviceId:'peng'};
    for (const code of ['310000','440100']) changeVisitedCity(db,ctx,code,{expectedRevision:null,firstVisitDate:null,note:''},1);
    db.prepare("INSERT INTO media_assets VALUES ('cover','peng','originals/cover/hash',123,'hash','image/jpeg',8,8,'upload','hash',1,'verified',1)").run();
    for (const [id,status,deleted] of [['visible-1','confirmed',null],['visible-2','confirmed',null],
      ['pending','pending',null],['cleared','cleared',null],['deleted','confirmed',2]]) {
      db.prepare("INSERT INTO album_photos VALUES (?,'cover',?,'{}',1,NULL,1)")
        .run(id,JSON.stringify({id,assetId:'cover',photoDate:'2020-02-02',sortOrder:0}));
      const location=savePhotoLocation(db,ctx,id,{expectedRevision:null,cityCode:'310000',place:null,address:null},2);
      if(status==='cleared')savePhotoLocation(db,ctx,id,{expectedRevision:location.revision,clear:true},3);
      else db.prepare('UPDATE album_photo_locations SET status=? WHERE photo_id=?').run(status,id);
      if(deleted!==null)db.prepare('UPDATE album_photos SET deleted_at=? WHERE id=?').run(deleted,id);
    }
    for (const member of [ctx,{role:'ping',deviceId:'ping'}]) {
      const summary=readFootprints(db,member), detail=readCityPhotos(db,member,'310000',new URLSearchParams());
      const city=summary.visited.find(row=>row.code==='310000');
      assert.equal(detail.photos.length,2);
      assert.equal(city.photoCount,detail.photoCount);
      assert.equal(city.coverAssetId,detail.photos[0].assetId);
      assert.deepEqual(city.mapPhotos.map(({id,assetId})=>({id,assetId})),
        detail.photos.map(({id,assetId})=>({id,assetId})));
      const empty=summary.visited.find(row=>row.code==='440100');
      assert.equal(empty.photoCount,0);assert.equal(empty.coverAssetId,null);assert.deepEqual(empty.mapPhotos,[]);
    }
    assert.throws(()=>readFootprints(db,{role:'admin',deviceId:'peng'}),{code:'FORBIDDEN'});
    assert.throws(()=>readFootprints(db,{role:'peng',deviceId:'missing'}),{code:'DEVICE_BINDING_REQUIRED'});
  } finally {db.close();rmSync(base,{recursive:true,force:true});}
});

test('normalized EXIF time controls city sorting and verified bytes or metadata survive the business copy', async () => {
  const base=mkdtempSync(join(tmpdir(),'heart-diary-footprint-exif-'));
  const descriptor={dataRootId:'photo-exif',dbRelativePath:'main.sqlite',schemaVersion:26};
  let db=openDatabase(descriptor,base);
  try {
    db.prepare("INSERT INTO devices VALUES ('bound','peng','hash','active',1)").run();
    db.prepare(`INSERT INTO auth_installations(installation_id,registration_number,public_key,state,current_device_id,created_at)
                VALUES ('key','registration','public','bound','bound',1)`).run();
    const ctx={role:'peng',deviceId:'bound'};
    const original=readFileSync(new URL('./fixtures/footprint-exif.jpg',import.meta.url));
    const sha=createHash('sha256').update(original).digest('hex');
    function add(id,bytes,originalTakenAt) {
      const asset='media-'+id;
      const hash=createHash('sha256').update(bytes).digest('hex');
      const key='originals/'+asset+'/'+hash;
      mkdirSync(join(base,'originals',asset),{recursive:true});
      writeFileSync(join(base,key),bytes);
      db.prepare("INSERT INTO media_assets VALUES (?,'peng',?,? ,?,'image/jpeg',48,48,'upload',?,1,'verified',1)")
        .run(asset,key,bytes.length,hash,hash);
      db.prepare("INSERT INTO album_photos VALUES (?,?,?,'{}',1,NULL,1)").run(id,asset,JSON.stringify({
        id,assetId:asset,uploaderRole:'peng',photoDate:'2020-02-02',datePrecision:'day',caption:'',
        sortOrder:0,originalFilename:id+'.jpg',originalTakenAt,createdAt:null,updatedAt:null,
        hasOriginal:true,mediaProvenance:{kind:'upload',assetId:asset,hasOriginal:true},
      }));
      db.prepare("INSERT INTO media_links VALUES (?,'couple-lab','album-photo',?,?,0,1,NULL)").run('link-'+id,id,asset);
    }
    add('exif-photo',original,null);
    const exifStart=original.indexOf(Buffer.from('Exif\0\0'))-4;
    assert.equal(original.readUInt16BE(exifStart),0xffe1);
    const exifLength=original.readUInt16BE(exifStart+2);
    const withoutExif=Buffer.concat([original.subarray(0,exifStart),original.subarray(exifStart+2+exifLength)]);
    add('manual-photo',withoutExif,'2020-02-02T08:00:00Z');
    const scanned=await scanPhotoLocation(db,ctx,'exif-photo',{expectedRevision:null},base,()=>ctx,()=>2);
    assert.equal(scanned.location.city.code,'310000');
    assert.equal(scanned.location.altitude,12);
    assert.equal(scanned.location.takenAt,'2020-02-02T09:15:23+08:00');
    assert.equal(scanned.location.status,'pending');
    assert.equal(readFootprints(db,ctx).visitedCount,0);
    assert.equal(readFootprints(db,ctx).associatedPhotoCount,0);
    assert.equal((await scanPhotoLocation(db,ctx,'manual-photo',{expectedRevision:null},base,()=>ctx,()=>2)).location,null);
    for (const [id,rev] of [['exif-photo',scanned.revision],['manual-photo',null]]) {
      savePhotoLocation(db,ctx,id,{expectedRevision:rev,cityCode:'310000',place:null,address:null},3);
    }
    assert.deepEqual(readCityPhotos(db,ctx,'310000',new URLSearchParams()).photos.map(photo=>photo.id),
      ['manual-photo','exif-photo']);
    changeVisitedCity(db,ctx,'310000',{expectedRevision:null,firstVisitDate:null,note:''},4);
    changeVisitedCity(db,ctx,'110000',{expectedRevision:null,firstVisitDate:null,note:''},4);
    assert.deepEqual(readFootprints(db,ctx).visited.map(({code,photoCount,coverAssetId})=>({code,photoCount,coverAssetId})),[
      {code:'110000',photoCount:0,coverAssetId:null},
      {code:'310000',photoCount:2,coverAssetId:'media-manual-photo'},
    ]);
    assert.deepEqual(readFootprints(db,ctx).visited[0].mapPhotos,[]);
    assert.deepEqual(readFootprints(db,ctx).visited[1].mapPhotos,[
      {id:'manual-photo',assetId:'media-manual-photo',latitude:null,longitude:null},
      {id:'exif-photo',assetId:'media-exif-photo',latitude:scanned.location.latitude,
        longitude:scanned.location.longitude},
    ]);
    const copyFile=join(base,'business.sqlite');
    const media={assets:db.prepare('SELECT * FROM media_assets').all(),variants:[]};
    copyBusinessDatabase(db,copyFile,26,digests(db),media);
    const copy=new Database(copyFile);
    try {
      assert.equal(checkSchema(copy),26);
      assert.equal(copy.prepare('SELECT count(*) n FROM album_photo_locations').get().n,2);
      assert.equal(copy.prepare('SELECT count(*) n FROM visited_cities').get().n,2);
      assert.equal(copy.prepare('SELECT count(*) n FROM auth_installations').get().n,0);
      assert.equal(copy.prepare("SELECT sha256 FROM media_assets WHERE asset_id='media-exif-photo'").get().sha256,sha);
      copy.prepare("INSERT INTO dataset_meta VALUES ('photo-exif',26)").run();
      rollbackFootprints(copy);
      assert.equal(checkSchema(copy),25);
      assert.equal(copy.prepare('SELECT schema_version FROM dataset_meta').get().schema_version,25);
      assert.equal(copy.prepare('SELECT count(*) n FROM album_photos').get().n,2);
      assert.equal(copy.prepare("SELECT sha256 FROM media_assets WHERE asset_id='media-exif-photo'").get().sha256,sha);
    } finally { copy.close(); }

    add('automatic-photo',original,null);
    const automatic={expectedRevision:null,automatic:true};
    const scan = id => scanPhotoLocation(db,ctx,id,automatic,base,()=>ctx,()=>5);
    const [first,replay]=await Promise.all([scan('automatic-photo'),scan('automatic-photo')]);
    assert.equal(first.location.status,'confirmed');
    assert.equal(first.location.city.code,'310000');
    assert.deepEqual(first,replay);
    assert.equal(readFootprints(db,ctx).visitedCount,2);
    assert.equal(readFootprints(db,ctx).visited.find(city=>city.code==='310000').photoCount,3);
    assert.equal(readCityPhotos(db,ctx,'310000',new URLSearchParams()).photoCount,3);
    const edited=savePhotoLocation(db,ctx,'automatic-photo',{
      expectedRevision:first.revision,cityCode:'110000',place:'手动修改',address:null,
    },6);
    assert.deepEqual((await scan('automatic-photo')).location,edited);
    savePhotoLocation(db,ctx,'automatic-photo',{expectedRevision:edited.revision,clear:true},7);
    const cleared=await scan('automatic-photo');
    assert.equal(cleared.location,null);
    assert.equal(cleared.revision,edited.revision+1);
    add('no-gps-photo',withoutExif,null);
    assert.equal((await scan('no-gps-photo')).revision,null);
    assert.equal(db.prepare('SELECT count(*) n FROM album_photo_locations').get().n,3);

    db.close();
    db=openDatabase({...descriptor,schemaVersion:27},base);
    assert.equal(checkSchema(db),27);
    const datesOnly=Buffer.from(original);
    const gpsPointer=datesOnly.indexOf(Buffer.from('8825000400000001','hex'),exifStart);
    assert.ok(gpsPointer>exifStart);
    datesOnly.writeUInt16BE(0xc700,gpsPointer);
    const inferred={latitude:39.9042,longitude:116.4074,accuracyMeters:12,
      locatedAt:Date.parse('2020-02-02T10:00:00+08:00'),utcOffsetMinutes:0};
    const capture = (id,fix=inferred) => scanPhotoLocation(db,ctx,id,{...automatic,inferred:fix},base,()=>ctx,
      ()=>Date.parse('2020-02-04T10:00:00+08:00'));
    add('same-day-exif',original,null);
    add('same-day-missing-gps',datesOnly,null);
    add('another-photo-same-fix',datesOnly,null);
    add('past-day',datesOnly,null);
    const priority=await capture('same-day-exif');
    assert.equal(priority.location.city.code,'310000');
    assert.equal(priority.location.source,'exif');
    const [fallback,sameBatch]=await Promise.all([capture('same-day-missing-gps'),capture('another-photo-same-fix')]);
    assert.equal(fallback.location.city.code,'110000');
    assert.equal(fallback.location.source,'upload-inferred');
    assert.equal(fallback.location.accuracyMeters,12);
    assert.equal(fallback.location.locatedAt,new Date(inferred.locatedAt).toISOString());
    assert.equal(fallback.location.locatedAt,sameBatch.location.locatedAt);
    assert.equal(fallback.location.address,null);
    assert.equal(fallback.location.coordinateSystem,'WGS84');
    assert.deepEqual(await capture('same-day-missing-gps',{...inferred,accuracyMeters:1}),fallback);
    assert.equal((await capture('past-day',{...inferred,locatedAt:inferred.locatedAt+86_400_000})).location,null);
    assert.equal((await capture('no-gps-photo')).location,null);

    const autoAddress = revision => ({expectedRevision:revision,automaticAddress:true,place:null,address:'浦东新区 · 测试路'});
    assert.throws(()=>savePhotoLocation(db,ctx,'no-gps-photo',autoAddress(null),8),{code:'ADDRESS_NOT_ELIGIBLE'});
    assert.throws(()=>savePhotoLocation(db,ctx,'manual-photo',autoAddress(1),8),{code:'ADDRESS_NOT_ELIGIBLE'});
    assert.throws(()=>savePhotoLocation(db,ctx,'same-day-exif',{
      ...autoAddress(priority.revision),address:'  ',
    },8),{code:'INVALID_LOCATION_TEXT'});
    const detailed=savePhotoLocation(db,ctx,'same-day-exif',autoAddress(priority.revision),8);
    assert.deepEqual(detailed,{...priority.location,address:'浦东新区 · 测试路',revision:2,updatedAt:8});
    assert.throws(()=>savePhotoLocation(db,ctx,'same-day-exif',autoAddress(priority.revision),8),{code:'REVISION_CONFLICT'});

    const savedInference=savePhotoLocation(db,ctx,'another-photo-same-fix',{
      ...autoAddress(sameBatch.revision),address:'东城区',
    },8);
    assert.deepEqual(savedInference,{...sameBatch.location,address:'东城区',revision:2,updatedAt:8});
    const editedAddress=savePhotoLocation(db,ctx,'same-day-exif',{
      expectedRevision:detailed.revision,cityCode:'310000',place:'手动地点',address:null,
    },9);
    assert.throws(()=>savePhotoLocation(db,ctx,'same-day-exif',autoAddress(detailed.revision),10),{code:'REVISION_CONFLICT'});
    assert.throws(()=>savePhotoLocation(db,ctx,'same-day-exif',autoAddress(editedAddress.revision),10),{code:'ADDRESS_NOT_ELIGIBLE'});
    assert.deepEqual(readPhotoLocation(db,ctx,'same-day-exif').location,editedAddress);

    add('same-day-edit-wins',original,null);
    const beforeEdit=await capture('same-day-edit-wins');
    const manualWins=savePhotoLocation(db,ctx,'same-day-edit-wins',{
      expectedRevision:beforeEdit.revision,cityCode:'310000',place:null,address:'手填地址',
    },9);
    assert.throws(()=>savePhotoLocation(db,ctx,'same-day-edit-wins',autoAddress(beforeEdit.revision),10),{code:'REVISION_CONFLICT'});
    assert.deepEqual(readPhotoLocation(db,ctx,'same-day-edit-wins').location,manualWins);

    savePhotoLocation(db,ctx,'same-day-missing-gps',{expectedRevision:1,clear:true},10);
    assert.throws(()=>savePhotoLocation(db,ctx,'same-day-missing-gps',autoAddress(fallback.revision),11),{code:'REVISION_CONFLICT'});
    assert.throws(()=>savePhotoLocation(db,ctx,'same-day-missing-gps',autoAddress(2),11),{code:'ADDRESS_NOT_ELIGIBLE'});
    assert.equal((await capture('same-day-missing-gps')).location,null);
    const currentMedia={assets:db.prepare('SELECT * FROM media_assets').all(),variants:[]};
    const inferenceBackup=join(base,'business-with-inference.sqlite');
    copyBusinessDatabase(db,inferenceBackup,27,digests(db),currentMedia);
    const restored=new Database(inferenceBackup);
    try { assert.equal(restored.prepare('SELECT count(*) n FROM album_photo_location_inferences').get().n,1); }
    finally { restored.close(); }
    const backupContract=JSON.parse(readFileSync(new URL('../../protocol/backup-m2.schema.json',import.meta.url),'utf8'));
    const backupDigests=digests(db);
    assert.equal(backupDigests.album_photo_location_inferences.rows,1);
    assert.equal(validateSchema(backupContract.properties.businessDigests,backupDigests,backupContract),true);
  } finally {
    db.close();
    rmSync(base,{recursive:true,force:true});
  }
});
