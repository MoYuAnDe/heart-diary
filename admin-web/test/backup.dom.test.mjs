// DOM behavior checks, not browser or visual acceptance.
// BACKUP_TEST_DOM_MODULE=/path/to/jsdom/lib/api.js node --test admin-web/test/backup.dom.test.mjs
import assert from 'node:assert/strict';
import test from 'node:test';
import {createRequire} from 'node:module';
import {renderBackup} from '../src/backup.mjs';
import {review,job,state} from './backup-fixture.mjs';

const require=createRequire(import.meta.url);
const {JSDOM}=require(process.env.BACKUP_TEST_DOM_MODULE??'jsdom');
const tick=()=>new Promise(resolve=>setImmediate(resolve));
async function until(predicate) {
  for(let i=0;i<30;i++){if(predicate())return;await tick();}
  assert.ok(predicate(),'expected UI/API state was not reached');
}
async function setup(t,initial,onRequest) {
  const dom=new JSDOM('<!doctype html><main id="root"></main>',{url:'http://localhost/'}),{window}=dom;
  const originals=new Map(['document','Node','sessionStorage'].map(k=>[k,Object.getOwnPropertyDescriptor(globalThis,k)]));
  for(const key of originals.keys())Object.defineProperty(globalThis,key,{configurable:true,value:window[key]});
  window.HTMLElement.prototype.scrollIntoView=function(){};
  const root=window.document.querySelector('#root'),calls=[],cleanups=[];
  const request=async(url,options={})=>{
    calls.push({url,method:options.method??'GET',body:options.body,...(options.binary?{file:options.binary.name}:{})});
    const override=await onRequest?.(url,options);
    if(override!==undefined)return override;
    if(url==='/backup-jobs'&&(!options.method||options.method==='GET'))return structuredClone(initial);
    if(url==='/backup-jobs'&&options.method==='POST')return {id:'sites-created',state:'awaiting-upload',target:'local-test'};
    if(url.endsWith('/sites-apply')){
      const j=initial.jobs.find(j=>url.includes('/'+j.id+'/'));j.state='sites-complete';
      j.result={added:0,replaced:2,skipped:3,conflicts:0,tombstones:0,notImported:0,media:2};return {};
    }
    if(!options.method||options.method==='GET')return structuredClone(initial.jobs.find(j=>url.endsWith('/'+j.id)));
    return {};
  };
  const render=async()=>{cleanups.splice(0).forEach(fn=>fn());await renderBackup({root,request,isCurrent:()=>true,
    onDispose:fn=>cleanups.push(fn),notify:()=>{},endSession:()=>{}})};
  t.after(()=>{cleanups.forEach(fn=>fn());dom.window.close();for(const [key,value]of originals){
    if(value)Object.defineProperty(globalThis,key,value);else delete globalThis[key];}});
  await render();
  const button=text=>[...root.querySelectorAll('button')].find(b=>b.textContent===text);
  const form=text=>button(text)?.closest('form');
  const submit=f=>f.dispatchEvent(new window.Event('submit',{bubbles:true,cancelable:true}));
  return {window,root,calls,render,button,form,submit};
}

test('native import shows file size and reports measured upload bytes without replacing its form',async t=>{
  let receive,finish;
  const sent=new Promise(resolve=>{finish=resolve;});
  const h=await setup(t,state([]),async (url,options)=>{
    if(url.includes('/upload?')){receive=options.onUploadProgress;return sent;}
  });
  const f=h.form('上传、校验并隔离演练');
  const input=f.querySelector('input[type=file]');
  Object.defineProperty(input,'files',{value:[new h.window.File(['1234567890'],'test.zip.age')]});
  input.dispatchEvent(new h.window.Event('change'));
  assert.match(f.textContent,/test\.zip\.age.*10 字节/);
  f.querySelector('input[type=password]').value='test-password';h.submit(f);
  await until(()=>typeof receive==='function');
  receive(4);
  const progress=f.querySelector('progress');
  assert.equal(progress.value,4);assert.equal(progress.max,10);
  assert.match(f.textContent,/4\s*\/\s*10 字节/);
  assert.equal(f.querySelector('button[type=submit]').disabled,true);
  h.submit(f);
  assert.equal(h.calls.filter(c=>c.file).length,1);
  finish({id:'sites-created',kind:'restore',state:'validating',phase:'unpacking',target:'local-test',createdAt:'2026-11-19T02:20:00Z'});
  await until(()=>h.calls.filter(c=>c.method==='GET').length>1);
});

test('server job phase refresh preserves an unrelated confirmation and shows an interrupted preview',async t=>{
  const initial=state([job(),job({id:'sites-working',state:'validating',phase:'reporting',review:null,
    uploadFiles:[{name:'manifest.json',bytes:12},{name:'heart-diary-data.zip',bytes:34}]})]);
  const h=await setup(t,initial);
  const f=h.form('确认导入完整备份');
  const password=f.querySelector('input[type=password]');
  password.value='typed password';password.focus();
  assert.match(h.root.textContent,/正在生成预检报告/);
  assert.match(h.root.textContent,/manifest\.json.*12 字节/);
  initial.jobs[1].state='awaiting-upload';initial.jobs[1].phase='preview-failed';initial.jobs[1].code='SITES_PART_MISSING';
  h.button('刷新任务状态').click();
  await until(()=>/预检失败/.test(h.root.textContent));
  assert.match(h.root.textContent,/补传原文件/);
  assert.equal(h.form('确认导入完整备份'),f);
  assert.equal(password.value,'typed password');
});

test('a Sites upload can retry after a lost response using its original job',async t=>{
  let failures=0;
  const h=await setup(t,state([]),async (url,options)=>{
    if(url.includes('/sites-file?')&&failures++===0)throw Object.assign(Error('offline'),{code:'NETWORK_ERROR'});
    if(url.endsWith('/sites-preview'))return {id:'sites-created',kind:'sites',state:'validating',phase:'unpacking',target:'local-test'};
  });
  const f=h.form('上传并预检 Sites 分卷');
  const file=f.querySelector('input[type=file]'), password=f.querySelector('input[type=password]');
  Object.defineProperty(file,'files',{value:['manifest.json','heart-diary-data.zip'].map(name=>new h.window.File(['test'],name))});
  file.dispatchEvent(new h.window.Event('change'));
  password.value='test-password';h.submit(f);
  await until(()=>/检查网络.*重试/.test(h.root.textContent));
  assert.equal(h.form('上传并预检 Sites 分卷'),f);
  password.value='test-password';h.submit(f);
  await until(()=>h.calls.some(c=>c.url.endsWith('/sites-preview')));
  const creates=h.calls.filter(c=>c.url==='/backup-jobs'&&c.method==='POST');
  assert.equal(creates.length,2);
  assert.equal(creates[1].body.requestId,creates[0].body.requestId);
  assert.deepEqual(h.calls.filter(c=>c.file).map(c=>c.file),['manifest.json','manifest.json','heart-diary-data.zip']);
});

test('policy survives renderer restart and unrelated files are filtered before upload',async t=>{
  const h=await setup(t,state([]));
  let select=h.root.querySelector('select');
  assert.ok(select,'policy selector is available');
  assert.equal(select.value,'prefer-backup');
  select.value='preserve';select.dispatchEvent(new h.window.Event('change'));
  await h.render();
  assert.equal(h.root.querySelector('select').value,'preserve');
  const f=h.form('上传并预检 Sites 分卷');
  Object.defineProperty(f.querySelector('input[type=file]'),'files',{value:
    ['manifest.json','heart-diary-data.zip','heart-diary-files-0001.zip','恢复说明.txt','other.json'].map(name=>new h.window.File(['fixture'],name))});
  f.querySelector('input[type=password]').value='test-password';h.submit(f);
  await until(()=>h.calls.some(c=>c.url.endsWith('/sites-preview')));
  assert.deepEqual(h.calls.filter(c=>c.file).map(c=>c.file),['manifest.json','heart-diary-data.zip','heart-diary-files-0001.zip']);
  assert.deepEqual(h.calls.find(c=>c.url.endsWith('/sites-preview')).body,{conflictPolicy:'preserve'});
  assert.match(h.root.textContent,/忽略 2 个/);
  assert.ok(h.button('立即备份'));assert.ok(h.button('上传、校验并隔离演练'));
});

test('replacement-only apply uses the frozen review policy and requires warning acknowledgement',async t=>{
  const h=await setup(t,state([job()])),f=h.form('确认导入完整备份');
  assert.ok(f,'replace-only preview can be applied');
  const select=h.root.querySelector('select');select.value='preserve';select.dispatchEvent(new h.window.Event('change'));
  f.querySelector('input[type=password]').value='test-password';
  assert.equal(f.checkValidity(),false);
  f.querySelector('input[type=checkbox]').checked=true;
  assert.equal(f.checkValidity(),true);h.submit(f);
  await until(()=>h.calls.some(c=>c.url.endsWith('/sites-apply')));
  assert.deepEqual(h.calls.find(c=>c.url.endsWith('/sites-apply')).body,
    {password:'test-password',confirm:true,target:'local-test',fingerprint:'manifest-fingerprint',
      stateHash:'review-state-hash',conflictPolicy:'prefer-backup',acknowledgeWarnings:true});
  await until(()=>/实际新增 0.*替换 2/.test(h.root.textContent));
});

test('blocked preview is visible and cannot expose a partial-apply action',async t=>{
  const blocked=structuredClone(review);blocked.preview.counts={...blocked.preview.counts,add:3,conflict:1};blocked.preview.blocked=true;
  const h=await setup(t,state([job({review:blocked})]));
  assert.equal(h.form('确认导入完整备份'),undefined);
  for(const text of ['不能提交','个人资料','测试甲','测试乙','头像已通过文件校验','月度回忆','notice-old'])assert.ok(h.root.textContent.includes(text),text);
  assert.deepEqual([...h.root.querySelector('tbody tr').children].map(cell=>cell.textContent),['个人资料','0','2','0','0','0','0']);
});

test('all-skip reports no write and downloads the complete review even without truncation',async t=>{
  const skipped=structuredClone(review);skipped.preview.counts={add:0,replace:0,skip:5,conflict:0,tombstone:0,unsupported:0};
  skipped.preview.items=skipped.preview.items.map(i=>({...i,action:'skip'}));
  skipped.preview.modules.profile={...skipped.preview.counts,skip:2};
  skipped.preview.modules.notification={...skipped.preview.counts,skip:3};
  const h=await setup(t,state([job({review:skipped})]));
  assert.equal(h.form('确认导入完整备份'),undefined);assert.match(h.root.textContent,/无需写入/);
  const download=h.button('下载完整预检报告');assert.ok(download);
  let blob,clicked=false;
  const oldCreate=URL.createObjectURL,oldRevoke=URL.revokeObjectURL;
  URL.createObjectURL=value=>{blob=value;return 'blob:review-fixture'};URL.revokeObjectURL=()=>{};
  h.window.HTMLAnchorElement.prototype.click=function(){clicked=true};
  t.after(()=>{URL.createObjectURL=oldCreate;URL.revokeObjectURL=oldRevoke});
  download.click();await until(()=>clicked);
  const report=JSON.parse(await blob.text());
  assert.equal(report.review.conflictPolicy,'prefer-backup');assert.equal(report.review.preview.items.length,5);
  assert.equal(report.review.preview.warnings[0].code,'SITES_HISTORICAL_MISSING_ENTRY');
});
