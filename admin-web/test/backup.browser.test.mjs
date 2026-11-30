// Run with an existing Playwright installation; no project dependencies are installed.
// node --test admin-web/test/backup.browser.test.mjs
import assert from 'node:assert/strict';
import {after, before, test} from 'node:test';
import {createServer} from 'node:http';
import {createRequire} from 'node:module';
import {existsSync} from 'node:fs';
import {readFile} from 'node:fs/promises';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const require = createRequire(import.meta.url);
const {chromium} = require(process.env.CODEX_PRIMARY_RUNTIME_NODE_MODULES
  ? path.join(process.env.CODEX_PRIMARY_RUNTIME_NODE_MODULES, 'playwright') : 'playwright');
const source = fileURLToPath(new URL('../src/', import.meta.url));
import {review,job,state} from './backup-fixture.mjs';
let server, browser, origin;

before(async () => {
  server = createServer(async (req,res) => {
    if (req.url === '/') {
      res.setHeader('Content-Type','text/html; charset=utf-8');
      res.end('<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><link rel="stylesheet" href="/admin/styles.css"><main class="page-content" id="root"></main></html>');
      return;
    }
    if(req.url==='/api/admin/v1/backup-jobs/send-fixture'){
      let bytes=0;
      for await(const chunk of req) bytes+=chunk.length;
      res.setHeader('Content-Type','application/json');
      res.end(JSON.stringify({bytes,csrf:req.headers['x-admin-csrf'],cookie:req.headers.cookie}));
      return;
    }
    const file = new Map([['/admin/backup.mjs','backup.mjs'],['/admin/member-names.mjs','member-names.mjs'],['/admin/dom.mjs','dom.mjs'],['/admin/api.mjs','api.mjs'],['/admin/styles.css','styles.css']]).get(req.url);
    if (!file) { res.writeHead(404).end(); return; }
    res.setHeader('Content-Type',file.endsWith('.css')?'text/css':'text/javascript');
    res.end(await readFile(path.join(source,file)));
  });
  await new Promise(resolve => server.listen(0,'127.0.0.1',resolve));
  origin = 'http://127.0.0.1:'+server.address().port;
  const executablePath = process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE ??
    (existsSync('/usr/bin/chromium')?'/usr/bin/chromium':undefined);
  browser = await chromium.launch({headless:true,...(executablePath?{executablePath}:{})});
});
after(async () => {
  await browser?.close();
  if (server) await new Promise(resolve=>server.close(resolve));
});

async function mount(page,initial) {
  await page.evaluate(async initialState => {
    window.fixtureState = initialState;
    window.calls = [];
    const {renderBackup} = await import('/admin/backup.mjs');
    await renderBackup({root:document.querySelector('#root'),isCurrent:()=>true,onDispose:()=>{},
      notify:()=>{},endSession:()=>{},request:async (url,options={}) => {
        window.calls.push({url,method:options.method??'GET',body:options.body,
          ...(options.binary?{file:options.binary.name}:{})});
        if (url==='/backup-jobs' && (!options.method||options.method==='GET')) return structuredClone(window.fixtureState);
        if (url==='/backup-jobs' && options.method==='POST') return {id:'sites-created',state:'awaiting-upload',target:'local-test'};
        if (url.endsWith('/sites-apply')) {
          const target=window.fixtureState.jobs.find(j=>url.includes('/'+j.id+'/'));
          target.state='sites-complete';
          target.result={added:0,replaced:2,skipped:3,conflicts:0,tombstones:0,notImported:0,media:2};
          return {};
        }
        if (!options.method||options.method==='GET') return structuredClone(window.fixtureState.jobs.find(j=>url.endsWith('/'+j.id)));
        return {};
      }});
  },initial);
}
async function pageFor(t,initial) {
  const context=await browser.newContext();
  t.after(()=>context.close());
  const page=await context.newPage();
  page.setDefaultTimeout(2000);
  await page.goto(origin);
  await mount(page,initial);
  return page;
}
const uploadForm=page=>page.locator('form').filter({has:page.getByRole('button',{name:'上传并预检 Sites 分卷'})});
const applyForm=page=>page.locator('form').filter({has:page.getByRole('button',{name:'确认导入完整备份'})});

test('binary backup transport forwards measured upload bytes with the admin session',async t=>{
  const page=await pageFor(t,state([]));
  const {received,progress}=await page.evaluate(async()=>{
    const {createApi}=await import('/admin/api.mjs');
    const api=createApi(()=>{throw Error('session expired');});
    api.setSession({csrfToken:'fixture-token'});
    document.cookie='admin-fixture=1; Path=/';
    const progress=[];
    const received=await api.request('/backup-jobs/send-fixture',{method:'PUT',
      binary:new File([new Uint8Array(1024*1024)],'fixture.zip.age'),onUploadProgress:bytes=>progress.push(bytes)});
    return {received,progress};
  });
  assert.deepEqual(received,{bytes:1048576,csrf:'fixture-token',cookie:'admin-fixture=1'});
  assert.equal(progress.at(-1),1048576);
  assert.ok(progress.every((bytes,index)=>bytes>0&&bytes<=(progress[index+1]??1048576)));
  await page.context().setOffline(true);
  const failed=await page.evaluate(async()=>{
    const {createApi}=await import('/admin/api.mjs');
    try {
      await createApi(()=>{}).request('/backup-jobs/send-fixture',{method:'PUT',
        binary:new File(['fixture'],'fixture.zip.age'),onUploadProgress:()=>{}});
    } catch (error) { return {status:error.status,code:error.code}; }
  });
  assert.deepEqual(failed,{status:0,code:'NETWORK_ERROR'});
});

test('selected policy survives reload and only recognized backup files reach upload',async t=>{
  const page=await pageFor(t,state([]));
  assert.equal(await page.getByRole('combobox',{name:'冲突处理策略'}).inputValue(),'prefer-backup');
  await page.getByRole('combobox',{name:'冲突处理策略'}).selectOption('preserve');
  await page.reload();
  await mount(page,state([]));
  assert.equal(await page.getByRole('combobox',{name:'冲突处理策略'}).inputValue(),'preserve');
  await uploadForm(page).locator('input[type=file]').setInputFiles(
    ['manifest.json','heart-diary-data.zip','heart-diary-files-0001.zip','恢复说明.txt','other.json'].map(name=>({name,mimeType:'application/octet-stream',buffer:Buffer.from('fixture')})));
  await uploadForm(page).getByLabel('重新输入管理员密码').fill('test-password');
  await uploadForm(page).getByRole('button',{name:'上传并预检 Sites 分卷'}).click();
  await page.waitForFunction(()=>window.calls.some(c=>c.url.endsWith('/sites-preview')));
  const calls=await page.evaluate(()=>window.calls);
  assert.deepEqual(calls.filter(c=>c.file).map(c=>c.file),['manifest.json','heart-diary-data.zip','heart-diary-files-0001.zip']);
  assert.deepEqual(calls.find(c=>c.url.endsWith('/sites-preview')).body,{conflictPolicy:'preserve'});
  assert.match(await page.locator('#root').innerText(),/忽略 2 个/);
  assert.equal(await page.getByRole('button',{name:'立即备份'}).count(),1);
  assert.equal(await page.getByRole('button',{name:'上传、校验并隔离演练'}).count(),1);
});

test('replacement-only preview requires acknowledgement and applies the reviewed policy',async t=>{
  const page=await pageFor(t,state([job()]));
  assert.equal(await applyForm(page).count(),1);
  await page.getByRole('combobox',{name:'冲突处理策略'}).selectOption('preserve');
  await applyForm(page).getByLabel('重新输入管理员密码').fill('test-password');
  await applyForm(page).getByRole('button').click();
  assert.equal((await page.evaluate(()=>window.calls)).filter(c=>c.url.endsWith('/sites-apply')).length,0);
  await applyForm(page).getByRole('checkbox').check();
  await applyForm(page).getByRole('button').click();
  await page.waitForFunction(()=>window.calls.some(c=>c.url.endsWith('/sites-apply')));
  assert.deepEqual((await page.evaluate(()=>window.calls)).find(c=>c.url.endsWith('/sites-apply')).body,
    {password:'test-password',confirm:true,target:'local-test',fingerprint:'manifest-fingerprint',
      stateHash:'review-state-hash',conflictPolicy:'prefer-backup',acknowledgeWarnings:true});
  assert.match(await page.locator('#root').innerText(),/实际新增 0.*替换 2/);
});

test('blocked preview exposes module counts, profile verification and warnings but cannot partially apply',async t=>{
  const blocked=structuredClone(review);
  blocked.preview.counts={...blocked.preview.counts,add:3,conflict:1};
  blocked.preview.blocked=true;
  const page=await pageFor(t,state([job({review:blocked})]));
  assert.equal(await applyForm(page).count(),0);
  const text=await page.locator('#root').innerText();
  assert.match(text,/不能提交/);
  assert.match(text,/个人资料/);
  assert.match(text,/测试甲/);
  assert.match(text,/测试乙/);
  assert.match(text,/头像已通过文件校验/);
  assert.match(text,/月度回忆/);
  assert.match(text,/notice-old/);
  const download=page.waitForEvent('download');
  await page.getByRole('button',{name:'下载完整预检报告'}).click();
  const report=JSON.parse(await readFile(await (await download).path(),'utf8'));
  assert.equal(report.review.conflictPolicy,'prefer-backup');
  assert.equal(report.review.preview.blocked,true);
  assert.equal(report.review.preview.items.length,5);
  assert.equal(report.review.preview.warnings[0].code,'SITES_HISTORICAL_MISSING_ENTRY');
});

test('all-skip preview explains no write and still offers a report',async t=>{
  const skipped=structuredClone(review);
  skipped.preview.counts={add:0,replace:0,skip:5,conflict:0,tombstone:0,unsupported:0};
  skipped.preview.items=skipped.preview.items.map(i=>({...i,action:'skip',reason:'ALREADY_IMPORTED'}));
  skipped.preview.modules.profile={...skipped.preview.counts,skip:2};
  skipped.preview.modules.notification={...skipped.preview.counts,skip:3};
  const page=await pageFor(t,state([job({review:skipped})]));
  assert.equal(await applyForm(page).count(),0);
  assert.match(await page.locator('#root').innerText(),/无需写入/);
  assert.equal(await page.getByRole('button',{name:'下载完整预检报告'}).count(),1);
  await page.setViewportSize({width:390,height:844});
  assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=window.innerWidth),true);
});
