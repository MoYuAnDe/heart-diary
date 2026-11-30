import {sendReadableJson,sendReadableJsonBytes} from './read-validator.mjs';
import {serveDiaryPagination} from './entries/pagination.mjs';
import {readMonthlyMemory,listMonthlyMemories,readMonthlySources,reviewMonthlyMemory,monthlyTarget,executeMonthlyCommand} from './features/monthly-memories.mjs';
import {readAlbum,readAlbumPhoto,executeAlbumCommand} from './features/album.mjs';
import {albumIdValid} from './features/album-contract.mjs';
import {footprintsSchemaVersion} from './db/migrations/026-footprints.mjs';
import {readFootprints,readCityPhotos,readCityEntries,changeVisitedCity,readPhotoLocation,savePhotoLocation,scanPhotoLocation} from './features/footprints.mjs';
import {albumCommentIdValid} from './features/album-comments-contract.mjs';
import {readAlbumComments,executeAlbumCommentCommand} from './features/album-comments.mjs';
import {
 privateDraftOwner,privateDraftBodyLimit,privateDraftFileLimit,readPrivateDrafts,
 readPrivateDraftHistory,putPrivateDraft,putPrivateDraftFile,readPrivateDraftFile,
} from './features/private-drafts.mjs';
import {submitPrivateDraft,verifyPrivateDraftCompletion} from './features/private-draft-submission.mjs';
import {readSuggestions,readSuggestion,executeSuggestionCommand} from './features/suggestions.mjs';
import {suggestionIdValid} from './features/suggestions-contract.mjs';
import {activityNotifications} from './features/notifications-events.mjs';
import {readNotifications,readNotification,notificationTarget,readReceipts,executeNotificationCommand} from './features/notifications.mjs';
import {notificationId} from './features/notifications-contract.mjs';
import {messageReadState,serveMessageStream} from './features/message-stream.mjs';
import {createLocationService} from './features/location.mjs';
import {locationAdminViewSchemaVersion} from './db/migrations/023-location-admin-view.mjs';
import {readComments,readComment,readCommentHistory,executeCommentCommand} from './features/comments.mjs';
import {publicEntry} from './entries/projection.mjs';
import {commentIdValid} from './features/comments-contract.mjs';
import {readQuestions,executeQuestionCommand} from './features/questions.mjs';
import {readDailyMoods,executeDailyMoodCommand} from './features/daily-moods.mjs';
import {noteIdValid} from './features/notes-contract.mjs';
import {readNotes,readNote,executeNoteCommand} from './features/notes.mjs';
import {readWishes,readWish,readWishEntries,executeWishCommand} from './features/wishes.mjs';
import {readEvents,readEvent,executeEventCommand} from './features/events.mjs';
import {readCouple,readHome,executeCoupleCommand} from './features/couple.mjs';
import {androidUpdatesDirectory,readStableRelease,serveAndroidUpdates} from './updates/android.mjs';
import {androidUpdateAccess} from './updates/device-access.mjs';
import http from 'node:http';import fs from 'node:fs';
import {validateStartup,admissionReady} from './restore/startup.mjs';import {checkDescriptor} from './restore/descriptor.mjs';
import {loadRuntimeConfig,readStartupJson} from './config/runtime.mjs';
import {serveAdmin} from './admin/routes.mjs';
import {serveAdminWeb} from './admin/static.mjs';
import {createBackupJobs} from './admin/backup-jobs.mjs';
import {acquireCoordination} from './backup/coordination.mjs';
import {adminRequestMeta,recordAdminEvent,recordBusinessEvent} from './admin/audit.mjs';
import {readHistory} from './history/service.mjs';import {listTrash} from './trash/service.mjs';
import {createMediaService} from './media/upload.mjs';import {reconcileMedia} from './media/reconcile.mjs';import {openMedia} from './media/read.mjs';import {fileIdentity} from './media/publish.mjs';
import {openDatabase} from './db/worker.mjs';import {seedCredentials,prepareLogin,completeLogin,authenticate,roles} from './auth/sessions.mjs';import {readSecurityDevices,executeSecurityCommand} from './auth/account-security.mjs';import {fail,authorize,idValid} from './auth/authorize.mjs';import {readEntries,findActiveEntry} from './entries/queries.mjs';import {executeCommand} from './commands/execute.mjs';
let config;
try {
 config=loadRuntimeConfig();
 if(config.mode==='coordinated'&&config.androidUpdatesDir!==undefined){
  try{
   const directory=await androidUpdatesDirectory(config.androidUpdatesDir);
   if(!await readStableRelease(directory))throw Error('MISSING_STABLE_RELEASE');
  }catch{throw Error('CONFIGURED_STABLE_RELEASE_UNAVAILABLE')}
 }
}
catch (error) { process.send?.({event:'config-error',code:error.message}); throw error; }
const coordinated=config.mode==='coordinated',managed=config.mode!=='legacy',base=config.base;
process.umask(managed?0o027:0o077);
import {catalogManifestLimit,readCatalog,readCatalogSnapshot} from './catalogs/read.mjs';
import {readAdminCatalogs,executeCatalogCommand,addMemberSticker} from './catalogs/admin.mjs';
import {createDeviceChallenge,completeDeviceAuth,readInstallations,executeInstallationCommand,deviceAuthRateLimiter} from './auth/device-binding.mjs';
const startup=coordinated?validateStartup(base):null;
const publication=coordinated?startup.publication:checkDescriptor(readStartupJson(config.publicationFile,'PUBLICATION'));
const passwords=coordinated?null:readStartupJson(config.bootstrapFile,'BOOTSTRAP');
let db=coordinated&&!startup.ready?null:openDatabase(publication,base);if(!coordinated)seedCredentials(db,passwords);
let nowOffset=0,injectTransactionFailure=false;const now=()=>Date.now()+nowOffset;
const location=db&&publication.schemaVersion>=22?createLocationService(db,{ttlSeconds:config.locationTtlSeconds}):null;
if(location)setInterval(()=>{if(db&&!draining&&!backupCutActive)location.prune(now())},15000).unref();
const limitDeviceAuth=deviceAuthRateLimiter();
const paused=new Map();async function fault(name){const pause=paused.get(name);if(pause){process.send?.({event:'hit',name});await pause.wait}}
const media=db?createMediaService(db,publication,fault,base):null;const reconcileReport=db?reconcileMedia(db,media.root):null;
let backupCutActive=false;
const backupJobs=db&&config.adminOrigin&&config.backupRecipient?createBackupJobs({base,publication,
 recipient:config.backupRecipient,identityPath:config.backupIdentity,
 managerRestore:coordinated&&process.send&&process.env.M1_BACKUP_RESTORE_ENABLED==='1'?
   input=>process.send({event:'web-backup-restore',input}):undefined,
 withCut:async fn=>{
  const lock=coordinated?acquireCoordination(base+'/control/publication.lock'):undefined;
  backupCutActive=true;
  try{return await fn()}finally{backupCutActive=false;if(lock!==undefined)fs.closeSync(lock)}
 }}):null;
async function readBytes(req,limit){
 if(Number(req.headers['content-length'])>limit){req.resume();fail(413,'REQUEST_TOO_LARGE')}
 let bytes=0;const chunks=[];for await(const c of req.iterator({destroyOnReturn:false})){bytes+=c.length;if(bytes>limit){req.resume();fail(413,'REQUEST_TOO_LARGE')}chunks.push(c)}
 return Buffer.concat(chunks,bytes);
}
async function json(req,limit=8192){
 const bytes=await readBytes(req,limit);
 try{return JSON.parse(bytes.toString('utf8'))}catch{fail(400,'INVALID_JSON')}
}
const send=(res,status,body)=>{res.writeHead(status,{'content-type':'application/json','cache-control':'no-store'});res.end(JSON.stringify(body))};
function draftCursor(params){
 if([...params].length===0)return 0;
 const value=params.get('after');
 if([...params].length!==1||! /^(0|[1-9][0-9]{0,15})$/.test(value??'')||!Number.isSafeInteger(Number(value)))fail(400,'INVALID_CURSOR');
 return Number(value);
}
let draining=false,inFlight=0;
const assertGate=(backupStatus=false)=>{if(!db||draining||backupCutActive&&!backupStatus||managed&&(coordinated?!admissionReady(base,publication):(fs.existsSync(config.maintenanceFile)||fs.existsSync(config.backupGateFile))))fail(503,'MAINTENANCE')};
const updateAccess=androidUpdateAccess(now);
const server=http.createServer(async(req,res)=>{inFlight++;try{
 if(await serveAndroidUpdates(req,res,config.androidUpdatesDir,config,{access:updateAccess,authorize:()=>{
  assertGate();
  const actor=authenticate(db,req,publication,now(),{touchActivity:false});
  if(!['peng','ping'].includes(actor.role))fail(403,'FORBIDDEN');
  if(publication.schemaVersion<17||!db.prepare("SELECT 1 FROM auth_installations WHERE current_device_id=? AND state='bound'").get(actor.deviceId)){
   fail(401,'DEVICE_BINDING_REQUIRED');
  }
  return actor;
 }}))return;
 const requestUrl=new URL(req.url,'http://127.0.0.1'),path=requestUrl.pathname;
 if(path==='/admin'||path.startsWith('/admin/')){await serveAdminWeb(req,res,requestUrl,config);return;}
 const backupStatus=req.method==='GET'&&/^\/api\/admin\/v1\/backup-jobs(?:\/[a-f0-9-]+)?$/.test(path);
 assertGate(backupStatus);
 if(path==='/healthz'){
  if(req.method!=='GET'||requestUrl.search)fail(404,'NOT_FOUND');
  db.prepare('SELECT 1').get();send(res,200,{status:'ready'});return;
 }
 const adminRoute=path.startsWith('/api/admin/v1/');
 const auditMeta=adminRoute||publication.schemaVersion>=20&&!['GET','HEAD'].includes(req.method)?adminRequestMeta(req):null;
 if(adminRoute){
  await serveAdmin({db,publication,req,res,url:requestUrl,config,now,meta:auditMeta,media,mediaRoot:media.root,json,readBytes,send,assertGate:()=>assertGate(backupStatus),location,backupJobs,
   injectTransactionFailure:()=>{const value=injectTransactionFailure;injectTransactionFailure=false;return value}});
  return;
 }
 if(['/api/v2/device-auth/challenge','/api/v2/device-auth/complete'].includes(path)){
  if(req.method!=='POST')fail(405,'METHOD_NOT_ALLOWED');if(requestUrl.search)fail(400,'INVALID_QUERY');limitDeviceAuth(req.socket.remoteAddress??'unknown',now());
  const input=await json(req);assertGate();
  const pairingRequest=req.headers['x-device-pairing']==='refresh'?{deviceModel:req.headers['x-device-model'],
   androidVersion:req.headers['x-android-version'],appVersion:req.headers['x-app-version']}:undefined;
  send(res,200,path.endsWith('/challenge')?createDeviceChallenge(db,input,publication,now()):
   completeDeviceAuth(db,input,publication,now(),{meta:auditMeta,pairingRequest}));return;
 }
 if(req.method==='POST'&&path==='/api/v1/login'){
  let input;
  try{input=await json(req);assertGate();const verified=prepareLogin(db,input,now());await fault('login.verified');assertGate();
   send(res,200,completeLogin(db,input,publication,now(),verified,auditMeta));}
  catch(error){if(auditMeta&&error.status<500)recordAdminEvent(db,publication,auditMeta,
   {eventType:'APP_LOGIN',owner:input?.role,result:'failure',reasonCode:error.code},now());throw error;}
  return;
 }
 const mobileContext=()=>{
  const session=authenticate(db,req,publication,now());
  return auditMeta?{...session,adminAudit:{publication,meta:auditMeta}}:session;
 };
 const ctx=mobileContext();
 if(path==='/api/v2/message-events/read-state'){
  if(publication.schemaVersion<22)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if(req.method!=='POST')fail(405,'METHOD_NOT_ALLOWED');
  if(requestUrl.search)fail(400,'INVALID_QUERY');
  const input=await json(req,8192);assertGate();
  send(res,200,messageReadState(db,mobileContext(),input));return;
 }
 if(path==='/api/v2/message-events'){
  if(publication.schemaVersion<22)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  serveMessageStream({db,ctx,req,res,url:requestUrl,recheck:()=>{
   assertGate();return authenticate(db,req,publication,now(),{touchActivity:false});
  }});
  return;
 }
 if(serveDiaryPagination(db,ctx,req,res,requestUrl,now()))return;
 const recheck=()=>{assertGate();return mobileContext()};
 const cityRoute=/^\/api\/v2\/footprints\/cities\/([0-9]{6})$/.exec(path);
 const cityEntriesRoute=/^\/api\/v2\/footprints\/cities\/([0-9]{6})\/entries$/.exec(path);
 const photoLocationRoute=/^\/api\/v2\/album\/([^/]+)\/location(?:\/(scan))?$/.exec(path);
 if(path==='/api/v2/footprints'||cityRoute||cityEntriesRoute||photoLocationRoute){
  if(publication.schemaVersion<footprintsSchemaVersion)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if(cityRoute&&req.method==='GET'){send(res,200,readCityPhotos(db,ctx,cityRoute[1],requestUrl.searchParams));return;}
  if(cityEntriesRoute&&req.method==='GET'){send(res,200,readCityEntries(db,ctx,cityEntriesRoute[1],requestUrl.searchParams,now()));return;}
  if(requestUrl.search)fail(400,'INVALID_QUERY');
  if(path==='/api/v2/footprints'&&req.method==='GET'){send(res,200,readFootprints(db,ctx));return;}
  if(cityRoute&&['PUT','DELETE'].includes(req.method)){
   const body=await json(req,2048);
   if((req.method==='DELETE')!==(body?.remove===true))fail(400,'INVALID_CITY_CHANGE');
   send(res,200,changeVisitedCity(db,recheck(),cityRoute[1],body,now()));return;
  }
  if(photoLocationRoute){
   let id;
   try{id=decodeURIComponent(photoLocationRoute[1]);}catch{fail(400,'INVALID_ALBUM');}
   if(photoLocationRoute[2]&&req.method==='POST'){
    const body=await json(req,2048);
    send(res,200,await scanPhotoLocation(db,recheck(),id,body,media.root,recheck,now));return;
   }
   if(!photoLocationRoute[2]&&req.method==='GET'){send(res,200,readPhotoLocation(db,ctx,id));return;}
   if(!photoLocationRoute[2]&&req.method==='PUT'){
    const body=await json(req,2048);
    send(res,200,{location:savePhotoLocation(db,recheck(),id,body,now())});return;
   }
  }
  fail(405,'METHOD_NOT_ALLOWED');
 }
 const locationAction=path.match(/^\/api\/v2\/location(?:\/(consent|view|point|admin-view-consent))?$/);
 if(locationAction){
  if(!location)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if(requestUrl.search)fail(400,'INVALID_QUERY');
  const action=locationAction[1];
  if(action==='admin-view-consent'&&publication.schemaVersion<locationAdminViewSchemaVersion)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if(req.method!==(action?'POST':'GET'))fail(405,'METHOD_NOT_ALLOWED');
  if(!action){send(res,200,location.read(ctx,now()));return;}
  const input=await json(req,2048),fresh=recheck(),at=now();
  const result=action==='consent'?location.setConsent(fresh,input,at):action==='view'?location.setView(fresh,input,at):
   action==='admin-view-consent'?location.setAdminViewConsent(fresh,input,at):location.upload(fresh,input,at);
  send(res,200,result);return;
 }
 const draftItem=path.match(/^\/api\/v2\/private-drafts\/([^/]+)\/([^/]+)(\/revisions)?$/);
 const draftFile=path.match(/^\/api\/v2\/private-draft-files\/([^/]+)$/);
 if(path==='/api/v2/private-drafts'||draftItem||draftFile){
  if(publication.schemaVersion<19)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  privateDraftOwner(ctx);
  if(req.method==='GET'&&path==='/api/v2/private-drafts'){
   send(res,200,readPrivateDrafts(db,ctx,draftCursor(requestUrl.searchParams),now()));return;
  }
  if(req.method==='GET'&&draftItem?.[3]){
   send(res,200,readPrivateDraftHistory(db,ctx,draftItem[1],draftItem[2],draftCursor(requestUrl.searchParams),now()));return;
  }
  if(requestUrl.search)fail(400,'INVALID_QUERY');
  if(req.method==='PUT'&&draftItem&&!draftItem[3]){
   const input=await json(req,privateDraftBodyLimit),fresh=recheck();
   send(res,200,putPrivateDraft(db,fresh,draftItem[1],draftItem[2],input,now(),
    (key,mutation)=>verifyPrivateDraftCompletion(db,fresh,key,mutation)));return;
  }
  if(req.method==='PUT'&&draftFile){
   const bytes=await readBytes(req,privateDraftFileLimit);
   send(res,200,putPrivateDraftFile(db,recheck(),draftFile[1],bytes));return;
  }
  if(draftFile&&['GET','HEAD'].includes(req.method)){
   const head=req.method==='HEAD',data=readPrivateDraftFile(db,ctx,draftFile[1],head);
   res.writeHead(200,{'content-type':'application/octet-stream','cache-control':'private, no-store','content-length':head?data:data.length,'x-content-type-options':'nosniff'});
   res.end(head?undefined:data);return;
  }
  fail(405,'METHOD_NOT_ALLOWED');
 }
 const submitDraft=(kind,input,execute)=>{
  const fresh=recheck(),at=now();
  const draftId=req.headers['x-private-draft-id'],mutation=req.headers['x-private-draft-mutation'];
  if(draftId===undefined&&mutation===undefined)return execute(fresh,at);
  if(publication.schemaVersion<19)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if(!kind)fail(400,'INVALID_DRAFT_SUBMISSION');
  return submitPrivateDraft(db,fresh,kind,draftId,mutation,req.method,path,input,at,()=>execute(fresh,at));
 };
 if(path==='/api/v2/device-auth/session'){
  if(req.method!=='GET')fail(405,'METHOD_NOT_ALLOWED');
  if(requestUrl.search)fail(400,'INVALID_QUERY');
  if(publication.schemaVersion<17)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if(ctx.role==='admin')fail(403,'FORBIDDEN');
  if(!db.prepare("SELECT 1 FROM auth_installations WHERE current_device_id=? AND state='bound'").get(ctx.deviceId))fail(401,'DEVICE_BINDING_REQUIRED');
  send(res,200,{role:ctx.role,deviceId:ctx.deviceId,sessionGeneration:ctx.sessionGeneration});return;
 }
 if(path.startsWith('/api/v2/account-security/')){
  if(publication.schemaVersion<16)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if(path==='/api/v2/account-security/installations'){
   if(publication.schemaVersion<17)fail(426,'SCHEMA_UPGRADE_REQUIRED');if(requestUrl.search)fail(400,'INVALID_QUERY');if(req.method!=='GET')fail(405,'METHOD_NOT_ALLOWED');send(res,200,readInstallations(db,ctx));return;
  }
  const installationAction=path.slice('/api/v2/account-security/'.length);
  if(['bind-installation','unbind-installation','revoke-installation','reset-app-lock'].includes(installationAction)){
   if(publication.schemaVersion>=20&&config.adminOrigin)fail(403,'ADMIN_WEB_REQUIRED');
   if(requestUrl.search)fail(400,'INVALID_QUERY');if(req.method!=='POST')fail(405,'METHOD_NOT_ALLOWED');const body=await json(req);assertGate();send(res,200,executeInstallationCommand(db,req,publication,body,installationAction,now(),auditMeta));return;
  }
  if(req.method==='GET'&&path==='/api/v2/account-security/devices'){const params=requestUrl.searchParams;if([...params.keys()].some(k=>k!=='role')||params.getAll('role').length!==1||!roles.includes(params.get('role')))fail(400,'INVALID_QUERY');send(res,200,readSecurityDevices(db,ctx,params.get('role'),publication,now()));return}
  if(req.method==='POST'&&['/password','/reset-password','/revoke-device','/revoke-others'].some(s=>path==='/api/v2/account-security'+s)){if(requestUrl.search)fail(400,'INVALID_QUERY');const body=await json(req);assertGate();const result=executeSecurityCommand(db,req,publication,body,path.slice('/api/v2/account-security'.length),now(),()=>{const value=injectTransactionFailure;injectTransactionFailure=false;return value},auditMeta);await fault('response.held');send(res,200,result);return}fail(404,'NOT_FOUND');
 }
 if(path==='/api/v2/admin/catalogs'||path==='/api/v2/admin/sticker-uploads'){
  if(ctx.role!=='admin')fail(403,'FORBIDDEN');if(publication.schemaVersion<15)fail(426,'SCHEMA_UPGRADE_REQUIRED');if(requestUrl.search)fail(400,'INVALID_QUERY');
  if(path==='/api/v2/admin/catalogs'&&req.method==='GET'){send(res,200,readAdminCatalogs(db,ctx));return}
  if(path==='/api/v2/admin/catalogs'&&req.method==='PUT'){const body=await json(req,1048576);assertGate();const result=executeCatalogCommand(db,authenticate(db,req,publication,now()),body,now(),()=>{const value=injectTransactionFailure;injectTransactionFailure=false;return value});await fault('response.held');send(res,result.status,result);return}
  if(path==='/api/v2/admin/sticker-uploads'&&req.method==='POST'){const body=await json(req);assertGate();send(res,200,media.begin(authenticate(db,req,publication,now()),body,now(),'sticker'));return}fail(404,'NOT_FOUND');
 }
 if(path==='/api/v2/sticker-uploads'||path==='/api/v2/stickers'){
  if(publication.schemaVersion<17)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if(requestUrl.search)fail(400,'INVALID_QUERY');
  if(req.method!=='POST')fail(405,'METHOD_NOT_ALLOWED');
  const body=await json(req,8192),fresh=recheck(),at=now();
  if(path==='/api/v2/sticker-uploads'){send(res,200,media.begin(fresh,body,at,'member-sticker'));return}
  const result=addMemberSticker(db,fresh,body,at,()=>{const value=injectTransactionFailure;injectTransactionFailure=false;return value});
  await fault('response.held');send(res,result.status,result);return;
 }
 const monthlyItem=path.match(/^\/api\/v2\/monthly-memories\/(\d{4}-\d{2})$/);
 if(['/api/v2/monthly-memories','/api/v2/monthly-memories/sources','/api/v2/monthly-memories/review','/api/v2/monthly-memories/target'].includes(path)||monthlyItem){
  if(publication.schemaVersion<14)fail(426,'SCHEMA_UPGRADE_REQUIRED');const params=requestUrl.searchParams;
  if(req.method==='GET'&&['/api/v2/monthly-memories','/api/v2/monthly-memories/sources'].includes(path)){if([...params.keys()].some(k=>k!=='month'||params.getAll(k).length!==1))fail(400,'INVALID_QUERY');if(path.endsWith('/sources')){if(!params.has('month'))fail(400,'INVALID_QUERY');send(res,200,readMonthlySources(db,ctx,params.get('month'),now()));return}send(res,200,params.has('month')?readMonthlyMemory(db,ctx,params.get('month'),now()):listMonthlyMemories(db,ctx,now()));return}
  if(requestUrl.search)fail(400,'INVALID_QUERY');
  if(req.method==='POST'&&['/api/v2/monthly-memories/review','/api/v2/monthly-memories/target'].includes(path)){const body=await json(req,8192);assertGate();const fresh=authenticate(db,req,publication,now());send(res,200,path.endsWith('/review')?reviewMonthlyMemory(db,fresh,body,now()):monthlyTarget(db,fresh,body,now()));return}
  if(req.method==='PUT'&&monthlyItem){const body=await json(req,65536);const result=executeMonthlyCommand(db,recheck(),body,monthlyItem[1],now(),()=>{const v=injectTransactionFailure;injectTransactionFailure=false;return v});await fault('response.held');send(res,result.status,result);return}fail(404,'NOT_FOUND');
 }
 const albumComment=path.match(/^\/api\/v2\/album\/([^/]+)\/comments(?:\/([^/]+))?$/);
 if(albumComment){
  if(publication.schemaVersion<18)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if(requestUrl.search)fail(400,'INVALID_QUERY');
  let photoId,id;
  try{photoId=decodeURIComponent(albumComment[1]);id=albumComment[2]?decodeURIComponent(albumComment[2]):null}
  catch{fail(400,'INVALID_COMMENT')}
  if(!albumIdValid(photoId)||id!==null&&!albumCommentIdValid(id))fail(400,'INVALID_COMMENT');
  if(req.method==='GET'){sendReadableJson(req,res,readAlbumComments(db,ctx,photoId,id));return}
  if(id===null&&req.method==='POST'||id!==null&&['PATCH','DELETE'].includes(req.method)){
   const body=await json(req,8192);assertGate();
   const result=submitDraft(req.method==='DELETE'?null:'album-comments',body,(fresh,at)=>executeAlbumCommentCommand(db,fresh,body,req.method,photoId,id,at,()=>{const v=injectTransactionFailure;injectTransactionFailure=false;return v}));
   await fault('response.held');send(res,result.status,result);return;
  }
  fail(405,'METHOD_NOT_ALLOWED');
 }
 const albumItem=path.match(/^\/api\/v2\/album\/([^/]+)$/);
 if(path==='/api/v2/album'||albumItem){if(publication.schemaVersion<13)fail(426,'SCHEMA_UPGRADE_REQUIRED');let id;if(albumItem){try{id=decodeURIComponent(albumItem[1])}catch{fail(400,'INVALID_ALBUM')}if(!albumIdValid(id))fail(400,'INVALID_ALBUM');if(requestUrl.search)fail(400,'INVALID_QUERY')}if(req.method==='GET'){sendReadableJson(req,res,albumItem?readAlbumPhoto(db,ctx,id):readAlbum(db,ctx,requestUrl.searchParams));return}if(albumItem&&['PUT','PATCH','DELETE'].includes(req.method)){const body=await json(req,65536);assertGate();const result=submitDraft(req.method==='DELETE'?null:'album',body,(fresh,at)=>executeAlbumCommand(db,fresh,body,req.method,id,at,()=>{const v=injectTransactionFailure;injectTransactionFailure=false;return v}));await fault('response.held');send(res,result.status,result);return}fail(404,'NOT_FOUND');}
 const suggestionItem=path.match(/^\/api\/v2\/suggestions\/([^/]+)$/);
 if(path==='/api/v2/suggestions'||suggestionItem){if(publication.schemaVersion<12)fail(426,'SCHEMA_UPGRADE_REQUIRED');if(requestUrl.search)fail(400,'INVALID_QUERY');let id;if(suggestionItem){try{id=decodeURIComponent(suggestionItem[1])}catch{fail(400,'INVALID_SUGGESTION')}if(!suggestionIdValid(id))fail(400,'INVALID_SUGGESTION')}if(req.method==='GET'){send(res,200,suggestionItem?readSuggestion(db,ctx,id):readSuggestions(db,ctx));return}if(suggestionItem&&['PUT','PATCH'].includes(req.method)){const body=await json(req,1048576);assertGate();const result=submitDraft('suggestions',body,(fresh,at)=>executeSuggestionCommand(db,fresh,body,req.method,id,at,()=>{const v=injectTransactionFailure;injectTransactionFailure=false;return v}));await fault('response.held');send(res,result.status,result);return}fail(404,'NOT_FOUND');}
 const notificationTargetRoute=path.match(/^\/api\/v2\/notifications\/([^/]+)\/target$/);
 const notificationItemRoute=path.match(/^\/api\/v2\/notifications\/(?!read(?:-all)?$)([^/]+)$/);
 if(notificationItemRoute){
  if(publication.schemaVersion<22)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if(req.method!=='GET')fail(405,'METHOD_NOT_ALLOWED');
  if(requestUrl.search)fail(400,'INVALID_QUERY');
  let id;try{id=decodeURIComponent(notificationItemRoute[1])}catch{fail(400,'INVALID_NOTIFICATION')}
  if(!notificationId(id))fail(400,'INVALID_NOTIFICATION');
  send(res,200,readNotification(db,ctx,id));return;
 }
 if(['/api/v2/notifications','/api/v2/notifications/read','/api/v2/notifications/read-all','/api/v2/read-receipts'].includes(path)||notificationTargetRoute){
  if(publication.schemaVersion<11)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if(req.method==='GET'&&path==='/api/v2/notifications'){sendReadableJson(req,res,readNotifications(db,ctx,requestUrl.searchParams));return}
  if(requestUrl.search)fail(400,'INVALID_QUERY');
  if(req.method==='GET'&&notificationTargetRoute){let id;try{id=decodeURIComponent(notificationTargetRoute[1])}catch{fail(400,'INVALID_NOTIFICATION')}send(res,200,notificationTarget(db,ctx,id));return}
  if(req.method==='GET'&&path==='/api/v2/read-receipts'){send(res,200,readReceipts(db,ctx));return}
  if(req.method==='POST'&&path!=='/api/v2/notifications'&&!notificationTargetRoute){const body=await json(req,2097152);assertGate();const result=executeNotificationCommand(db,authenticate(db,req,publication,now()),body,path,now(),()=>{const v=injectTransactionFailure;injectTransactionFailure=false;return v});await fault('response.held');send(res,result.status,result);return}fail(404,'NOT_FOUND');
 }
 const commentList=path.match(/^\/api\/v2\/entries\/([A-Za-z0-9_-]{1,80})\/comments$/),commentItem=path.match(/^\/api\/v2\/entry-comments\/([^/]+)(\/history)?$/);
 if(commentList||commentItem){
  if(publication.schemaVersion<10)fail(426,'SCHEMA_UPGRADE_REQUIRED');if(requestUrl.search)fail(400,'INVALID_QUERY');let id;try{id=commentList?commentList[1]:decodeURIComponent(commentItem[1])}catch{fail(400,'INVALID_COMMENT')}if(!commentIdValid(id))fail(400,'INVALID_COMMENT');
  if(req.method==='GET'){sendReadableJson(req,res,commentList?readComments(db,ctx,id):commentItem[2]?readCommentHistory(db,ctx,id):readComment(db,ctx,id));return}
  if(commentList&&req.method==='POST'||commentItem&&!commentItem[2]&&['PUT','DELETE'].includes(req.method)){const body=await json(req,8192);assertGate();const result=submitDraft(req.method==='DELETE'?null:'comments',body,(fresh,at)=>executeCommentCommand(db,fresh,body,req.method,id,at,()=>{const v=injectTransactionFailure;injectTransactionFailure=false;return v}));await fault('response.held');send(res,result.status,result);return}fail(404,'NOT_FOUND');
 }
 if(['/api/v2/questions','/api/v2/questions/today','/api/v2/questions/assignments','/api/v2/question-answers','/api/v2/question-catalog','/api/v2/admin/question-answers'].includes(path)){
  if(publication.schemaVersion<9)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if(req.method==='GET'&&['/api/v2/questions','/api/v2/questions/today','/api/v2/question-catalog','/api/v2/admin/question-answers'].includes(path)){const surface=path.endsWith('/today')?'today':path==='/api/v2/question-catalog'?'catalog':path.includes('/admin/')?'admin':'day';sendReadableJson(req,res,readQuestions(db,ctx,now(),requestUrl.searchParams,surface));return}
  if((req.method==='POST'&&path.endsWith('/assignments'))||(req.method==='PUT'&&['/api/v2/question-answers','/api/v2/admin/question-answers','/api/v2/question-catalog'].includes(path))||(req.method==='PATCH'&&path==='/api/v2/question-catalog')||(req.method==='DELETE'&&path==='/api/v2/admin/question-answers')){if(requestUrl.search)fail(400,'INVALID_QUERY');const body=await json(req,131072);assertGate();const result=submitDraft(req.method==='PUT'&&path==='/api/v2/question-answers'?'questions':null,body,(fresh,at)=>executeQuestionCommand(db,fresh,body,req.method,path,at,()=>{const v=injectTransactionFailure;injectTransactionFailure=false;return v}));await fault('response.held');send(res,result.status,result);return}fail(404,'NOT_FOUND');
 }
 if(path==='/api/v2/daily-moods'){
  if(publication.schemaVersion<8)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if(req.method==='GET'){const params=requestUrl.searchParams;if([...params.keys()].some(k=>!['date','history'].includes(k))||params.getAll('date').length>1||params.getAll('history').length>1||params.has('history')&&params.get('history')!=='1')fail(400,'INVALID_QUERY');sendReadableJson(req,res,readDailyMoods(db,ctx,now(),params.get('date'),params.has('history')));return}
  if(['PUT','DELETE'].includes(req.method)){if(requestUrl.search)fail(400,'INVALID_QUERY');const body=await json(req,8192);assertGate();const result=submitDraft(req.method==='PUT'?'moods':null,body,(fresh,at)=>executeDailyMoodCommand(db,fresh,body,req.method,at,()=>{const v=injectTransactionFailure;injectTransactionFailure=false;return v}));await fault('response.held');send(res,result.status,result);return}fail(404,'NOT_FOUND');
 }
 const noteRoute=path.match(/^\/api\/v2\/small-notes\/([^/]+)$/);
 if(path==='/api/v2/small-notes'||noteRoute){
  if(publication.schemaVersion<7)fail(426,'SCHEMA_UPGRADE_REQUIRED');let id;if(noteRoute){try{id=decodeURIComponent(noteRoute[1])}catch{fail(400,'INVALID_NOTE_ID')}if(!noteIdValid(id))fail(400,'INVALID_NOTE_ID')}
  if(req.method==='GET'){const params=requestUrl.searchParams;if(!noteRoute&&params.getAll('cursor').length>1)fail(400,'INVALID_CURSOR');if(!noteRoute&&params.getAll('date').length>1)fail(400,'INVALID_DATE');sendReadableJson(req,res,noteRoute?readNote(db,ctx,id,now()):readNotes(db,ctx,now(),params.get('cursor'),params.get('date')));return}
  if(noteRoute&&['PUT','DELETE'].includes(req.method)){const body=await json(req,131072);assertGate();const result=submitDraft(req.method==='PUT'?'notes':null,body,(fresh,at)=>executeNoteCommand(db,fresh,body,req.method,id,at,()=>{const v=injectTransactionFailure;injectTransactionFailure=false;return v}));await fault('response.held');send(res,result.status,result);return}fail(404,'NOT_FOUND');
 }
 const wishRoute=path.match(/^\/api\/v2\/wishes\/([A-Za-z0-9_-]{1,80})$/);
 if(path==='/api/v2/wishes'||path==='/api/v2/wish-entries'||wishRoute){
  if(publication.schemaVersion<6)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if(req.method==='GET'){sendReadableJson(req,res,path==='/api/v2/wish-entries'?readWishEntries(db,ctx):wishRoute?readWish(db,wishRoute[1]):readWishes(db,now()));return}
  if(wishRoute&&['PUT','DELETE'].includes(req.method)){const body=await json(req);assertGate();const result=submitDraft(req.method==='PUT'?'wishes':null,body,(fresh,at)=>executeWishCommand(db,fresh,body,req.method,wishRoute[1],at,()=>{const v=injectTransactionFailure;injectTransactionFailure=false;return v}));await fault('response.held');send(res,result.status,result);return}
  fail(404,'NOT_FOUND');
 }
 const eventRoute=path.match(/^\/api\/v2\/events\/([A-Za-z0-9_-]{1,80})$/);
 if(path==='/api/v2/events'||eventRoute){
  if(publication.schemaVersion<5)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if(req.method==='GET'){sendReadableJson(req,res,eventRoute?readEvent(db,eventRoute[1],now()):readEvents(db,now()));return}
  if(eventRoute&&['PUT','DELETE'].includes(req.method)){const body=await json(req);assertGate();const result=submitDraft(req.method==='PUT'?'events':null,body,(fresh,at)=>executeEventCommand(db,fresh,body,req.method,eventRoute[1],at,()=>{const v=injectTransactionFailure;injectTransactionFailure=false;return v}));await fault('response.held');send(res,result.status,result);return}
  fail(404,'NOT_FOUND');
 }
 if(['/api/v2/couple','/api/v2/home','/api/v2/start','/api/v2/profiles/peng','/api/v2/profiles/ping'].includes(path)){
  if(publication.schemaVersion<4)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if(req.method==='GET'&&path==='/api/v2/couple'){sendReadableJson(req,res,readCouple(db,now()));return}
  if(req.method==='GET'&&path==='/api/v2/home'){sendReadableJson(req,res,readHome(db,now()));return}
  if(req.method==='PUT'&&(path==='/api/v2/start'||path.startsWith('/api/v2/profiles/'))){const body=await json(req);assertGate();const result=submitDraft(path.startsWith('/api/v2/profiles/')?'couple':null,body,(fresh,at)=>executeCoupleCommand(db,fresh,body,path,at,()=>{const v=injectTransactionFailure;injectTransactionFailure=false;return v}));await fault('response.held');send(res,200,result);return}
  fail(404,'NOT_FOUND');
 }
 if(path==='/api/v2/catalogs'&&req.method==='GET'){
  if(publication.schemaVersion<2)fail(426,'SCHEMA_UPGRADE_REQUIRED');
  if(requestUrl.search==='?media=1'){
   const bytes=JSON.stringify(readCatalogSnapshot(db,ctx));
   if(Buffer.byteLength(bytes)>catalogManifestLimit)fail(413,'CATALOG_MANIFEST_LIMIT');
   sendReadableJsonBytes(req,res,bytes);
  }else sendReadableJson(req,res,readCatalog(db));
  return;
 }
 if(path==='/api/v2/entries'&&req.method==='GET'){sendReadableJson(req,res,{entries:readEntries(db).map(e=>({...publicEntry(e),revision:db.prepare('SELECT revision FROM entity_versions WHERE entity_id=?').get(e.id).revision,orderRevision:e.orderRevision??0})).sort((a,b)=>b.date.localeCompare(a.date)||(b.time??'').localeCompare(a.time??'')||(a.legacyOrder??0)-(b.legacyOrder??0)||a.id.localeCompare(b.id))});return}
 const entryV2=path.match(/^\/api\/v2\/entries\/([A-Za-z0-9_-]{1,80})$/);
 if(/^\/api\/v2\/entries\/[A-Za-z0-9_-]{1,80}\/favorite$/.test(path)&&req.method==='PATCH'){const body=await json(req,8192);assertGate();const result=executeCommand(db,authenticate(db,req,publication,now()),body,'PATCH',path,now(),()=>{const value=injectTransactionFailure;injectTransactionFailure=false;return value},media.root);await fault('response.held');send(res,result.status,result);return}
 if(entryV2&&req.method==='PUT'){const body=await json(req,32768);assertGate();const result=submitDraft('diary',body,(fresh,at)=>executeCommand(db,fresh,body,'PUT',path,at,()=>{const value=injectTransactionFailure;injectTransactionFailure=false;return value},media.root));await fault('response.held');send(res,result.status,result);return}
 if(entryV2&&req.method==='GET'){const e=findActiveEntry(db,entryV2[1]);if(!e)fail(404,'NOT_FOUND');sendReadableJson(req,res,{...publicEntry(e),activityNotifications:activityNotifications(db,ctx,'entry',e.id),revision:db.prepare('SELECT revision FROM entity_versions WHERE entity_id=?').get(e.id).revision,orderRevision:e.orderRevision??0});return}
 const history=path.match(/^\/api\/v1\/entries\/([A-Za-z0-9_-]{1,80})\/history$/),restore=path.match(/^\/api\/v1\/entries\/([A-Za-z0-9_-]{1,80})\/restore$/),purge=path.match(/^\/api\/v1\/entries\/([A-Za-z0-9_-]{1,80})\/purge$/);
 if(path==='/api/v1/trash'&&req.method==='GET'){send(res,200,{entries:listTrash(db,ctx)});return}
 if(history&&req.method==='GET'){send(res,200,{history:readHistory(db,ctx,history[1])});return}
 if((restore||purge)&&req.method==='POST'){const body=await json(req,8192);const fresh=recheck();const result=executeCommand(db,fresh,body,'POST',path,now(),()=>{const v=injectTransactionFailure;injectTransactionFailure=false;return v},media.root);await fault('response.held');send(res,result.status,result);return}
 const upload=path.match(/^\/api\/v1\/uploads\/([A-Za-z0-9_-]{1,80})\/(content|complete)$/),asset=path.match(/^\/api\/v1\/media\/([A-Za-z0-9_-]{1,80})\/(original|preview|thumb)$/);
 if(path==='/api/v1/uploads'&&req.method==='POST'){const input=await json(req);send(res,200,media.begin(recheck(),input,now()));return}
 if(upload&&req.method==='PUT'&&upload[2]==='content'){send(res,200,await media.receive(ctx,upload[1],req,recheck));return}
 if(upload&&req.method==='POST'&&upload[2]==='complete'){const input=await json(req);send(res,200,await media.complete(recheck(),upload[1],input,recheck));return}
 if(asset&&req.method==='GET'){const result=openMedia(db,ctx,media.root,asset[1],asset[2],req.headers);res.writeHead(result.status,result.headers);res.end(result.bytes);return}
 if(req.method==='POST'&&path==='/api/v1/logout'){
  db.transaction(()=>{const at=now();db.prepare('UPDATE device_sessions SET revoked_at=? WHERE session_id=?').run(at,ctx.sessionId);
   if(auditMeta)recordBusinessEvent(db,ctx,{eventType:'APP_SESSION_REVOKED',owner:ctx.role,targetType:'session',targetId:ctx.sessionId},at)})();
  send(res,200,{revoked:true});return;
 }
 const device=path.match(/^\/api\/v1\/devices\/([A-Za-z0-9_-]{1,80})\/revoke$/);
 if(device&&req.method==='POST'){const d=db.prepare('SELECT * FROM devices WHERE device_id=?').get(device[1]);if(!d)fail(404,'NOT_FOUND');authorize(ctx,d.role);db.transaction(()=>{const at=now();db.prepare("UPDATE devices SET status='revoked' WHERE device_id=?").run(d.device_id);const revokedSessionCount=db.prepare('UPDATE device_sessions SET revoked_at=? WHERE device_id=?').run(at,d.device_id).changes;if(auditMeta)recordBusinessEvent(db,ctx,{eventType:'APP_DEVICE_REVOKED',owner:d.role,deviceId:d.device_id,targetType:'device',targetId:d.device_id,after:{state:'revoked',revokedSessionCount}},at)})();send(res,200,{revoked:true});return}
 const op=path.match(/^\/api\/v1\/operations\/([A-Za-z0-9_-]{1,80})$/);if(op&&req.method==='GET'){const r=db.prepare('SELECT status_code,result_json FROM operation_receipts WHERE role=? AND device_id=? AND dataset_epoch=? AND operation_id=?').get(ctx.role,ctx.deviceId,ctx.datasetEpoch,op[1]);if(!r)fail(404,'NOT_FOUND');send(res,200,{status:r.status_code,result:JSON.parse(r.result_json)});return}
 if(path==='/api/v1/entries'&&req.method==='GET'){send(res,200,{entries:readEntries(db).map(e=>({...publicEntry(e),revision:db.prepare('SELECT revision FROM entity_versions WHERE entity_id=?').get(e.id).revision}))});return}
 const entry=path.match(/^\/api\/v1\/entries\/([A-Za-z0-9_-]{1,80})$/);if(entry){
  if(req.method==='GET'){const e=findActiveEntry(db,entry[1]);if(!e)fail(404,'NOT_FOUND');send(res,200,{...publicEntry(e),activityNotifications:activityNotifications(db,ctx,'entry',e.id),revision:db.prepare('SELECT revision FROM entity_versions WHERE entity_id=?').get(e.id).revision});return}
  if(['PUT','DELETE'].includes(req.method)){const body=await json(req,1210000);const fresh=recheck();const receipt=executeCommand(db,fresh,body,req.method,path,now(),()=>{const value=injectTransactionFailure;injectTransactionFailure=false;return value});await fault('response.held');send(res,receipt.status,receipt);return}
 }fail(404,'NOT_FOUND');
}catch(e){if(!res.headersSent)send(res,e.status??503,{code:e.code??'INTERNAL_FAILURE'});else res.destroy()}finally{inFlight--}});
server.headersTimeout=5000;server.requestTimeout=config.requestTimeoutMs;server.listen(config.apiPort,config.apiHost,()=>process.send?.({event:'ready',baseUrl:'http://127.0.0.1:'+server.address().port,healthy:!!db,closed:!db||!!startup?.closed,uid:process.getuid()}));
if(coordinated)process.on('message',async m=>{if(config.testMode&&!['drain','closeHandles'].includes(m.command))return;try{let value;if(m.command==='drain'){draining=true;server.closeAllConnections();const deadline=Date.now()+4800;while(inFlight&&Date.now()<deadline)await new Promise(r=>setTimeout(r,10));if(inFlight)throw Error('DRAIN_TIMEOUT');value={inFlight:0,sqliteHandles:db?1:0,activeReceivers:0,activeDownloads:0,activeWorkers:0}}
 else if(m.command==='closeHandles'){if(!draining||inFlight)throw Error('NOT_DRAINED');db?.close();db=null;value={closedHandles:0,inFlight:0}}else throw Error('UNKNOWN_CONTROL');process.send({id:m.id,ok:true,value})}catch(e){process.send({id:m.id,ok:false,code:e.message})}});
if(config.testMode)process.on('message',m=>{if(coordinated&&['drain','closeHandles'].includes(m.command))return;try{let value;
 if(m.command==='pause'&&['media.temp-synced','media.published','media.db-committed','response.held','login.verified'].includes(m.name)){if(paused.has(m.name))fail(400,'ALREADY_PAUSED');let release;const wait=new Promise(resolve=>{release=resolve});paused.set(m.name,{wait,release})}
 else if(m.command==='release'){const p=paused.get(m.name);if(!p)fail(400,'NOT_PAUSED');paused.delete(m.name);p.release()}
 else if(m.command==='mediaInspect'&&idValid(m.assetId)){const a=db.prepare('SELECT * FROM media_assets WHERE asset_id=?').get(m.assetId);if(!a)fail(404,'NOT_FOUND');value={state:a.state,sha256:a.sha256,bytes:a.bytes,actualSha256:fileIdentity(media.root+'/'+a.relative_key).sha256,originalFiles:fs.readdirSync(media.root+'/originals/'+a.asset_id).length}}
 else if(m.command==='reconcileReport')value=reconcileReport;
 else if(m.command==='historyInspect'&&idValid(m.entryId)){const assets=db.prepare('SELECT DISTINCT a.asset_id,a.relative_key,a.sha256 FROM media_assets a WHERE a.asset_id IN (SELECT asset_id FROM media_links WHERE owner_id=? UNION SELECT hm.asset_id FROM history_media hm JOIN entity_history h ON h.history_id=hm.history_id WHERE h.entity_id=?)').all(m.entryId,m.entryId);value={history:db.prepare('SELECT count(*) n FROM entity_history WHERE entity_id=?').get(m.entryId).n,historyMedia:db.prepare('SELECT count(*) n FROM history_media hm JOIN entity_history h ON h.history_id=hm.history_id WHERE h.entity_id=?').get(m.entryId).n,assets:assets.map(a=>({assetId:a.asset_id,expected:a.sha256,actual:fileIdentity(media.root+'/'+a.relative_key).sha256})),physicalCleanup:false,retention:false,foreignKeys:db.pragma('foreign_key_check')}}
 else if(m.command==='failTransaction')injectTransactionFailure=true;else if(m.command==='advanceClock')nowOffset+=m.ms;
 else if(m.command==='inspect'&&idValid(m.entryId)){const id=m.entryId;value={revision:db.prepare('SELECT revision FROM entity_versions WHERE entity_id=?').get(id)?.revision??null,receipts:db.prepare('SELECT count(*) n FROM operation_receipts WHERE entity_id=?').get(id).n,notifications:db.prepare('SELECT count(*) n FROM notifications WHERE entity_id=?').get(id).n,changes:db.prepare('SELECT count(*) n FROM change_log WHERE entity_id=?').get(id).n,history:db.prepare('SELECT count(*) n FROM entity_history WHERE entity_id=?').get(id).n}}else fail(400,'UNKNOWN_CONTROL');process.send({id:m.id,ok:true,value})}catch{process.send({id:m.id,ok:false,code:'CONTROL_REJECTED'})}});
const stop=()=>{draining=true;server.closeAllConnections();server.close(()=>{db?.close();db=null;process.exit(0)})};process.on('SIGTERM',stop);process.on('disconnect',stop);
