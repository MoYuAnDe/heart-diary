import crypto from 'node:crypto';
import {fail,idValid} from '../auth/authorize.mjs';
import {requestHash} from '../commands/canonical.mjs';

export const privateDraftKinds=['diary','notes','questions','comments','album-comments','wishes','suggestions','couple','events','moods','album'];
export const privateDraftFileLimit=32*1024*1024;
export const privateDraftBodyLimit=1_220_000;
const pageLimit=32,pageBytes=780*1024;
const object=v=>v!==null&&typeof v==='object'&&!Array.isArray(v);
const targetValid=v=>typeof v==='string'&&/^[A-Za-z0-9_:.@-]{1,160}$/.test(v);
const shaValid=v=>typeof v==='string'&&/^[a-f0-9]{64}$/.test(v);
const sha256=b=>crypto.createHash('sha256').update(b).digest('hex');
const timeValid=v=>Number.isSafeInteger(v)&&v>=0;
const order=(a,b)=>a===b?0:a>b?1:-1;
const validStates=['active','complete','deleted'];

// The existing authenticated credential primary keys are the two permanent
// account IDs. Display names and installation bindings can both change.
export function privateDraftOwner(ctx){
  if(!['peng','ping'].includes(ctx.role))fail(403,'FORBIDDEN');
  return ctx.role;
}
export function privateDraftKey(ctx,kind,draftId){
  const owner=privateDraftOwner(ctx);
  if(!privateDraftKinds.includes(kind)||!idValid(draftId))fail(400,'INVALID_DRAFT_ID');
  return [owner,kind,draftId];
}
function validMutation(input){
  const required=['mutationId','parentMutationId','editedAt','targetId','state','content','attachments'];
  return object(input)&&required.every(k=>Object.hasOwn(input,k))&&
    Object.keys(input).every(k=>required.includes(k)||k==='operationId')&&
    idValid(input.mutationId)&&(input.parentMutationId===null||idValid(input.parentMutationId))&&
    input.parentMutationId!==input.mutationId&&(input.editedAt===null||timeValid(input.editedAt))&&
    (input.targetId===null||targetValid(input.targetId))&&validStates.includes(input.state)&&
    (input.state==='complete'?idValid(input.operationId):!Object.hasOwn(input,'operationId'))&&
    Array.isArray(input.attachments)&&input.attachments.length<=64&&input.attachments.every(shaValid)&&
    (input.state==='active'?object(input.content):input.content===null&&!input.attachments.length);
}
export function privateDraftRevision(db,key,mutationId){
  return db.prepare(`SELECT state,target_id,edited_at,request_hash FROM private_draft_revisions
    WHERE owner_role=? AND kind=? AND draft_id=? AND mutation_id=?`).get(...key,mutationId);
}
function checkOwner(db,key){
  const head=db.prepare('SELECT owner_role FROM private_draft_heads WHERE kind=? AND draft_id=?').get(...key.slice(1));
  if(head&&head.owner_role!==key[0])fail(404,'NOT_FOUND');
}
const headJoin=`SELECT r.*,h.seq AS head_seq FROM private_draft_heads h
  JOIN private_draft_revisions r USING(owner_role,kind,draft_id,mutation_id)`;
function head(db,key){
  return db.prepare(headJoin+' WHERE h.owner_role=? AND h.kind=? AND h.draft_id=?').get(...key);
}
const revisions=(db,key)=>db.prepare(`SELECT mutation_id,parent_mutation_id,source_id,edited_at,state
  FROM private_draft_revisions WHERE owner_role=? AND kind=? AND draft_id=?`).all(...key);
function rowView(row){
  return {
    kind:row.kind,draftId:row.draft_id,sourceId:row.source_id,seq:row.head_seq??row.seq,
    mutationId:row.mutation_id,parentMutationId:row.parent_mutation_id,editedAt:row.edited_at,
    targetId:row.target_id,state:row.state,content:JSON.parse(row.content_json),
    attachments:JSON.parse(row.attachments_json),...(row.operation_id?{operationId:row.operation_id}:{}),
  };
}
function page(rows,after,now){
  const result=[];
  let size=0,more=false;
  for(const row of rows){
    const view=rowView(row),bytes=Buffer.byteLength(JSON.stringify(view));
    if(result.length===pageLimit||size+bytes>pageBytes&&result.length){more=true;break}
    result.push(view);
    size+=bytes;
  }
  return {rows:result,cursor:result.at(-1)?.seq??after,more,serverTime:now};
}
export function readPrivateDrafts(db,ctx,after,now){
  const owner=privateDraftOwner(ctx);
  if(!timeValid(after))fail(400,'INVALID_CURSOR');
  return page(db.prepare(headJoin+' WHERE h.owner_role=? AND h.seq>? ORDER BY h.seq LIMIT ?').iterate(owner,after,pageLimit+1),after,now);
}
export function readPrivateDraftHistory(db,ctx,kind,draftId,after,now){
  const key=privateDraftKey(ctx,kind,draftId);
  if(!head(db,key))fail(404,'NOT_FOUND');
  if(!timeValid(after))fail(400,'INVALID_CURSOR');
  return page(db.prepare(`SELECT * FROM private_draft_revisions
    WHERE owner_role=? AND kind=? AND draft_id=? AND seq>? ORDER BY seq LIMIT ?`).iterate(...key,after,pageLimit+1),after,now);
}

function compare(a,b){
  return order(a.sortTime??-1,b.sortTime??-1)||order(a.source_id,b.source_id)||order(a.mutation_id,b.mutation_id);
}
function selectWinner(rows){
  const byId=new Map(rows.map(r=>[r.mutation_id,r]));
  const parents=new Set(rows.map(r=>r.parent_mutation_id));
  const terminals=rows.filter(r=>r.state!=='active');
  const lineage=row=>{
    const ancestors=new Set();
    let sortTime=row.edited_at,current=row;
    while(current?.parent_mutation_id){
      const parent=current.parent_mutation_id;
      if(ancestors.has(parent))fail(409,'DRAFT_ANCESTRY_CYCLE');
      ancestors.add(parent);
      current=byId.get(parent);
      // Proven descent preserves the base edit's position when a child has
      // an untrusted clock or its calibrated time moves backwards.
      if(current?.edited_at!=null)sortTime=Math.max(sortTime??0,current.edited_at);
    }
    return {...row,ancestors,sortTime};
  };
  const barriers=terminals.map(r=>{
    const terminal=lineage(r);
    const base=r.parent_mutation_id&&byId.get(r.parent_mutation_id);
    return {terminal,base:base?lineage(base):terminal};
  });
  const eligible=row=>barriers.every(({terminal,base})=>{
    if(terminal.ancestors.has(row.mutation_id))return false;
    if(row.ancestors.has(terminal.mutation_id))return true;
    if(terminal.state==='deleted')return false;
    if(row.ancestors.has(terminal.parent_mutation_id))return true;
    // Unrelated edits need positive timing evidence to reopen a completed
    // draft. Ambiguous late arrivals remain available through history.
    return row.sortTime!==null&&base.sortTime!==null&&row.sortTime>base.sortTime;
  });
  const active=rows.filter(r=>r.state==='active'&&!parents.has(r.mutation_id)).map(lineage).filter(eligible);
  const supersededTerminals=new Set(barriers.flatMap(({terminal})=>[...terminal.ancestors]));
  return (active.length?active:barriers.map(b=>b.terminal).filter(r=>!supersededTerminals.has(r.mutation_id))).sort(compare).at(-1);
}

export function writePrivateDraftRevision(db,ctx,key,input,now,submission=null){
  checkOwner(db,key);
  const digest=requestHash('PUT','/api/v2/private-drafts/'+key.slice(1).join('/'),input);
  const prior=privateDraftRevision(db,key,input.mutationId);
  if(prior){
    if(prior.request_hash!==digest)fail(409,'IDEMPOTENCY_MISMATCH');
    return rowView(head(db,key));
  }
  const all=revisions(db,key);
  const byId=new Map(all.map(r=>[r.mutation_id,r]));
  for(let parent=input.parentMutationId;parent;parent=byId.get(parent)?.parent_mutation_id){
    if(parent===input.mutationId)fail(409,'DRAFT_ANCESTRY_CYCLE');
  }
  const files=db.prepare('SELECT 1 FROM private_draft_files WHERE owner_role=? AND sha256=?');
  if(input.attachments.some(sha=>!files.get(key[0],sha)))fail(409,'DRAFT_ATTACHMENT_MISSING');
  const previous=head(db,key);
  const seq=db.prepare('SELECT COALESCE(max(seq),0)+1 AS seq FROM private_draft_revisions WHERE owner_role=?').get(key[0]).seq;
  // Clients supply server-calibrated epoch milliseconds, or null. Gross
  // future values cannot gain priority from the request's arrival time.
  const editedAt=input.editedAt>=946684800000&&input.editedAt<=now+300000?input.editedAt:null;
  const record={
    owner_role:key[0],kind:key[1],draft_id:key[2],mutation_id:input.mutationId,parent_mutation_id:input.parentMutationId,
    source_id:ctx.deviceId,edited_at:editedAt,target_id:input.targetId,state:input.state,
    content_json:input.content===null?null:JSON.stringify(input.content),attachments_json:JSON.stringify(input.attachments),
    request_hash:digest,seq,operation_id:input.operationId??null,submission_json:submission?JSON.stringify(submission):null,
  };
  const winner=selectWinner([...all,record]);
  if(!winner)fail(409,'DRAFT_ANCESTRY_CYCLE');
  const columns=Object.keys(record);
  db.prepare(`INSERT INTO private_draft_revisions (${columns.join(',')}) VALUES (${columns.map(()=>'?').join(',')})`).run(...Object.values(record));
  if(previous?.mutation_id!==winner.mutation_id){
    db.prepare(`INSERT INTO private_draft_heads VALUES (?,?,?,?,?)
      ON CONFLICT(kind,draft_id) DO UPDATE SET mutation_id=excluded.mutation_id,seq=excluded.seq`).run(...key,winner.mutation_id,seq);
  }
  return rowView(head(db,key));
}

export function putPrivateDraft(db,ctx,kind,draftId,input,now,verifyCompletion){
  const key=privateDraftKey(ctx,kind,draftId);
  if(!validMutation(input))fail(400,'INVALID_DRAFT_MUTATION');
  return db.transaction(()=>{
    checkOwner(db,key);
    const known=privateDraftRevision(db,key,input.mutationId);
    const submission=input.state==='complete'&&!known?verifyCompletion?.(key,input):null;
    if(input.state==='complete'&&!known&&!submission)fail(409,'DRAFT_RECEIPT_REQUIRED');
    return {current:writePrivateDraftRevision(db,ctx,key,input,now,submission),serverTime:now};
  }).immediate();
}

export function putPrivateDraftFile(db,ctx,sha,bytes){
  const owner=privateDraftOwner(ctx);
  if(!shaValid(sha)||!Buffer.isBuffer(bytes)||!bytes.length||bytes.length>privateDraftFileLimit)fail(400,'INVALID_DRAFT_ATTACHMENT');
  if(sha256(bytes)!==sha)fail(422,'DRAFT_ATTACHMENT_HASH_MISMATCH');
  db.prepare(`INSERT INTO private_draft_files VALUES (?,?,?,?)
    ON CONFLICT(owner_role,sha256) DO NOTHING`).run(owner,sha,bytes.length,bytes);
  return {sha256:sha,bytes:bytes.length};
}
export function readPrivateDraftFile(db,ctx,sha,metadataOnly=false){
  const owner=privateDraftOwner(ctx);
  if(!shaValid(sha))fail(400,'INVALID_DRAFT_ATTACHMENT');
  const row=db.prepare('SELECT '+(metadataOnly?'bytes':'content')+' FROM private_draft_files WHERE owner_role=? AND sha256=?').get(owner,sha);
  if(!row)fail(404,'NOT_FOUND');
  if(metadataOnly)return row.bytes;
  if(sha256(row.content)!==sha)fail(503,'DRAFT_ATTACHMENT_INTEGRITY_FAILURE');
  return row.content;
}

export function validPrivateDraftBackup(db){
  const files=new Set();
  for(const r of db.prepare('SELECT * FROM private_draft_files').iterate()){
    if(!shaValid(r.sha256)||sha256(r.content)!==r.sha256||r.bytes!==r.content.length)return false;
    files.add(r.owner_role+':'+r.sha256);
  }
  const heads=db.prepare('SELECT * FROM private_draft_heads').all();
  const all=db.prepare('SELECT * FROM private_draft_revisions').iterate();
  const keys=new Map();
  try{
    for(const row of all){
      const view=rowView(row),{kind,draftId,sourceId,seq,...mutation}=view;
      if(!privateDraftKinds.includes(kind)||!idValid(draftId)||!idValid(sourceId)||!timeValid(seq)||
         !validMutation(mutation)||!shaValid(row.request_hash)||
         !view.attachments.every(sha=>files.has(row.owner_role+':'+sha)))return false;
      if(row.submission_json!==null&&!object(JSON.parse(row.submission_json)))return false;
      const key=[row.owner_role,kind,draftId].join(':');
      if(!keys.has(key))keys.set(key,[]);
      const {mutation_id,parent_mutation_id,source_id,edited_at,state}=row;
      keys.get(key).push({mutation_id,parent_mutation_id,source_id,edited_at,state,seq});
    }
    return keys.size===heads.length&&heads.every(h=>{
      const rows=keys.get([h.owner_role,h.kind,h.draft_id].join(':'));
      return rows?.some(r=>r.seq===h.seq)&&selectWinner(rows)?.mutation_id===h.mutation_id;
    });
  }catch{return false}
}
