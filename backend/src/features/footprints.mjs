import {fail} from '../auth/authorize.mjs';
import {openMedia} from '../media/read.mjs';
import {projectAlbumPhoto} from './album.mjs';
import {albumDateValid,albumIdValid} from './album-contract.mjs';
import {cityCatalog,classifyCity} from './footprint-map.mjs';
import {readOriginalExif} from './footprint-exif.mjs';
import {albumInferenceSchemaVersion,albumInferenceTable} from '../db/migrations/027-album-location-inference.mjs';
import {hasDiaryEntryLocations,diaryCityEntryCount} from '../entries/location.mjs';
import {diaryCityPage} from '../entries/pagination.mjs';

export {classifyCity};

const visibleCityPhoto="a.deleted_at IS NULL AND l.status='confirmed'";
const photoSelect=`SELECT a.*, l.taken_at AS takenAt
 FROM album_photo_locations l JOIN album_photos a ON a.id=l.photo_id
 WHERE ${visibleCityPhoto} AND l.city_code=?`;
const photoDate="json_extract(a.payload_json,'$.photoDate')";
const shotTime=`COALESCE(julianday(l.taken_at),julianday(json_extract(a.payload_json,'$.originalTakenAt')),
 julianday(CASE length(${photoDate})
  WHEN 4 THEN ${photoDate}||'-01-01'
  WHEN 7 THEN ${photoDate}||'-01'
  ELSE ${photoDate} END))`;
const cityPhotoOrder=`${shotTime} DESC, json_extract(a.payload_json,'$.sortOrder') DESC, a.id DESC`;

export function requireFootprintsMember(db,ctx) {
  if (!['peng','ping'].includes(ctx.role)) fail(403,'FORBIDDEN');
  if (!db.prepare("SELECT 1 FROM auth_installations WHERE current_device_id=? AND state='bound'").get(ctx.deviceId))
    fail(401,'DEVICE_BINDING_REQUIRED');
}

function cityByCode(code) {
  const city=cityCatalog.get(code);
  if (!city) fail(400,'INVALID_CITY');
  return city;
}
function activePhoto(db,id) {
  if (!albumIdValid(id)) fail(400,'INVALID_ALBUM');
  const row=db.prepare('SELECT * FROM album_photos WHERE id=? AND deleted_at IS NULL').get(id);
  if (!row) fail(404,'NOT_FOUND');
  return row;
}
function exact(body,fields) {
  return body && typeof body==='object' && !Array.isArray(body) &&
    Object.keys(body).length===fields.length && fields.every(key=>Object.hasOwn(body,key));
}
function matchesRevision(body,previous) {
  if (body.expectedRevision!==previous) fail(409,'REVISION_CONFLICT');
}
function cleanText(value,limit,allowNull=false) {
  if (allowNull && value===null) return null;
  if (typeof value!=='string' || value.length>limit || /[\u0000-\u001f\u007f]/u.test(value))
    fail(400,'INVALID_LOCATION_TEXT');
  return value.trim() || (allowNull?null:'');
}
function cityProjection(row) {
  return {
    ...cityCatalog.get(row.city_code),firstVisitDate:row.first_visit_date,note:row.note,
    revision:row.revision,createdAt:row.created_at,updatedAt:row.updated_at,
  };
}
const supportsInference=db=>db.prepare('SELECT schema_version FROM dataset_meta').get()?.schema_version>=albumInferenceSchemaVersion;
function locationProjection(row, inference) {
  if (!row || row.status==='cleared') return null;
  return {
    city:cityCatalog.get(row.city_code)??null,place:row.place,address:row.address,
    latitude:row.latitude,longitude:row.longitude,coordinateSystem:row.latitude===null?null:'WGS84',
    altitude:row.altitude,takenAt:row.taken_at,source:inference?'upload-inferred':row.source,status:row.status,
    ...(inference && {locatedAt:new Date(inference.located_at).toISOString(),accuracyMeters:inference.accuracy_meters}),
    revision:row.revision,updatedAt:row.updated_at,
  };
}

export function readFootprints(db,ctx) {
  requireFootprintsMember(db,ctx);
  const supportsDiaryLocations=hasDiaryEntryLocations(db);
  const diaryCities=supportsDiaryLocations?db.prepare(`SELECT city_code,count(*) AS entryCount
    FROM diary_entry_cities GROUP BY city_code ORDER BY city_code`).all()
    .filter(row=>cityCatalog.has(row.city_code))
    .map(row=>({...cityCatalog.get(row.city_code),entryCount:row.entryCount})):[];
  const diaryCounts=new Map(diaryCities.map(city=>[city.code,city.entryCount]));
  const covers=db.prepare(`WITH ranked AS (
    SELECT l.city_code,a.id,a.asset_id,l.latitude,l.longitude,
      count(*) OVER (PARTITION BY l.city_code) AS photoCount,
      row_number() OVER (PARTITION BY l.city_code ORDER BY ${cityPhotoOrder}) AS rank
    FROM visited_cities v JOIN album_photo_locations l ON l.city_code=v.city_code
    JOIN album_photos a ON a.id=l.photo_id
    WHERE v.deleted_at IS NULL AND ${visibleCityPhoto}
  ) SELECT * FROM ranked WHERE rank<=3 ORDER BY city_code,rank`).all();
  const byCity=new Map();
  for (const photo of covers) {
    if (!byCity.has(photo.city_code)) byCity.set(photo.city_code,[]);
    byCity.get(photo.city_code).push(photo);
  }
  const visited=db.prepare('SELECT * FROM visited_cities WHERE deleted_at IS NULL ORDER BY city_code').all().map(row=>{
    const photos=byCity.get(row.city_code)??[];
    return {
      ...cityProjection(row),photoCount:photos[0]?.photoCount??0,coverAssetId:photos[0]?.asset_id??null,
      ...(supportsDiaryLocations?{entryCount:diaryCounts.get(row.city_code)??0}:{}),
      mapPhotos:photos.map(photo=>({id:photo.id,assetId:photo.asset_id,
        latitude:photo.latitude,longitude:photo.longitude})),
    };
  });
  const {photoCount,associatedPhotoCount}=db.prepare(`SELECT count(*) AS photoCount,
      count(*) FILTER (WHERE l.status='confirmed') AS associatedPhotoCount FROM album_photo_locations l
    JOIN album_photos a ON a.id=l.photo_id AND a.deleted_at IS NULL WHERE l.status<>'cleared'`).get();
  return {visited,visitedCount:visited.length,photoCount,associatedPhotoCount,...(supportsDiaryLocations?{diaryCities}:{})};
}

export function changeVisitedCity(db,ctx,code,body,at) {
  cityByCode(code);
  return db.transaction(()=>{
    requireFootprintsMember(db,ctx);
    const previous=db.prepare('SELECT * FROM visited_cities WHERE city_code=?').get(code);
    const active=previous?.deleted_at===null;
    if (body?.remove===true) {
      if (!exact(body,['expectedRevision','remove','confirm']) || body.confirm!==true) fail(400,'INVALID_CITY_CHANGE');
      if (!active) fail(404,'NOT_FOUND');
      matchesRevision(body,previous.revision);
      db.prepare('UPDATE visited_cities SET deleted_at=?,updated_at=?,revision=revision+1 WHERE city_code=?').run(at,at,code);
      return {removed:true};
    }
    if (!exact(body,['expectedRevision','firstVisitDate','note']) ||
      !(body.firstVisitDate===null || albumDateValid(body.firstVisitDate,'day'))) fail(400,'INVALID_CITY_CHANGE');
    matchesRevision(body,active?previous.revision:null);
    const note=cleanText(body.note,280);
    const row=db.prepare(`INSERT INTO visited_cities VALUES (?,?,?,?,?,?,NULL)
      ON CONFLICT(city_code) DO UPDATE SET first_visit_date=excluded.first_visit_date,note=excluded.note,
      revision=excluded.revision,created_at=excluded.created_at,updated_at=excluded.updated_at,deleted_at=NULL RETURNING *`)
      .get(code,body.firstVisitDate,note,(previous?.revision??0)+1,active?previous.created_at:at,at);
    return cityProjection(row);
  }).immediate();
}

export function readCityPhotos(db,ctx,code,params) {
  requireFootprintsMember(db,ctx);
  const city=cityByCode(code);
  const cursor=params.get('after');
  if (params.size!==Number(cursor!==null) || cursor!==null && !/^(0|[1-9]\d{0,8})$/.test(cursor))
    fail(400,'INVALID_CURSOR');
  const rows=db.prepare(`${photoSelect} ORDER BY ${cityPhotoOrder} LIMIT 37 OFFSET ?`).all(code,Number(cursor??0));
  const photoCount=db.prepare(`SELECT count(*) n FROM (${photoSelect})`).get(code).n;
  const visited=db.prepare('SELECT * FROM visited_cities WHERE city_code=? AND deleted_at IS NULL').get(code);
  return {city,visited:visited?cityProjection(visited):null,photoCount,
    ...(hasDiaryEntryLocations(db)?{entryCount:diaryCityEntryCount(db,code)}:{}),
    photos:rows.slice(0,36).map(row=>projectAlbumPhoto(row,ctx)),
    next:rows.length>36?String(Number(cursor??0)+36):null};
}

export function readCityEntries(db,ctx,code,params,now) {
  requireFootprintsMember(db,ctx);
  cityByCode(code);
  if(!hasDiaryEntryLocations(db))fail(426,'ENTRY_LOCATION_UNSUPPORTED');
  return diaryCityPage(db,ctx,code,params,now);
}

export function readPhotoLocation(db,ctx,id) {
  requireFootprintsMember(db,ctx);
  const photo=activePhoto(db,id);
  const row=db.prepare('SELECT * FROM album_photo_locations WHERE photo_id=?').get(id);
  const inference=row?.source==='manual'&&supportsInference(db) ?
    db.prepare(`SELECT located_at,accuracy_meters FROM ${albumInferenceTable} WHERE photo_id=?`).get(id) : null;
  return {location:locationProjection(row,inference),revision:row?.revision??null,canScan:JSON.parse(photo.payload_json).hasOriginal===true};
}

function writeLocation(db,id,value) {
  const row=db.prepare(`INSERT INTO album_photo_locations VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
    ON CONFLICT(photo_id) DO UPDATE SET city_code=excluded.city_code,place=excluded.place,address=excluded.address,
    latitude=excluded.latitude,longitude=excluded.longitude,altitude=excluded.altitude,taken_at=excluded.taken_at,
    source=excluded.source,status=excluded.status,revision=excluded.revision,updated_at=excluded.updated_at RETURNING *`)
    .get(id,value.cityCode,value.place,value.address,value.latitude,value.longitude,value.altitude,value.takenAt,
      value.source,value.status,value.revision,value.updatedAt);
  return locationProjection(row);
}

export function savePhotoLocation(db,ctx,id,body,at) {
  return db.transaction(()=>{
    requireFootprintsMember(db,ctx);
    const photo=activePhoto(db,id);
    if (!body || typeof body!=='object' || Array.isArray(body)) fail(400,'INVALID_LOCATION');
    const previous=db.prepare('SELECT * FROM album_photo_locations WHERE photo_id=?').get(id);
    matchesRevision(body,previous?.revision??null);
    if (body.automaticAddress===true) {
      if (!exact(body,['expectedRevision','automaticAddress','place','address'])) fail(400,'INVALID_LOCATION');
      if (JSON.parse(photo.payload_json).uploaderRole!==ctx.role) fail(403,'FORBIDDEN');
      // Scan creates revision 1. An edit, clear or successful fill advances it permanently.
      if (previous?.revision!==1 || previous.status==='cleared' || previous.latitude===null ||
          previous.place!==null || previous.address!==null) fail(409,'ADDRESS_NOT_ELIGIBLE');
      const {location}=readPhotoLocation(db,ctx,id);
      if (!['exif','upload-inferred'].includes(location?.source)) fail(409,'ADDRESS_NOT_ELIGIBLE');
      const place=cleanText(body.place,120,true);
      const address=cleanText(body.address,280,true);
      if (!place && !address) fail(400,'INVALID_LOCATION_TEXT');
      db.prepare('UPDATE album_photo_locations SET place=?,address=?,revision=revision+1,updated_at=? WHERE photo_id=?')
        .run(place,address,at,id);
      return readPhotoLocation(db,ctx,id).location;
    }
    const next={cityCode:null,place:null,address:null,latitude:null,longitude:null,altitude:null,takenAt:null,
      source:'cleared',status:'cleared',revision:(previous?.revision??0)+1,updatedAt:at};
    if (body.clear===true) {
      if (!exact(body,['expectedRevision','clear'])) fail(400,'INVALID_LOCATION');
    } else {
      if (!exact(body,['expectedRevision','cityCode','place','address'])) fail(400,'INVALID_LOCATION');
      cityByCode(body.cityCode);
      Object.assign(next,{cityCode:body.cityCode,place:cleanText(body.place,120,true),address:cleanText(body.address,280,true),
        latitude:previous?.latitude??null,longitude:previous?.longitude??null,altitude:previous?.altitude??null,
        takenAt:previous?.taken_at??null,source:previous?.city_code===body.cityCode && previous.source==='exif'?'exif':'manual',
        status:'confirmed'});
    }
    const saved=writeLocation(db,id,next);
    if (supportsInference(db)) {
      if (body.clear===true) db.prepare(`DELETE FROM ${albumInferenceTable} WHERE photo_id=?`).run(id);
      else return readPhotoLocation(db,ctx,id).location;
    }
    return saved;
  }).immediate();
}

function validInferredFix(value) {
  return exact(value,['latitude','longitude','locatedAt','accuracyMeters','utcOffsetMinutes']) &&
    Number.isFinite(value.latitude) && Math.abs(value.latitude)<=90 &&
    Number.isFinite(value.longitude) && Math.abs(value.longitude)<=180 &&
    Number.isSafeInteger(value.locatedAt) && value.locatedAt>0 && value.locatedAt<=8_640_000_000_000_000 &&
    Number.isFinite(value.accuracyMeters) && value.accuracyMeters>0 &&
    Number.isInteger(value.utcOffsetMinutes) && Math.abs(value.utcOffsetMinutes)<=18*60;
}

function sameCaptureDay(takenAt, fix, now) {
  if (!takenAt || fix.locatedAt>now+300_000) return false;
  const recorded=/([+-])(\d{2}):(\d{2})$/.exec(takenAt);
  const minutes=recorded ? (Number(recorded[2])*60+Number(recorded[3]))*(recorded[1]==='-'?-1:1) : fix.utcOffsetMinutes;
  return new Date(fix.locatedAt+minutes*60_000).toISOString().slice(0,10)===takenAt.slice(0,10);
}

export async function scanPhotoLocation(db,ctx,id,body,mediaRoot,recheck,now) {
  const automatic=body?.automatic===true;
  const inferred=body?.inferred;
  if (automatic ? body.expectedRevision!==null || !(exact(body,['expectedRevision','automatic']) ||
    exact(body,['expectedRevision','automatic','inferred'])&&validInferredFix(inferred)) :
    !exact(body,['expectedRevision'])) fail(400,'INVALID_LOCATION');
  const current=readPhotoLocation(db,ctx,id);
  if (automatic && current.revision!==null) return current;
  matchesRevision(body,current.revision);
  if (current.location) fail(409,'LOCATION_ALREADY_SET');
  const photo=activePhoto(db,id);
  if (automatic && JSON.parse(photo.payload_json).uploaderRole!==ctx.role) fail(403,'FORBIDDEN');
  if (!current.canScan) return {location:null,revision:current.revision,canScan:false};
  const file=openMedia(db,ctx,mediaRoot,photo.asset_id,'original',{});
  const metadata=await readOriginalExif(file.bytes,!!inferred);
  const locatedAt=now();
  const infer=!!inferred && metadata?.latitude===null && sameCaptureDay(metadata.takenAt,inferred,locatedAt) && supportsInference(db);
  const coordinates=infer ? {...inferred,takenAt:metadata.takenAt,altitude:null} :
    metadata?.latitude!=null && (!automatic || metadata.coordinateSystem==='WGS84') ? metadata : null;
  const cityCode=coordinates ? classifyCity(coordinates.longitude,coordinates.latitude) : null;
  return db.transaction(()=>{
    const fresh=recheck();
    const current=readPhotoLocation(db,fresh,id);
    if (automatic && current.revision!==null) return current;
    matchesRevision(body,current.revision);
    if (!coordinates) return current;
    const location=writeLocation(db,id,{...coordinates,cityCode,
      place:null,address:null,source:infer?'manual':'exif',status:automatic && cityCode ? 'confirmed' : 'pending',
      revision:(current.revision??0)+1,updatedAt:locatedAt});
    if (infer) {
      db.prepare(`INSERT INTO ${albumInferenceTable} VALUES (?,?,?)`).run(id,inferred.locatedAt,inferred.accuracyMeters);
      return readPhotoLocation(db,fresh,id);
    }
    return {location,revision:location.revision,canScan:true};
  }).immediate();
}
