import crypto from 'node:crypto';
import {fail,idValid} from '../auth/authorize.mjs';
import {requestHash} from '../commands/canonical.mjs';
import {privateDraftKey,privateDraftRevision,writePrivateDraftRevision} from './private-drafts.mjs';

const entityTypes={
  diary:'entry',notes:'small_note',questions:'question_answer',comments:'entry_comment',
  'album-comments':'album_comment',wishes:'wish',suggestions:'suggestion',couple:'profile',
  events:'event',moods:'daily_mood',album:'album-photo',
};
const createKinds=new Set(['diary','notes','comments','album-comments','wishes','suggestions','events','album']);
const formalEvents=['PUT','POST','PATCH'];
const receiptKey=(ctx,id)=>[ctx.role,ctx.deviceId,ctx.datasetEpoch,id];
const receipt=(db,ctx,id)=>db.prepare(`SELECT * FROM operation_receipts
  WHERE role=? AND device_id=? AND dataset_epoch=? AND operation_id=?`).get(...receiptKey(ctx,id));

function receiptTarget(db,ctx,kind,row){
  if(row.entity_type!==entityTypes[kind]||row.status_code<200||row.status_code>=300)return null;
  if(kind==='questions'){
    return db.prepare('SELECT assignment_id FROM question_answers WHERE id=? AND answer_index=?')
      .get(row.entity_id,ctx.role==='peng'?0:1)?.assignment_id??null;
  }
  if(kind==='moods'){
    const mood=db.prepare("SELECT json_extract(payload_json,'$.date') AS date,role FROM daily_moods WHERE id=?").get(row.entity_id);
    return mood?.role===ctx.role?mood.date+'_'+mood.role:null;
  }
  if(kind==='couple'&&row.entity_id!==ctx.role)return null;
  return row.entity_id;
}
const target=(kind,draftId,value)=>value??(kind==='diary'?draftId:null);

export function verifyPrivateDraftCompletion(db,ctx,key,input){
  const [,kind,draftId]=key;
  const parent=privateDraftRevision(db,key,input.parentMutationId);
  const row=receipt(db,ctx,input.operationId);
  const requiredTarget=target(kind,draftId,input.targetId);
  if(!row||!requiredTarget||requiredTarget!==receiptTarget(db,ctx,kind,row)||
     parent&&(parent.state!=='active'||target(kind,draftId,parent.target_id)!==requiredTarget))return null;
  // A delete or restore receipt is not proof of a user's completed save.
  const event=db.prepare(`SELECT event_type FROM change_log
    WHERE entity_type=? AND entity_id=? AND operation_id=? AND revision=? AND at=?`)
    .get(row.entity_type,row.entity_id,row.operation_id,row.committed_revision,row.committed_at);
  if(!formalEvents.includes(event?.event_type))return null;
  const used=db.prepare(`SELECT draft_id,parent_mutation_id FROM private_draft_revisions
    WHERE owner_role=? AND source_id=? AND operation_id=? AND state='complete'`)
    .get(ctx.role,ctx.deviceId,input.operationId);
  if(used&&(used.draft_id!==draftId||used.parent_mutation_id!==input.parentMutationId))return null;
  return {
    status:row.status_code,result:JSON.parse(row.result_json),businessHash:null,
    entityType:row.entity_type,entityId:row.entity_id,revision:row.committed_revision,
    create:createKinds.has(kind)&&row.committed_revision===1,
  };
}

// The draft transaction is the outer transaction. Existing commands retain
// their own savepoint, authorization, concurrency checks and original receipt.
export function submitPrivateDraft(db,ctx,kind,draftId,mutationId,method,route,input,now,execute){
  const key=privateDraftKey(ctx,kind,draftId);
  if(!idValid(mutationId)||!idValid(input?.operationId))fail(400,'INVALID_DRAFT_SUBMISSION');
  if(input.deviceId!==ctx.deviceId)fail(403,'DEVICE_MISMATCH');
  if(input.datasetEpoch!==ctx.datasetEpoch)fail(409,'DATASET_CHANGED');
  const {deviceId,operationId,...command}=input;
  const businessHash=requestHash(method,route,command);
  return db.transaction(()=>{
    const draft=privateDraftRevision(db,key,mutationId);
    if(!draft||draft.state!=='active')fail(409,'DRAFT_REVISION_REQUIRED');
    const prior=receipt(db,ctx,operationId),digest=requestHash(method,route,input);
    if(prior&&prior.request_hash!==digest)fail(409,'IDEMPOTENCY_MISMATCH');
    const completions=db.prepare(`SELECT parent_mutation_id,operation_id,source_id,submission_json
      FROM private_draft_revisions WHERE owner_role=? AND kind=? AND draft_id=? AND state='complete'`)
      .all(...key).map(r=>({...r,...JSON.parse(r.submission_json)}));
    const done=completions.find(r=>r.parent_mutation_id===mutationId);
    if(done){
      if(prior&&done.operation_id===operationId&&done.source_id===deviceId)
        return {status:prior.status_code,result:JSON.parse(prior.result_json),replayed:true};
      if(done.businessHash!==businessHash)fail(409,'DRAFT_ALREADY_SUBMITTED');
      if(!prior)db.prepare('INSERT INTO operation_receipts VALUES (?,?,?,?,?,?,?,?,?,?,?)').run(
        ...receiptKey(ctx,operationId),digest,done.status,JSON.stringify(done.result),done.entityType,
        done.entityId,done.revision,now,
      );
      return {status:done.status,result:done.result,replayed:true};
    }
    if(createKinds.has(kind)&&input.expectedRevision===null&&completions.some(r=>r.create))fail(409,'DRAFT_ALREADY_SUBMITTED');
    const result=execute(input);
    const saved=receipt(db,ctx,operationId);
    const requiredTarget=target(kind,draftId,draft.target_id);
    if(!saved||!requiredTarget||receiptTarget(db,ctx,kind,saved)!==requiredTarget)fail(409,'DRAFT_SUBMISSION_TARGET_MISMATCH');
    writePrivateDraftRevision(db,ctx,key,{
      mutationId:crypto.randomUUID(),parentMutationId:mutationId,editedAt:draft.edited_at,targetId:draft.target_id,
      state:'complete',content:null,attachments:[],operationId,
    },now,{
      status:result.status,result:result.result,businessHash,
      entityType:saved.entity_type,entityId:saved.entity_id,revision:saved.committed_revision,
      create:createKinds.has(kind)&&input.expectedRevision===null,
    });
    return result;
  }).immediate();
}
