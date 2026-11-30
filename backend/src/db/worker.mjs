import {migrateAlbumCommentDeletions} from './migrations/020-album-comment-deletions.mjs';
import {migrateMessageDelivery} from './migrations/021-message-delivery.mjs';
import {migrateLocationSharing} from './migrations/022-location-sharing.mjs';
import {locationAdminViewSchemaVersion,migrateLocationAdminView} from './migrations/023-location-admin-view.mjs';
import {sitesSchemaVersion,migrateSitesImport} from './migrations/024-sites-import.mjs';
import {locationLastPointSchemaVersion,migrateLocationLastPoint} from './migrations/025-location-last-point.mjs';
import {footprintsSchemaVersion,migrateFootprints} from './migrations/026-footprints.mjs';
import {albumInferenceSchemaVersion,albumInferenceDDL} from './migrations/027-album-location-inference.mjs';
import {entryLocationSchemaVersion,entryLocationDDL} from './migrations/028-entry-locations.mjs';
import {migrateAdminConsole} from './migrations/019-admin-console.mjs';
import {migratePrivateDrafts} from './migrations/018-private-drafts.mjs';
import {migrateAlbumComments} from './migrations/017-album-comments.mjs';
import {migrateDeviceBinding} from './migrations/016-device-binding.mjs';
import {migrateAccountSecurity} from './migrations/015-account-security.mjs';
import {migrateCatalogs} from './migrations/014-catalog-admin.mjs';
import {migrateMonthly} from './migrations/013-monthly-memories.mjs';
import {migrateAlbum} from './migrations/012-album.mjs';
import {migrateSuggestions} from './migrations/011-suggestions.mjs';
import {migrateNotifications} from './migrations/010-notifications.mjs';
import {migrateComments} from './migrations/009-comments.mjs';
import {migrateQuestions} from './migrations/008-questions.mjs';
import {migrateDailyMoods} from './migrations/007-daily-moods.mjs';
import {migrateNotes} from './migrations/006-small-notes.mjs';
import {migrateWishes} from './migrations/005-wishes.mjs';
import {migrateEvents} from './migrations/004-events.mjs';
import fs from 'node:fs';import path from 'node:path';import Database from './sqlite.mjs';
import {migrateEntryFields} from './migrations/001-m2-entry-fields.mjs';
import {migrateProfiles} from './migrations/003-couple-profiles.mjs';
import {migrateEntryPhotos} from './migrations/002-m2-entry-photos.mjs';
export function openDatabase(publication,base='/runtime'){
 const file=path.join(base,publication.dbRelativePath);fs.mkdirSync(path.dirname(file),{recursive:true,mode:0o700});
 const db=new Database(file);
 try{
  db.pragma('foreign_keys=ON');db.pragma('journal_mode=WAL');db.pragma('synchronous=FULL');db.pragma('busy_timeout=5000');
  const supported=[1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,locationAdminViewSchemaVersion,sitesSchemaVersion,locationLastPointSchemaVersion,footprintsSchemaVersion,albumInferenceSchemaVersion,entryLocationSchemaVersion];
  if(!supported.includes(publication.schemaVersion))throw Error('UNSUPPORTED_SCHEMA');
  db.exec(fs.readFileSync(new URL('../backup/schemas/m1.sql',import.meta.url),'utf8'));
  const meta=db.prepare('SELECT * FROM dataset_meta').get();if(meta&&(meta.root_id!==publication.dataRootId||meta.schema_version>publication.schemaVersion||!supported.includes(meta.schema_version)))throw Error('ROOT_MISMATCH');
  db.transaction(()=>{
   if(publication.schemaVersion>=2)migrateEntryFields(db);
   if(publication.schemaVersion>=3)migrateEntryPhotos(db);
   if(publication.schemaVersion>=4)migrateProfiles(db);
   if(publication.schemaVersion>=5)migrateEvents(db);
   if(publication.schemaVersion>=6)migrateWishes(db);
   if(publication.schemaVersion>=7)migrateNotes(db);
   if(publication.schemaVersion>=8)migrateDailyMoods(db);
   if(publication.schemaVersion>=9)migrateQuestions(db);
   if(publication.schemaVersion>=10)migrateComments(db);
   if(publication.schemaVersion>=11)migrateNotifications(db);
   if(publication.schemaVersion>=12)migrateSuggestions(db);
   if(publication.schemaVersion>=13)migrateAlbum(db);
   if(publication.schemaVersion>=14)migrateMonthly(db);
   if(publication.schemaVersion>=15)migrateCatalogs(db);
   if(publication.schemaVersion>=16)migrateAccountSecurity(db);
   if(publication.schemaVersion>=17)migrateDeviceBinding(db);
   if(publication.schemaVersion>=18)migrateAlbumComments(db);
   if(publication.schemaVersion>=19)migratePrivateDrafts(db);
   if(publication.schemaVersion>=20)migrateAdminConsole(db);
   if(publication.schemaVersion>=21)migrateAlbumCommentDeletions(db);
   if(publication.schemaVersion>=22){migrateMessageDelivery(db);migrateLocationSharing(db);}
   if(publication.schemaVersion>=locationAdminViewSchemaVersion)migrateLocationAdminView(db);
   if(publication.schemaVersion>=sitesSchemaVersion)migrateSitesImport(db);
   if(publication.schemaVersion>=locationLastPointSchemaVersion)migrateLocationLastPoint(db);
   if(publication.schemaVersion>=footprintsSchemaVersion)migrateFootprints(db);
   if(publication.schemaVersion>=albumInferenceSchemaVersion)db.exec(albumInferenceDDL);
   if(publication.schemaVersion>=entryLocationSchemaVersion)db.exec(entryLocationDDL);
   if(meta)db.prepare('UPDATE dataset_meta SET schema_version=? WHERE root_id=?').run(publication.schemaVersion,publication.dataRootId);
   else db.prepare('INSERT INTO dataset_meta VALUES (?,?)').run(publication.dataRootId,publication.schemaVersion);
  })();
  db.prepare('INSERT OR IGNORE INTO diary VALUES (?,?,0)').run('couple-lab',JSON.stringify({entries:[]}));return db;
 }catch(error){
  db.close();
  throw error;
 }
}
