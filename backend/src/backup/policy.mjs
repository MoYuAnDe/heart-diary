import crypto from 'node:crypto';
import fs from 'node:fs';import Database from '../db/sqlite.mjs';
import {monthlyColumns,monthlyTables} from '../import/monthly-memories.mjs';
import {albumCommentsDDL} from '../db/migrations/017-album-comments.mjs';
import {privateDraftsDDL} from '../db/migrations/018-private-drafts.mjs';
import {adminConsoleDDL} from '../db/migrations/019-admin-console.mjs';
import {albumCommentDeletionsDDL} from '../db/migrations/020-album-comment-deletions.mjs';
import {messageDeliveryDDL} from '../db/migrations/021-message-delivery.mjs';
import {locationSharingDDL} from '../db/migrations/022-location-sharing.mjs';
import {locationAdminViewDDL,locationAdminViewSchemaVersion} from '../db/migrations/023-location-admin-view.mjs';
import {sitesImportDDL,sitesSchemaVersion} from '../db/migrations/024-sites-import.mjs';
import {locationLastPointDDL,locationLastPointSchemaVersion} from '../db/migrations/025-location-last-point.mjs';
import {footprintsDDL,footprintsSchemaVersion,footprintTables} from '../db/migrations/026-footprints.mjs';
import {albumInferenceDDL,albumInferenceSchemaVersion,albumInferenceTable} from '../db/migrations/027-album-location-inference.mjs';
import {entryLocationDDL,entryLocationSchemaVersion,diaryEntryCityTable} from '../db/migrations/028-entry-locations.mjs';
export const sitesTables=['sites_import_map','sites_import_runs'];
export const privateDraftTables=['private_draft_revisions','private_draft_heads','private_draft_files'];
export const policy=Object.freeze({
 visited_cities:'city_code first_visit_date note revision created_at updated_at deleted_at',
 album_photo_locations:'photo_id city_code place address latitude longitude altitude taken_at source status revision updated_at',
 [albumInferenceTable]:'photo_id located_at accuracy_meters',
 [diaryEntryCityTable]:'entry_id city_code',
 sites_import_map:'source kind source_id target_id source_sha256 target_revision',
 sites_import_runs:'id source fingerprint imported_at result_json',
 admin_audit_events:'seq event_id occurred_at dataset_epoch actor owner device_id installation_id event_type result reason_code request_id source_ip user_agent target_type target_id version_id operation_id reason before_json after_json',
 auth_installations:'installation_id registration_number public_key device_name state current_device_id binding_generation lock_reset_generation lock_reset_until created_at bound_at last_active_at',
 auth_device_challenges:'challenge_id installation_id purpose public_key device_name payload dataset_epoch auth_generation binding_generation created_at expires_at',
 auth_device_activity:'device_id name login_at last_active_at',
 catalog_meta:'id revision',catalog_item_meta:'kind id used legacy_label created_at updated_at source_json',
 ...Object.fromEntries(Object.entries(monthlyTables).map(([k,t])=>[t,monthlyColumns[k]])),monthly_memory_control:'id epoch',
 album_photos:'id asset_id payload_json source_json revision deleted_at updated_at',album_photo_history:'history_id album_id from_revision to_revision actor_role operation_id changed_at snapshot_json',
 private_draft_revisions:'owner_role kind draft_id mutation_id parent_mutation_id source_id edited_at target_id state content_json attachments_json request_hash seq operation_id submission_json',
 private_draft_heads:'owner_role kind draft_id mutation_id seq',
 private_draft_files:'owner_role sha256 bytes content',
 album_comments:'id photo_id author_role content created_at updated_at revision deleted_at',
 album_comment_delete_history:'history_id comment_id from_revision content updated_at deleted_at operation_id',
 suggestions:'id payload_json source_json revision updated_at',
 read_receipts:'id content_type content_id reader_role read_at content_revision source_json',
 entry_comments:'id entry_id payload_json source_json revision deleted_at updated_at',entry_comment_history:'history_id comment_id from_revision to_revision actor_role operation_id changed_at snapshot_json',
 couple_questions:'id text enabled sort_order created_at updated_at metadata_json',question_cycles:'id started_at metadata_json',daily_question_assignments:'id date question_id cycle_id question_snapshot source created_at metadata_json answers_revision',question_answers:'id assignment_id answer_index text revision created_at updated_at metadata_json',question_batches:'id payload_json',question_catalog_meta:'id revision',

 daily_moods:'id role date payload_json revision deleted_at updated_at',
 small_notes:'id payload_json revision deleted_at updated_at',
 wishes:'id payload_json revision deleted_at updated_at',
 events:'id payload_json revision deleted_at updated_at',
 profiles:'role name avatar_asset_id revision updated_at',relationship_settings:'id start_date revision updated_at',
 entry_photos:'attachment_id entry_id asset_id uploader_role origin_kind sort_order revision state created_at updated_at deleted_at',
 diary:'id payload version',entity_versions:'couple_id entity_type entity_id revision updated_at',entity_history:'history_id couple_id entity_type entity_id from_revision to_revision actor_role operation_id changed_at snapshot_json',history_media:'history_id asset_id',tombstones:'couple_id entity_type entity_id owner_role deleted_revision deleted_at actor_role restored_revision',
 media_assets:'asset_id owner_role relative_key bytes sha256 mime width height origin_kind source_sha256 source_verified state created_at',media_variants:'asset_id variant generator_version relative_key bytes sha256 width height state',media_links:'link_id couple_id owner_type owner_id asset_id sort_order revision deleted_at',notifications:'id event_key recipient_role actor_role type entity_type entity_id parent_entity_id preview created_at read_at metadata revision group_started_at',dataset_meta:'root_id schema_version',credentials:'role password_hash kdf_params',devices:'device_id role credential_hash status created_at',device_sessions:'session_id role device_id token_hash session_generation dataset_epoch auth_generation revoked_at expires_at',login_attempts:'key count until',upload_intents:'upload_id asset_id owner_role device_id dataset_epoch expected_sha256 expected_bytes temp_path state lease_until',operation_receipts:'role device_id dataset_epoch operation_id request_hash status_code result_json entity_type entity_id committed_revision committed_at',change_log:'seq entity_type entity_id revision operation_id event_type at',backup_runtime:'backup_id state lease_until pins_json error_code',entry_moods:'id label enabled sort_order',stickers:'id label asset_id enabled state sort_order',entry_mood_assignments:'entry_id mood_id',entry_orders:'entry_id order_revision'
});
export const businessTables=['diary','entity_versions','entity_history','history_media','tombstones','media_links','notifications'];
export const excludedTables=['credentials','devices','device_sessions','auth_device_activity','auth_installations','auth_device_challenges','login_attempts','upload_intents','operation_receipts','change_log','backup_runtime','dataset_meta','monthly_memory_control','admin_web_sessions','admin_login_attempts','admin_device_pairing','admin_restore_receipts'];
excludedTables.push('message_stream_heads','message_stream_entries','location_device_state','location_role_state','location_last_points');
export const hash=b=>crypto.createHash('sha256').update(b).digest('hex');
// SQLite retains checkout line endings in stored DDL; migration template literals use LF.
function schemaShape(db){return db.prepare("SELECT type,name,tbl_name,sql FROM sqlite_master WHERE substr(name,1,7) <> 'sqlite_' OR type='index' ORDER BY type,name").all().map(row=>({...row,sql:row.sql?.replaceAll('\r\n','\n')??null,...(row.type==='table'?{columns:db.pragma('table_xinfo('+row.name+')'),foreignKeys:db.pragma('foreign_key_list('+row.name+')'),indexes:db.pragma('index_list('+row.name+')').sort((a,b)=>a.name.localeCompare(b.name)).map(i=>({...i,columns:db.pragma('index_xinfo('+i.name+')')}))}:{})}))}
const schemaFiles={1:'./schemas/m1.sql',2:'./schemas/m2-fields.sql',3:'./schemas/m2-photos.sql',4:'./schemas/m2-profiles.sql',5:'./schemas/m2-events.sql',6:'./schemas/m2-wishes.sql',7:'./schemas/m2-notes.sql',8:'./schemas/m2-daily-moods.sql',9:'./schemas/m2-questions.sql',10:'./schemas/m2-comments.sql',11:'./schemas/m2-notifications.sql',12:'./schemas/m2-suggestions.sql',13:'./schemas/m2-album.sql',14:'./schemas/m2-monthly-1021.sql',15:'./schemas/m2-catalogs-1022.sql',16:'./schemas/m2-security-1024.sql',17:'../db/schema.sql'};
const sourceDDL=new Map(Object.entries(schemaFiles).map(([version,file])=>[Number(version),fs.readFileSync(new URL(file,import.meta.url),'utf8')]));
sourceDDL.set(18,sourceDDL.get(17)+'\n'+albumCommentsDDL);
sourceDDL.set(19,sourceDDL.get(18)+'\n'+privateDraftsDDL);
sourceDDL.set(20,sourceDDL.get(19)+'\n'+adminConsoleDDL);
sourceDDL.set(21,sourceDDL.get(20)+'\n'+albumCommentDeletionsDDL);
sourceDDL.set(22,sourceDDL.get(21)+'\n'+messageDeliveryDDL+'\n'+locationSharingDDL);
sourceDDL.set(locationAdminViewSchemaVersion,sourceDDL.get(22)+'\n'+locationAdminViewDDL);
sourceDDL.set(sitesSchemaVersion,sourceDDL.get(locationAdminViewSchemaVersion)+'\n'+sitesImportDDL);
sourceDDL.set(locationLastPointSchemaVersion,sourceDDL.get(sitesSchemaVersion)+'\n'+locationLastPointDDL);
sourceDDL.set(footprintsSchemaVersion,sourceDDL.get(locationLastPointSchemaVersion)+'\n'+footprintsDDL);
sourceDDL.set(albumInferenceSchemaVersion,sourceDDL.get(footprintsSchemaVersion)+'\n'+albumInferenceDDL);
sourceDDL.set(entryLocationSchemaVersion,sourceDDL.get(albumInferenceSchemaVersion)+'\n'+entryLocationDDL);
const approvedSchemas=new Map();for(const [version,ddl]of sourceDDL){const canonical=new Database(':memory:');try{canonical.exec(ddl);approvedSchemas.set(version,JSON.stringify(schemaShape(canonical)))}finally{canonical.close()}}
// Exact1020 v14 structure is still trusted for startup/backup verification, then migrated.
const oldMonthly=new Database(':memory:');let oldMonthlyShape;try{oldMonthly.exec(fs.readFileSync(new URL('./schemas/m2-monthly-1020.sql',import.meta.url),'utf8'));oldMonthlyShape=JSON.stringify(schemaShape(oldMonthly))}finally{oldMonthly.close()}
// Static DDL is the versioned contract: types, constraints, indexes and SQL clauses all fail closed.
export function checkSchema(db){const shape=JSON.stringify(schemaShape(db));for(const [version,approved]of approvedSchemas)if(shape===approved)return version;if(shape===oldMonthlyShape)return 14;throw Error('UNKNOWN_SCHEMA')}
export const businessTablesFor=db=>{const v=checkSchema(db);return v===1?businessTables:[...businessTables,'entry_moods','stickers','entry_mood_assignments','entry_orders',...(v>=3?['entry_photos']:[]),...(v>=4?['profiles','relationship_settings']:[]),...(v>=5?['events']:[]),...(v>=6?['wishes']:[]),...(v>=7?['small_notes']:[]),...(v>=8?['daily_moods']:[]),...(v>=11?['read_receipts']:[]),...(v>=12?['suggestions']:[]),...(v>=13?['album_photos','album_photo_history']:[]),...(v>=14?Object.values(monthlyTables):[]),...(v>=15?['catalog_meta','catalog_item_meta']:[]),...(v>=10?['entry_comments','entry_comment_history']:[]),...(v>=9?['couple_questions','question_cycles','daily_question_assignments','question_answers','question_batches','question_catalog_meta']:[]),...(v>=18?['album_comments']:[]),...(v>=19?privateDraftTables:[]),...(v>=20?['admin_audit_events']:[]),...(v>=21?['album_comment_delete_history']:[]),...(v>=24?sitesTables:[]),...(v>=footprintsSchemaVersion?footprintTables:[]),...(v>=albumInferenceSchemaVersion?[albumInferenceTable]:[]),...(v>=entryLocationSchemaVersion?[diaryEntryCityTable]:[])]};
export const schemaDDL=version=>{if(!sourceDDL.has(version))throw Error('UNKNOWN_SCHEMA');return sourceDDL.get(version)};
const selectRows=(db,table)=>db.prepare('SELECT '+policy[table].split(' ').join(',')+' FROM '+table+(table==='admin_audit_events'?' ORDER BY seq':''));
export const rows=(db,table)=>selectRows(db,table).all().sort((a,b)=>JSON.stringify(a).localeCompare(JSON.stringify(b)));
export const copyRows=(db,table)=>privateDraftTables.includes(table)||table==='admin_audit_events'?selectRows(db,table).iterate():rows(db,table);
function incrementalDigest(rows){
  const digest=crypto.createHash('sha256').update('[');
  let count=0;
  for(const row of rows){
    if(count++)digest.update(',');
    digest.update(JSON.stringify(row));
  }
  return {rows:count,sha256:digest.update(']').digest('hex')};
}
export const digests=db=>Object.fromEntries(businessTablesFor(db).map(t=>{
  // BLOB bytes are verified against each row's SHA in closure(). Digest the
  // file metadata and stream the potentially large revision snapshots.
  if(t==='private_draft_files')return [t,incrementalDigest(
    db.prepare('SELECT owner_role,sha256,bytes FROM private_draft_files ORDER BY owner_role,sha256').iterate())];
  if(t==='private_draft_revisions')return [t,incrementalDigest(
    db.prepare('SELECT '+policy[t].split(' ').join(',')+' FROM private_draft_revisions ORDER BY owner_role,seq').iterate())];
  if(t==='admin_audit_events')return [t,incrementalDigest(copyRows(db,t))];
  const selected=rows(db,t);
  return [t,{rows:selected.length,sha256:hash(JSON.stringify(selected))}];
}));
