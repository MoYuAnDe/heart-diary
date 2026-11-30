import {createHmac, randomBytes, randomUUID, timingSafeEqual} from 'node:crypto';
import {fail, idValid} from '../auth/authorize.mjs';
import {requestHash} from '../commands/canonical.mjs';
import {executeCommand} from '../commands/execute.mjs';
import {findActiveEntry} from '../entries/queries.mjs';
import {photoProjectionMatches} from '../entries/photo-projection.mjs';
import {decodeSnapshot} from '../history/snapshot.mjs';
import {fileIdentity} from '../media/publish.mjs';
import {recordAdminEvent} from './audit.mjs';
import {readAdminRecord, readAdminVersion} from './history.mjs';

const previewPath = '/api/admin/v1/restores/preview';
const commitPath = '/api/admin/v1/restores/commit';
const proofLifetime = 5 * 60 * 1000;
const proofKey = randomBytes(32);
const restoreDevice = 'admin-web-restore';
const sign = (payload,admin) => createHmac('sha256',proofKey)
  .update(JSON.stringify([admin.sessionId,admin.adminId,admin.datasetEpoch,admin.authGeneration])).update('\0').update(payload).digest();
const isRecord = value => value !== null && typeof value === 'object' && Object.getPrototypeOf(value) === Object.prototype;
const keysAre = (value,keys) => isRecord(value) && Object.keys(value).length === keys.length && keys.every(key=>Object.hasOwn(value,key));

function parsePreview(input) {
  const version=input?.mode==='version';
  if(!keysAre(input,version?['entryId','mode','versionId']:['entryId','mode'])||!idValid(input.entryId)||
    (version?!idValid(input.versionId)||input.versionId==='current':input.mode!=='trash'))fail(400,'INVALID_RESTORE');
  return input;
}

function parseCommit(input) {
  if(!keysAre(input,['operationId','proof','confirm','reason'])||!idValid(input.operationId)||input.confirm!==true||
    typeof input.proof!=='string'||!/^[A-Za-z0-9_-]{1,2048}\.[A-Za-z0-9_-]{43}$/.test(input.proof)||
    typeof input.reason!=='string'||input.reason.length>500||!input.reason.trim()||/[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f]/u.test(input.reason))fail(400,'INVALID_RESTORE');
  return {...input,reason:input.reason.trim()};
}

function createProof(admin,target,operationId,expiresAt) {
  const data={operationId,expiresAt,entryId:target.record.id,owner:target.record.owner,revision:target.record.revision,
    mode:target.mode,versionId:target.versionId};
  const payload=Buffer.from(JSON.stringify(data)).toString('base64url');
  return `${payload}.${sign(payload,admin).toString('base64url')}`;
}

function verifyProof(admin,input,now) {
  const [payload,signature]=input.proof.split('.'),signatureBytes=Buffer.from(signature,'base64url');
  if(signatureBytes.length!==32||signatureBytes.toString('base64url')!==signature||!timingSafeEqual(signatureBytes,sign(payload,admin)))fail(409,'RESTORE_PREVIEW_INVALID');
  const data=JSON.parse(Buffer.from(payload,'base64url').toString('utf8'));
  if(data.operationId!==input.operationId)fail(409,'RESTORE_PREVIEW_INVALID');
  if(data.expiresAt<=now)fail(409,'RESTORE_PREVIEW_EXPIRED');
  return data;
}

function resolveTarget(db,{entryId,mode,versionId,revision,owner}) {
  const record=readAdminRecord(db,'entry',entryId);
  if(record.state==='purged')fail(409,'ENTRY_PURGED');
  if(!record.owner)fail(409,'AUTHOR_REVIEW_REQUIRED');
  if(revision!==undefined&&(record.revision!==revision||record.owner!==owner))fail(409,'REVISION_CONFLICT');
  if(mode==='trash'&&record.state!=='deleted')fail(409,'ENTRY_NOT_DELETED');
  if(mode==='version'&&record.state!=='active')fail(409,'ENTRY_DELETED');
  const history=db.prepare(`SELECT history_id,snapshot_json FROM entity_history WHERE couple_id='couple-lab' AND entity_type='entry'
    AND entity_id=? AND ${mode==='trash'?'to_revision=?':'history_id=?'}`).get(entryId,mode==='trash'?record.revision:versionId);
  if(!history||versionId!==undefined&&versionId!==history.history_id)fail(409,'HISTORY_PARENT_CONFLICT');
  const snapshot=decodeSnapshot(history.snapshot_json);
  if(snapshot.deleted||snapshot.entry.id!==entryId||snapshot.entry.owner_role!==record.owner||!photoProjectionMatches(snapshot.entry,snapshot.links))fail(409,'HISTORY_RELATION_CONFLICT');
  const active=findActiveEntry(db,entryId);
  if(active?.apiVersion===2&&snapshot.entry.apiVersion!==2)fail(409,'HISTORY_FORMAT_CONFLICT');
  if(snapshot.entry.apiVersion===2&&!db.prepare('SELECT order_revision FROM entry_orders WHERE entry_id=?').get(entryId))fail(409,'HISTORY_RELATION_CONFLICT');
  return {record,mode,versionId:history.history_id,snapshot};
}

function restoreMedia(db,target) {
  const assetIds=new Set(target.snapshot.links.map(link=>link.asset_id));
  const stickerId=target.snapshot.entry.stickerId;
  if(stickerId) {
    const sticker=db.prepare("SELECT asset_id FROM stickers WHERE id=? AND state='ready'").get(stickerId);
    if(!sticker)fail(409,'HISTORY_MEDIA_NOT_READY');
    assetIds.add(sticker.asset_id);
  }
  const lookup=db.prepare("SELECT asset_id,relative_key,sha256,bytes FROM media_assets WHERE asset_id=? AND state='verified' AND source_verified=1 AND source_sha256=sha256");
  return [...assetIds].map(assetId=>{
    const asset=lookup.get(assetId);
    if(!asset)fail(409,'HISTORY_MEDIA_NOT_READY');
    return asset;
  });
}

function verifyOriginals(mediaRoot,assets) {
  for(const asset of assets) {
    let actual;
    try{actual=fileIdentity(`${mediaRoot}/${asset.relative_key}`);}catch(error){
      if(error.code==='ENOENT')fail(409,'HISTORY_MEDIA_NOT_READY');
      throw error;
    }
    if(actual.sha256!==asset.sha256||actual.bytes!==asset.bytes)fail(503,'MEDIA_INTEGRITY_FAILURE');
  }
}

function writeEvent(context,admin,event,at) {
  recordAdminEvent(context.db,context.publication,context.meta,{actor:admin.adminId,targetType:'entry',...event},at);
}

function preview(context,admin,input,at) {
  const {db,mediaRoot}=context,target=resolveTarget(db,input),{record,mode,versionId}=target;
  verifyOriginals(mediaRoot,restoreMedia(db,target));
  const operationId=randomUUID(),expiresAt=at+proofLifetime,proof=createProof(admin,target,operationId,expiresAt);
  const after=readAdminVersion(db,record,versionId);
  const before=mode==='trash'?{...after,deleted:true}:readAdminVersion(db,record,'current');
  writeEvent(context,admin,{eventType:'restore.preview',owner:record.owner,targetId:record.id,versionId,operationId,result:'success',
    before:{state:record.state,revision:record.revision},after:{state:'active',versionId,revision:record.revision+1}},at);
  return {operationId,proof,expiresAt,entryId:record.id,owner:record.owner,mode,versionId,before,after};
}

function commit(context,admin,input,at,audit) {
  const {db,mediaRoot}=context;
  const digest=requestHash('POST',commitPath,{...input,sessionId:admin.sessionId,adminId:admin.adminId,authGeneration:admin.authGeneration});
  return db.transaction(()=>{
    const prior=db.prepare('SELECT request_hash,result_json FROM admin_restore_receipts WHERE dataset_epoch=? AND operation_id=?').get(admin.datasetEpoch,input.operationId);
    if(prior) {
      if(prior.request_hash!==digest)fail(409,'IDEMPOTENCY_MISMATCH');
      return {...JSON.parse(prior.result_json),replayed:true};
    }
    const proof=verifyProof(admin,input,at);
    Object.assign(audit,{targetId:proof.entryId,owner:proof.owner,versionId:proof.versionId});
    const target=resolveTarget(db,proof),{record,versionId}=target;
    // The existing command verifies entry links again. Sticker assets are not entry links.
    const linkedAssetIds=new Set(target.snapshot.links.map(link=>link.asset_id));
    verifyOriginals(mediaRoot,restoreMedia(db,target).filter(asset=>!linkedAssetIds.has(asset.asset_id)));
    const envelope={operationId:input.operationId,deviceId:restoreDevice,datasetEpoch:admin.datasetEpoch,
      expectedRevision:record.revision,payload:{entryId:record.id,historyId:versionId}};
    const result=executeCommand(db,{...admin,deviceId:restoreDevice},envelope,'POST',`/api/v1/entries/${record.id}/restore`,at,
      context.injectTransactionFailure??(()=>false),mediaRoot).result;
    const response={entryId:result.id,owner:record.owner,revision:result.revision,restoredFrom:result.restoredFrom,replayed:false};
    db.prepare('INSERT INTO admin_restore_receipts VALUES (?,?,?,?,?)').run(admin.datasetEpoch,input.operationId,digest,JSON.stringify(response),at);
    writeEvent(context,admin,{...audit,eventType:'admin_entry_restored',result:'success',before:{state:record.state,revision:record.revision},
      after:{state:'active',revision:result.revision,restoredFrom:result.restoredFrom}},at);
    return response;
  }).immediate();
}

export async function serveAdminRestore(context,admin) {
  const {url,req,res,send}=context;
  if(![previewPath,commitPath].includes(url.pathname))return false;
  if(admin?.role!=='admin'||!admin.adminId||!admin.sessionId)fail(403,'FORBIDDEN');
  if(req.method!=='POST')fail(405,'METHOD_NOT_ALLOWED');
  if(url.search)fail(400,'INVALID_QUERY');
  const isPreview=url.pathname===previewPath;
  const raw=await context.json(req,8192);
  context.assertGate();
  const fresh=context.reauthorize(),at=context.now();
  if(fresh?.role!=='admin'||fresh.adminId!==admin.adminId||fresh.sessionId!==admin.sessionId)fail(403,'FORBIDDEN');
  const audit={eventType:isPreview?'restore.preview':'restore.commit',operationId:idValid(raw?.operationId)?raw.operationId:undefined,
    targetId:isPreview&&idValid(raw?.entryId)?raw.entryId:undefined};
  let result;
  try {
    if(isPreview)result=preview(context,fresh,parsePreview(raw),at);
    else {
      const input=parseCommit(raw);
      audit.reason=input.reason;
      result=commit(context,fresh,input,at,audit);
    }
  }catch(error){
    writeEvent(context,fresh,{...audit,result:'failure',reasonCode:error.status?error.code:'RESTORE_FAILED'},at);
    throw error;
  }
  send(res,200,result);
  return true;
}
