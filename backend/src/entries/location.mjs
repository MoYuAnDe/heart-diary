import {fail} from '../auth/authorize.mjs';
import {entryLocationSchemaVersion} from '../db/migrations/028-entry-locations.mjs';
import {cityCatalog,classifyCity} from '../features/footprint-map.mjs';
import {validateLocationFields} from './contract.mjs';

export function hasDiaryEntryLocations(db) {
  return db.prepare('SELECT schema_version FROM dataset_meta').get()?.schema_version>=entryLocationSchemaVersion;
}

export function normalizeEntryLocation(value,now) {
  if(value===null)return null;
  if(!safeFields(value) || value.locatedAt>now+5*60*1000)fail(400,'INVALID_ENTRY_LOCATION');
  const city=cityCatalog.get(classifyCity(value.longitude,value.latitude));
  return {...value,address:value.approximate?null:value.address?.trim()||null,
    city:city?{code:city.code,name:city.name}:null};
}

function safeFields(value) {
  return value && validateLocationFields(value) && Number.isSafeInteger(value.locatedAt) &&
    value.accuracyMeters>0 && (value.address==null || value.address.length<=280 && !/[\u0000-\u001f\u007f-\u009f]/u.test(value.address));
}

export function validStoredEntryLocation(value) {
  if(!value || typeof value!=='object' || Array.isArray(value))return false;
  const {city,...fields}=value;
  return safeFields(fields) && Object.hasOwn(fields,'address') && (!fields.approximate || fields.address===null) &&
    (city===null || city && typeof city==='object' && Object.keys(city).length===2 &&
      typeof city.code==='string' && /^\d{6}$/.test(city.code) && typeof city.name==='string' && city.name.length>0);
}

export function syncEntryCity(db,id,location) {
  if(location?.city?.code){
    db.prepare(`INSERT INTO diary_entry_cities(entry_id,city_code) VALUES (?,?)
      ON CONFLICT(entry_id) DO UPDATE SET city_code=excluded.city_code`).run(id,location.city.code);
  }else db.prepare('DELETE FROM diary_entry_cities WHERE entry_id=?').run(id);
}

export function diaryCityEntryCount(db,cityCode) {
  return db.prepare('SELECT count(*) AS count FROM diary_entry_cities WHERE city_code=?').get(cityCode).count;
}
