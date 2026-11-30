import {footprintsSchemaVersion} from '../db/migrations/026-footprints.mjs';
import {albumInferenceSchemaVersion} from '../db/migrations/027-album-location-inference.mjs';
import {entryLocationSchemaVersion} from '../db/migrations/028-entry-locations.mjs';
import {validAlbumRow} from '../features/album-contract.mjs';
import {locationAdminViewSchemaVersion} from '../db/migrations/023-location-admin-view.mjs';
import {locationLastPointSchemaVersion} from '../db/migrations/025-location-last-point.mjs';
import {validAlbumCommentDeletionRow,validAlbumCommentRow} from '../features/album-comments-contract.mjs';
import {monthlyColumns,monthlyTables,validMonthlyBundle} from '../import/monthly-memories.mjs';
import {validSuggestionRow} from '../features/suggestions-contract.mjs';
import {validNotificationRow,validReceiptRow} from '../features/notifications-contract.mjs';
import {validCommentRow} from '../features/comments-contract.mjs';
import {validQuestionBundle} from '../db/migrations/008-questions.mjs';
import {validDailyMoodRow} from '../features/daily-moods-contract.mjs';
import {validNoteRow} from '../features/notes-contract.mjs';
import {validWishRow} from '../features/wishes-contract.mjs';
import {validEventRow} from '../features/events-contract.mjs';
const entryColumns=['id','date','time','text','why','mood','moodOptionId','stickerId','favorite','memorial','author','authorRole','owner_role','photos','orderRevision','legacyOrder','legacyMetadata'];
import {validProfile} from '../features/couple-contract.mjs';
const names=['entries','entry-moods','stickers'];
import {parseEntryV2} from '../entries/contract.mjs';
import {photoAliasMatches} from '../entries/photo-projection.mjs';
function validEntry(e,moduleVersion){
 if(!e||typeof e.id!=='string'||typeof e.text!=='string'||typeof e.date!=='string'||!['peng','ping','admin','unknown'].includes(e.owner_role))return false;
 if(e.apiVersion!==2)return true;
 if(!photoAliasMatches(e,moduleVersion===1?1:9))return false;
 // Old reading records can have an explicitly unknown date. Normalize only a
 // temporary validation view; snapshots always copy the original stored JSON.
 if(e.date===''&&e.time==null)e={...e,date:'2000-01-01',time:null,...(!Object.hasOwn(e,'author')?{author:e.owner_role==='peng'?0:1}:{}),...(!Object.hasOwn(e,'legacyOrder')?{legacyOrder:0}:{})};
 if(e.authorRole!==e.owner_role||e.author!==(e.owner_role==='peng'?0:1)||!Number.isSafeInteger(e.legacyOrder)||e.legacyOrder<0||!Number.isSafeInteger(e.orderRevision)||e.orderRevision<1)return false;
 try{parseEntryV2({apiVersion:2,operationId:'backup-check',deviceId:'backup-check',datasetEpoch:'backup-check',expectedRevision:null,payload:{entryId:e.id,...Object.fromEntries(['date','time','text','why','mood','moodOptionId','stickerId','favorite','memorial','photos'].map(k=>[k,e[k]])),expectedOrderRevision:e.orderRevision}});return true}catch{return false}
}
export function backupModule(name,schemaVersion){
 if(![...names,'profiles','events','wishes','small-notes','daily-moods','questions','entry-comments','notifications','read-receipts','suggestions','album-photos','monthly-memories','album-comments','album-comment-deletions'].includes(name)||!([1,...(['entries','entry-moods','stickers'].includes(name)?[2]:[])].includes(schemaVersion)))throw Error('UNSUPPORTED_MODULE');
 if(name==='album-comments')return {columns:['id','photo_id','author_role','content','created_at','updated_at','revision','deleted_at'],relations:['album_photos'],validate:v=>Array.isArray(v)&&v.every(validAlbumCommentRow)&&new Set(v.map(r=>r.id)).size===v.length};
 if(name==='album-comment-deletions')return {columns:['history_id','comment_id','from_revision','content','updated_at','deleted_at','operation_id'],
  relations:['album_comments'],validate:v=>Array.isArray(v)&&v.every(validAlbumCommentDeletionRow)&&
   new Set(v.map(r=>r.history_id)).size===v.length&&new Set(v.map(r=>r.comment_id)).size===v.length};
 if(name==='monthly-memories')return {columns:Object.keys(monthlyColumns),relations:[...Object.values(monthlyTables),'diary','album_photos','daily_question_assignments','question_answers'],validate:validMonthlyBundle};
 if(name==='album-photos')return{columns:['id','asset_id','payload_json','source_json','revision','deleted_at','updated_at'],relations:['album_photo_history','media_links','media_assets'],validate:v=>Array.isArray(v)&&v.every(validAlbumRow)&&new Set(v.map(n=>n.id)).size===v.length};
 if(name==='suggestions')return{columns:['id','payload_json','source_json','revision','updated_at'],relations:[],validate:v=>Array.isArray(v)&&v.every(validSuggestionRow)&&new Set(v.map(n=>n.id)).size===v.length};
 if(name==='notifications')return{columns:['id','event_key','recipient_role','actor_role','type','entity_type','entity_id','parent_entity_id','preview','created_at','read_at','metadata','revision','group_started_at'],relations:[],validate:v=>Array.isArray(v)&&v.every(validNotificationRow)&&new Set(v.map(n=>n.id)).size===v.length&&new Set(v.map(n=>n.event_key)).size===v.length};
 if(name==='read-receipts')return{columns:['id','content_type','content_id','reader_role','read_at','content_revision','source_json'],relations:['small_notes','entry_comments'],validate:v=>Array.isArray(v)&&v.every(validReceiptRow)&&new Set(v.map(n=>n.id)).size===v.length&&new Set(v.map(n=>[n.content_type,n.content_id,n.reader_role].join(':'))).size===v.length};
 if(name==='entry-comments')return{columns:['id','entry_id','payload_json','source_json','revision','deleted_at','updated_at'],relations:['entry_comment_history','entry_moods','stickers'],validate:value=>Array.isArray(value)&&new Set(value.map(v=>v?.id)).size===value.length&&value.every(validCommentRow)};
 if(name==='questions')return{columns:['catalog','cycles','assignments','answers','batches','meta'],relations:['couple_questions','question_cycles','daily_question_assignments','question_answers','question_batches','question_catalog_meta'],validate:validQuestionBundle};
 if(name==='daily-moods')return{columns:['id','role','date','payload_json','revision','deleted_at','updated_at'],relations:[],validate:value=>Array.isArray(value)&&new Set(value.map(v=>v?.id)).size===value.length&&new Set(value.map(v=>v?.role+':'+v?.date)).size===value.length&&value.every(validDailyMoodRow)};
 if(name==='small-notes')return{columns:['id','payload_json','revision','deleted_at','updated_at'],relations:['stickers'],validate:value=>Array.isArray(value)&&new Set(value.map(v=>v?.id)).size===value.length&&value.every(validNoteRow)};
 if(name==='wishes')return{columns:['id','payload_json','revision','deleted_at','updated_at'],relations:[],validate:value=>Array.isArray(value)&&new Set(value.map(v=>v?.id)).size===value.length&&value.every(validWishRow)};
 if(name==='events')return{columns:['id','payload_json','revision','deleted_at','updated_at'],relations:[],validate:value=>Array.isArray(value)&&new Set(value.map(v=>v?.id)).size===value.length&&value.every(validEventRow)};
 if(name==='profiles')return{columns:['role','name','avatar_asset_id','revision','updated_at'],relations:['media_links','media_assets','relationship_settings'],validate:value=>Array.isArray(value)&&value.length<=2&&new Set(value.map(v=>v?.role)).size===value.length&&value.every(validProfile)};
 return{columns:name==='entries'?entryColumns:name==='entry-moods'?['id','label','enabled','sort_order']:['id','label','asset_id','enabled','state','sort_order'],relations:schemaVersion===2&&['entry-moods','stickers'].includes(name)?['catalog_meta','catalog_item_meta',...(name==='stickers'?['media_assets']:[])]:name==='entries'?['media_links','history_media','entry_mood_assignments','entry_orders',...(schemaVersion===2?['entry_photos']:[])]:name==='stickers'?['media_assets']:[],validate:value=>Array.isArray(value)&&new Set(value.map(v=>v?.id)).size===value.length&&value.every(v=>name==='entries'?validEntry(v,schemaVersion):v&&typeof v.id==='string'&&typeof v.label==='string'&&[0,1].includes(v.enabled))};
}
export function moduleDeclaration(sourceSchemaVersion){
 if(![2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,locationAdminViewSchemaVersion,24,locationLastPointSchemaVersion,footprintsSchemaVersion,albumInferenceSchemaVersion,entryLocationSchemaVersion].includes(sourceSchemaVersion))throw Error('UNSUPPORTED_MODULE_SCHEMA');
 const included=[...names,...(sourceSchemaVersion>=4?['profiles']:[]),...(sourceSchemaVersion>=5?['events']:[]),...(sourceSchemaVersion>=6?['wishes']:[]),...(sourceSchemaVersion>=7?['small-notes']:[]),...(sourceSchemaVersion>=8?['daily-moods']:[]),...(sourceSchemaVersion>=9?['questions']:[]),...(sourceSchemaVersion>=10?['entry-comments']:[]),...(sourceSchemaVersion>=11?['notifications','read-receipts']:[]),...(sourceSchemaVersion>=12?['suggestions']:[]),...(sourceSchemaVersion>=13?['album-photos']:[]),...(sourceSchemaVersion>=14?['monthly-memories']:[]),...(sourceSchemaVersion>=18?['album-comments']:[]),...(sourceSchemaVersion>=19?['private-drafts']:[]),...(sourceSchemaVersion>=20?['admin-audit']:[]),...(sourceSchemaVersion>=21?['album-comment-deletions']:[]),...(sourceSchemaVersion>=24?['sites-import']:[]),...(sourceSchemaVersion>=footprintsSchemaVersion?['footprints']:[])];
 const declaration={formatVersion:2,businessScope:'m2.incremental',includedModules:included,moduleSchemaVersions:Object.fromEntries(included.map(n=>[n,n==='entries'&&sourceSchemaVersion>=3||['entry-moods','stickers'].includes(n)&&sourceSchemaVersion>=15?2:1])),requiredCapabilities:['entry-v2',sourceSchemaVersion>=3?'ordered-attachments-v2':'ordered-attachments-v1',...(sourceSchemaVersion>=4?['couple-profiles-v1']:[]),...(sourceSchemaVersion>=5?['special-dates-v1']:[]),...(sourceSchemaVersion>=6?['shared-wishes-v1']:[]),...(sourceSchemaVersion>=7?['small-notes-v1']:[]),...(sourceSchemaVersion>=8?['daily-moods-v1']:[]),...(sourceSchemaVersion>=9?['questions-reveal-v1']:[]),...(sourceSchemaVersion>=10?['entry-comments-v1']:[]),...(sourceSchemaVersion>=11?['notifications-receipts-v1']:[]),...(sourceSchemaVersion>=12?['shared-suggestions-v1']:[]),...(sourceSchemaVersion>=13?['album-photos-v1']:[]),...(sourceSchemaVersion>=14?['monthly-memories-v1']:[]),...(sourceSchemaVersion>=15?['admin-catalogs-v1']:[]),...(sourceSchemaVersion>=18?['album-comments-v1']:[]),...(sourceSchemaVersion>=19?['private-drafts-v1']:[]),...(sourceSchemaVersion>=20?['admin-audit-v1']:[]),...(sourceSchemaVersion>=21?['album-comment-deletions-v1']:[]),...(sourceSchemaVersion>=24?['sites-import-v1']:[]),...(sourceSchemaVersion>=footprintsSchemaVersion?['footprints-v1']:[])],sourceSchemaVersion};
 if(sourceSchemaVersion>=entryLocationSchemaVersion)declaration.requiredCapabilities.push('entry-location-v1');
 return declaration;
}
export function verifyModuleBundle(manifest,required=names){
 if(manifest?.formatVersion!==2||manifest.businessScope!=='m2.incremental'||manifest.sourceSchemaVersion!==manifest.source?.schemaVersion)throw Error('UNSUPPORTED_MODULE_BUNDLE');
 const expected=moduleDeclaration(manifest.sourceSchemaVersion);for(const k of ['includedModules','moduleSchemaVersions','requiredCapabilities'])if(JSON.stringify(manifest[k])!==JSON.stringify(expected[k]))throw Error('UNSUPPORTED_MODULE_BUNDLE');if(required.some(n=>!manifest.includedModules.includes(n)))throw Error('MISSING_REQUIRED_MODULE');return true;
}
