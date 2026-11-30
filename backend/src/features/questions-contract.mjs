import crypto from 'node:crypto';import {fail,idValid} from '../auth/authorize.mjs';import {businessDate,realDate} from './couple-contract.mjs';
import {parseQuestionImportPayload} from './question-import.mjs';
export const defaultQuestions=['最近一次你觉得我特别可爱是什么时候？','最近有什么事情，你希望我更懂你一点？','如果这个月只能一起完成一件事，你最想做什么？','你最近有没有哪一刻特别想我？','最近我做的哪件小事，让你觉得被重视？','累的时候，你更希望我陪着你还是给你一点空间？','理想的普通周末，我们会怎么度过？','有什么小习惯，是你想和我一起养成的？'];
export const plain=v=>v!==null&&typeof v==='object'&&!Array.isArray(v)&&Object.getPrototypeOf(v)===Object.prototype;
const exact=(v,keys)=>plain(v)&&Object.keys(v).length===keys.length&&keys.every(k=>Object.hasOwn(v,k));
export function questionText(v,max=200){if(typeof v!=='string'||!v.trim()||v.trim().length>max)fail(400,'INVALID_QUESTION');return v.trim()}
export const webQuestionCatalogPath = '/api/admin/v1/question-catalog';

const questionId = value => typeof value === 'string' && value.length > 0;

function parseQuestionEdit(method, payload) {
  if (method !== 'PATCH') fail(400, 'INVALID_QUESTION');
  const {action} = payload;
  if (action === 'import') return parseQuestionImportPayload(payload);
  if (action === 'create' && exact(payload, ['action', 'text', 'enabled']) && typeof payload.enabled === 'boolean') {
    return {...payload, text: questionText(payload.text)};
  }
  if (action === 'update' && questionId(payload.questionId)) {
    const keys = Object.keys(payload);
    const hasText = Object.hasOwn(payload, 'text');
    const hasEnabled = Object.hasOwn(payload, 'enabled');
    if ((hasText || hasEnabled) && keys.every(key => ['action', 'questionId', 'text', 'enabled'].includes(key)) &&
        (!hasEnabled || typeof payload.enabled === 'boolean')) {
      return hasText ? {...payload, text: questionText(payload.text)} : payload;
    }
  }
  if (action === 'reorder' && exact(payload, ['action', 'ids']) && Array.isArray(payload.ids) &&
      payload.ids.every(questionId) && new Set(payload.ids).size === payload.ids.length) return payload;
  fail(400, 'INVALID_QUESTION');
}

export function parseQuestionCommand(method,path,input){
 if(!exact(input,['operationId','deviceId','datasetEpoch','expectedRevision','payload'])||!['operationId','deviceId','datasetEpoch'].every(k=>idValid(input[k]))||input.expectedRevision!==null&&(!Number.isSafeInteger(input.expectedRevision)||input.expectedRevision<1))fail(400,'INVALID_COMMAND');
 const p=input.payload;if(!plain(p))fail(400,'INVALID_QUESTION');let payload={...p};
 if(path==='/api/v2/questions/assignments'){if(method!=='POST'||!exact(p,['date'])||!realDate(p.date)||input.expectedRevision!==null)fail(400,'INVALID_QUESTION')}
 else if(path===webQuestionCatalogPath){payload=parseQuestionEdit(method,p)}
 else if(path==='/api/v2/question-catalog'){if(method==='PUT'){if(!exact(p,['values'])||!Array.isArray(p.values))fail(400,'INVALID_QUESTION');payload.values=p.values.map(v=>questionText(v));if(!payload.values.length)fail(400,'QUESTION_MINIMUM')}
 else if(method!=='PATCH'||!exact(p,['questionId','enabled'])||typeof p.questionId!=='string'||!p.questionId||typeof p.enabled!=='boolean')fail(400,'INVALID_QUESTION')}
 else {const deletion=method==='DELETE',keys=deletion?['assignmentId','date','confirm']:['assignmentId','date','text'];if(!(exact(p,keys)||!deletion&&exact(p,[...keys,'index']))||typeof p.assignmentId!=='string'||!p.assignmentId||!realDate(p.date)||Object.hasOwn(p,'index')&&![0,1].includes(p.index)||!['PUT','DELETE'].includes(method))fail(400,'INVALID_QUESTION');if(deletion){if(p.confirm!=='这个操作无法撤销。')fail(400,'INVALID_QUESTION')}else payload.text=questionText(p.text,2000)}return {...input,payload};
}
export function answerIndex(p,ctx,admin=false){if(!ctx||!['peng','ping','admin'].includes(ctx.role))fail(403,'FORBIDDEN');if(admin){if(ctx.role!=='admin')fail(403,'FORBIDDEN');if(![0,1].includes(p.index))fail(400,'INVALID_QUESTION');return p.index}if(ctx.role==='admin')fail(403,'FORBIDDEN');const own=ctx.role==='peng'?0:1;if(p.index!==undefined&&p.index!==own)fail(403,'FORBIDDEN');return own}
export function projectDay(row,answers,ctx,admin=false){const own=admin?(ctx.role==='admin'?null:answerIndex({},ctx,true)):answerIndex({},ctx),records=answers.filter(a=>a.assignment_id===undefined||a.assignment_id===row.id),found=i=>records.find(a=>a.answer_index===i&&a.text?.trim());const unlocked=admin||!!found(own),visible={};for(const i of [0,1])if(found(i)&&(unlocked||i===own))visible[i]=found(i).text;return {id:row.id,date:row.date,questionId:row.question_id,cycleId:row.cycle_id,question:row.question_snapshot,source:row.source,createdAt:row.created_at,answered:[!!found(0),!!found(1)],answers:visible,ownRevision:own===null?null:records.find(a=>a.answer_index===own)?.revision??null,...(admin?{answersRevision:row.answers_revision,revisions:[0,1].map(i=>records.find(a=>a.answer_index===i)?.revision??null)}:{})}}
export function historyPage(days,answers,ctx,today,view='all',cursor=null){const own=answerIndex({},ctx),all=days.filter(d=>d.date<today),missing=d=>!answers.some(a=>a.assignment_id===d.id&&a.answer_index===own&&a.text?.trim()),incompleteCount=all.filter(missing).length,filtered=all.filter(d=>view!=='incomplete'||missing(d)),page=filtered.filter(d=>!cursor||d.date<cursor).sort((a,b)=>b.date.localeCompare(a.date)).slice(0,21),items=page.slice(0,20).map(d=>projectDay(d,answers,ctx));return {today,items,total:filtered.length,incompleteCount,nextCursor:page.length>20?items.at(-1).date:null}}
const snapshotText = assignment => assignment.source === 'legacy-missing' ? '' : assignment.question_snapshot?.trim() ?? '';

function addAppearance(index, key, date) {
  const item = index.get(key) ?? {dates: new Set(), lastDate: date};
  item.dates.add(date);
  if (date > item.lastDate) item.lastDate = date;
  index.set(key, item);
}

export function questionAppearances(catalog, assignments) {
  const datesById = new Map(), datesByText = new Map(), uncertainIds = new Set();
  let latestUnknownDate = '';
  for (const assignment of assignments) {
    const date = assignment.date;
    const text = snapshotText(assignment);
    if (!text || !realDate(date)) {
      uncertainIds.add(assignment.question_id);
      const unknownDate = realDate(date) ? date : '9999-12-31';
      if (unknownDate > latestUnknownDate) latestUnknownDate = unknownDate;
      continue;
    }
    addAppearance(datesById, assignment.question_id, date);
    addAppearance(datesByText, text, date);
  }
  const usedCurrentTexts = new Set(catalog.filter(item => datesById.has(item.id)).map(item => item.text.trim()));
  return new Map(catalog.map(item => {
    const direct = datesById.get(item.id);
    if (direct) return [item.id, {status:'appeared', count:direct.dates.size, lastDate:direct.lastDate}];

    const text = item.text.trim();
    const matching = datesByText.get(text);
    const created = Date.parse(item.created_at);
    // An imported day without its original question cannot prove which earlier
    // catalog item was used. A question created on a later business day is outside that uncertainty.
    const unknown = uncertainIds.has(item.id) || usedCurrentTexts.has(text) || Boolean(matching) ||
      (latestUnknownDate !== '' && (!Number.isFinite(created) || businessDate(created) <= latestUnknownDate));
    return [item.id, {status:unknown ? 'unknown' : 'unseen', count:0, lastDate:null,
      ...(matching ? {matchingCount:matching.dates.size, lastMatchingDate:matching.lastDate} : {})}];
  }));
}

export function selectQuestion(catalog, assignments, random = Math.random) {
  const appearances = questionAppearances(catalog, assignments);
  const candidates = catalog.filter(question => question.enabled && appearances.get(question.id).status === 'unseen');
  // All never-assigned candidates share the original allocator's highest tier.
  return candidates.length ? candidates[Math.floor(random() * candidates.length)] : null;
}

function assertDistinctQuestion(catalog, assignments, text, currentId) {
  const sameSnapshot = new Set(assignments.filter(assignment => snapshotText(assignment) === text)
    .map(assignment => assignment.question_id));
  const matches = catalog.filter(item => item.id !== currentId && (item.text.trim() === text || sameSnapshot.has(item.id)));
  if (!matches.length) return;
  const appearances = questionAppearances(catalog, assignments);
  const match = matches.find(item => appearances.get(item.id).status === 'appeared') ?? matches[0];
  throw Object.assign(new Error('QUESTION_DUPLICATE'), {status:409, code:'QUESTION_DUPLICATE',
    question:{id:match.id, text:match.text, appearance:appearances.get(match.id)}});
}

export function editCatalog(old, edit, now, assignments = []) {
  const stamp = new Date(now).toISOString(), rows = structuredClone(old);
  if (edit.values) {
    const values = edit.values.map(text => questionText(text));
    if (!values.length) fail(400, 'QUESTION_MINIMUM');
    const retained = new Set();
    for (const text of new Set(values)) {
      const position = values.indexOf(text);
      const matches = rows.filter(item => item.text.trim() === text).sort((a,b) =>
        Number(b.enabled) - Number(a.enabled) ||
        Number(a.id.startsWith('legacy-history:')) - Number(b.id.startsWith('legacy-history:')) ||
        a.sort_order - b.sort_order || a.id.localeCompare(b.id));
      if (matches.length) {
        for (const row of matches.filter((item,index) => item.enabled || index === 0)) {
          row.enabled = 1;
          row.sort_order = position;
          row.updated_at = stamp;
          retained.add(row.id);
        }
        continue;
      }
      assertDistinctQuestion(rows, assignments, text);
      if (position !== values.lastIndexOf(text)) fail(409, 'QUESTION_DUPLICATE');
      const row = {id:crypto.randomUUID(),text,enabled:1,sort_order:position,
        created_at:stamp,updated_at:stamp,metadata_json:'{}'};
      rows.push(row);
      retained.add(row.id);
    }
    for (const row of rows) {
      if (retained.has(row.id)) continue;
      row.enabled = 0;
      row.updated_at = stamp;
    }
  } else {
    const row = rows.find(item => item.id === edit.questionId);
    if (!row) fail(404, 'NOT_FOUND');
    row.enabled = Number(edit.enabled);
    row.updated_at = stamp;
  }
  if (!rows.some(item => item.enabled)) fail(400, 'QUESTION_MINIMUM');
  return rows;
}

export function editCatalogById(previous, edit, now, assignments = []) {
  const stamp = new Date(now).toISOString();
  const rows = structuredClone(previous);
  if (edit.action === 'create') {
    assertDistinctQuestion(previous, assignments, edit.text);
    const order = rows.reduce((last, row) => Math.max(last, row.sort_order), -1) + 1;
    rows.push({id: crypto.randomUUID(), text: edit.text, enabled: Number(edit.enabled), sort_order: order,
      created_at: stamp, updated_at: stamp, metadata_json: '{}'});
  } else if (edit.action === 'update') {
    const row = rows.find(item => item.id === edit.questionId);
    if (!row) fail(404, 'NOT_FOUND');
    if (edit.text !== undefined && edit.text !== row.text.trim()) {
      assertDistinctQuestion(previous, assignments, edit.text, row.id);
      row.text = edit.text;
    }
    if (edit.enabled !== undefined) row.enabled = Number(edit.enabled);
    row.updated_at = stamp;
  } else {
    const order = new Map(edit.ids.map((id, position) => [id, position]));
    if (order.size !== rows.length || rows.some(row => !order.has(row.id))) fail(409, 'QUESTION_ORDER_CONFLICT');
    for (const row of rows) {
      const position = order.get(row.id);
      if (row.sort_order !== position) {
        row.sort_order = position;
        row.updated_at = stamp;
      }
    }
  }
  return rows;
}
