import {execFile} from 'node:child_process';
import {fileURLToPath} from 'node:url';
import {fail} from '../auth/authorize.mjs';
import {executableEnvironment} from '../config/runtime.mjs';

export const questionFileLimit = 1024 * 1024;
const maxRows = 300;
let activeParsers = 0;
const normalized = text => text.normalize('NFKC').toLowerCase().replace(/[\p{P}\p{Z}\s]/gu,'');
const validThreshold = value => Number.isFinite(value) && value >= 0.5 && value <= 1;
const validRows = rows => Array.isArray(rows) && rows.length > 0 && rows.length <= maxRows &&
  rows.every(row => Array.isArray(row) && row.length <= 3 &&
    row.every(value => value === null || typeof value === 'string' && value.length <= 440));
const enabledValue = value => {
  if (value === undefined) return true;
  if (value === null) return null;
  const key = value.trim().toLowerCase();
  if (['','是','1','true','yes'].includes(key)) return true;
  if (['否','0','false','no'].includes(key)) return false;
  return null;
};

export function parseQuestionImportPayload(input) {
  const keys = ['action','rows','threshold','confirmedRows'];
  if (Object.keys(input).length !== keys.length || keys.some(key=>!Object.hasOwn(input,key)) ||
      !validRows(input.rows) || !validThreshold(input.threshold) || !Array.isArray(input.confirmedRows) ||
      input.confirmedRows.length > input.rows.length ||
      new Set(input.confirmedRows).size !== input.confirmedRows.length ||
      input.confirmedRows.some(row=>!Number.isSafeInteger(row)||row<2||row>input.rows.length+1)) {
    fail(400,'INVALID_QUESTION_IMPORT');
  }
  return input;
}

export async function readQuestionFile(bytes,format,threshold) {
  if (!['csv','xlsx'].includes(format) || !validThreshold(threshold)) fail(400,'INVALID_QUESTION_IMPORT');
  if (activeParsers >= 2) fail(429,'QUESTION_IMPORT_BUSY');
  activeParsers++;
  let matrix;
  try {
    matrix = await new Promise((resolve,reject)=>{
      const child = execFile('python3',['-I','-B',fileURLToPath(new URL('./question-import.py',import.meta.url)),format],
        {env:executableEnvironment(),encoding:'utf8',timeout:5_000,maxBuffer:1024*1024},(error,stdout)=>{
          if(error) reject(error);
          else resolve(stdout);
        });
      child.stdin.on('error',()=>{});
      child.stdin.end(bytes);
    });
    matrix = JSON.parse(matrix);
  } catch {
    fail(422,'INVALID_QUESTION_FILE');
  } finally {
    activeParsers--;
  }
  const [header,...rows] = matrix;
  if (!Array.isArray(header) || ![1,2].includes(header.length) ||
      !['题目','text'].includes(header[0]?.trim().toLowerCase()) ||
      header.length === 2 && !['启用','enabled'].includes(header[1]?.trim().toLowerCase()) ||
      !validRows(rows)) fail(422,'INVALID_QUESTION_FILE');
  return rows;
}

function bigrams(value) {
  const chars = Array.from(value);
  return new Set(chars.slice(1).map((char,index)=>chars[index]+char));
}

export function analyzeQuestionImport(rows,catalog,history,threshold) {
  const exact = new Map(), gramIndex = new Map();
  function register(text,source,row) {
    const key = normalized(text);
    if (!key || exact.has(key)) return;
    const grams = bigrams(key);
    const entry = {text,source,row,size:grams.size};
    exact.set(key,entry);
    for (const gram of grams) {
      if (!gramIndex.has(gram)) gramIndex.set(gram,[]);
      gramIndex.get(gram).push(entry);
    }
  }
  for (const item of catalog) register(item.text,'catalog');
  for (const item of history) if (item.source!=='legacy-missing'&&item.question_snapshot) register(item.question_snapshot,'history');
  const counts = {total:rows.length,ready:0,exact:0,similar:0,error:0};
  const items = rows.map((cells,index)=>{
    const row = index+2;
    const text = typeof cells[0] === 'string' ? cells[0].trim() : '';
    const key = normalized(text);
    const enabled = enabledValue(cells[1]);
    if (!key || text.length>200 || cells.length>2 || enabled===null) {
      counts.error++;
      return {row,text,status:'error'};
    }
    const duplicate = exact.get(key);
    if (duplicate) {
      counts.exact++;
      return {row,text,status:'exact',match:duplicate};
    }
    const grams = bigrams(key), hits = new Map();
    for (const gram of grams) for (const match of gramIndex.get(gram)??[]) {
      hits.set(match,(hits.get(match)??0)+1);
    }
    let best, score = 0;
    for (const [match, common] of hits) {
      const current = 2*common/(grams.size+match.size);
      if (current>=threshold&&current>score) { best=match;score=current; }
    }
    register(text,'file',row);
    counts[best?'similar':'ready']++;
    return {row,text,enabled,status:best?'similar':'ready',...(best&&{match:best,score})};
  });
  return {items,counts,duplicateRate:(counts.exact+counts.similar)/counts.total};
}
