import assert from 'node:assert/strict';
import {after, before, test} from 'node:test';
import {createServer} from 'node:http';
import {createRequire} from 'node:module';
import {readFile} from 'node:fs/promises';
import path from 'node:path';

const require = createRequire(import.meta.url);
const {chromium} = require(process.env.CODEX_PRIMARY_RUNTIME_NODE_MODULES
  ? path.join(process.env.CODEX_PRIMARY_RUNTIME_NODE_MODULES, 'playwright') : 'playwright');
const source = new URL('../src/', import.meta.url);
let server, browser, origin;

before(async () => {
  server = createServer(async (req, res) => {
    const file = /^\/admin\/([a-z-]+\.(?:mjs|css))$/.exec(req.url)?.[1]
      ?? (req.url === '/admin/' ? 'index.html' : null);
    if (!file) { res.writeHead(404).end(); return; }
    try {
      const mime = file.endsWith('.css') ? 'text/css' : file.endsWith('.mjs') ? 'text/javascript' : 'text/html';
      const bytes = await readFile(new URL(file, source));
      res.writeHead(200, {'content-type': mime + '; charset=utf-8'}).end(bytes);
    } catch { res.writeHead(404).end(); }
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  origin = 'http://127.0.0.1:' + server.address().port;
  browser = await chromium.launch({headless:true,executablePath:process.env.PLAYWRIGHT_CHROMIUM_EXECUTABLE});
});

after(async () => {
  await browser?.close();
  if (server) await new Promise(resolve => server.close(resolve));
});

const legacy = {versionName:'community-1',versionCode:1068,apkSizeBytes:26687667};
const candidate = {
  versionName:'community-2',versionCode:1069,packageName:'cn.heartdiary.m1.lab',apkSizeBytes:500,
  sha256:'a'.repeat(64),signerCertSha256:'b'.repeat(64),apkUrl:null,revision:1,status:'draft',
  releaseTitle:'心动日记 community-2',releaseNotes:'',minSupportedVersionCode:null,forceUpdate:false,
  requiresBackendUpdate:false,uploadedAt:'2026-11-21T12:00:00.000Z',publishedAt:null,publishedBy:null,
};

async function setup(t, {enabled=true,initial=[],failUpload=false}={}) {
  const page = await browser.newPage({viewport:{width:1280,height:900}});
  page.setDefaultTimeout(3000);
  t.after(() => page.close());
  const calls = [];
  let versions = structuredClone(initial);
  let latest = legacy;
  await page.route('**/api/admin/v1/**', async route => {
    const request = route.request();
    const routePath = new URL(request.url()).pathname.replace('/api/admin/v1','');
    const method = request.method();
    calls.push({path:routePath,method,body:request.postData()});
    const respond = (json,status=200) => route.fulfill({status,json});
    if (routePath === '/session') return respond({csrfToken:'isolated-browser-test'});
    if (routePath === '/relationship-start') return respond({profiles:[]});
    if (routePath === '/apk-versions' && method === 'GET') return respond({versions,latest,enabled});
    if (routePath === '/apk-versions' && method === 'POST') {
      if (failUpload) return respond({code:'APK_SIGNATURE_INVALID'},422);
      assert.equal(request.headers()['x-admin-csrf'],'isolated-browser-test');
      assert.equal(request.postDataBuffer().length,500);
      versions = [structuredClone(candidate)];
      return respond({version:versions[0]},201);
    }
    if (routePath.startsWith('/apk-versions/1069')) {
      const version = versions[0];
      const body = request.postDataJSON();
      assert.equal(body.revision,version.revision);
      if (method === 'PATCH') Object.assign(version,body);
      if (routePath.endsWith('/publish')) {
        version.status = 'published';
        version.apkUrl = origin + '/updates/android/stable/heart-diary-1069.apk';
        latest = version;
      }
      if (routePath.endsWith('/withdraw')) {
        version.status = 'withdrawn';
        version.apkUrl = null;
        latest = legacy;
      }
      version.revision++;
      return respond({version});
    }
    return respond({code:'NOT_FOUND'},404);
  });
  await page.goto(origin + '/admin/#apk-versions');
  await page.getByRole('heading',{name:'App 版本管理',exact:true}).waitFor();
  return {page,calls};
}

async function selectApk(page) {
  await page.getByLabel('选择 APK').setInputFiles({
    name:'synthetic.apk',mimeType:'application/vnd.android.package-archive',buffer:Buffer.alloc(500),
  });
  await page.getByRole('button',{name:'上传并校验 APK',exact:true}).click();
}

test('verified upload stays a draft until explicit publication; withdrawal restores the listed previous release',async t => {
  const {page,calls} = await setup(t);
  await page.getByRole('heading',{name:'当前线上版本'}).waitFor();
  assert.match(await page.locator('#apk-live').innerText(),/community-1/);
  await selectApk(page);
  await page.getByRole('button',{name:'查看 community-2'}).waitFor();
  assert.match(await page.locator('#apk-live').innerText(),/community-1/);
  await page.getByRole('button',{name:'查看 community-2'}).click();
  await page.getByLabel('更新说明').fill('隔离环境更新说明');
  await page.getByLabel('最低支持版本').fill('1068');
  await page.getByLabel('强制更新').check();
  await page.getByRole('button',{name:'保存版本设置'}).click();
  await page.getByRole('status').filter({hasText:'版本设置已保存'}).waitFor();
  await page.getByRole('button',{name:'发布版本'}).click();
  const confirm = page.getByRole('dialog');
  assert.match(await confirm.innerText(),/community-2/);
  assert.ok(!calls.some(call => call.path.endsWith('/publish')));
  await confirm.getByRole('button',{name:'确认发布'}).click();
  await page.getByRole('status').filter({hasText:'版本已发布'}).waitFor();
  assert.match(await page.locator('#apk-live').innerText(),/community-2/);
  assert.match(await page.locator('#apk-detail').innerText(),/最低支持版本\s+1069/);
  await page.getByRole('button',{name:'撤回版本'}).click();
  await page.getByRole('dialog').getByRole('button',{name:'确认撤回'}).click();
  await page.getByRole('status').filter({hasText:'版本已撤回'}).waitFor();
  assert.match(await page.locator('#apk-live').innerText(),/community-1/);
  assert.match(await page.locator('#apk-history').innerText(),/已撤回/);
});

test('rejected upload reports the verifier error and keeps stable and history unchanged',async t => {
  const {page} = await setup(t,{failUpload:true});
  await selectApk(page);
  await page.getByRole('alert').filter({hasText:'APK 签名无效'}).waitFor();
  assert.match(await page.locator('#apk-live').innerText(),/community-1/);
  assert.match(await page.locator('#apk-history').innerText(),/暂无托管版本/);
});

test('read-only branch shows current stable without exposing write controls',async t => {
  const {page} = await setup(t,{enabled:false});
  await page.getByText('当前环境未启用 APK 管理').waitFor();
  assert.match(await page.locator('#apk-live').innerText(),/community-1/);
  assert.equal(await page.getByLabel('选择 APK').count(),0);
});

test('editing backend compatibility blocks publish until settings are saved',async t => {
  const {page,calls} = await setup(t,{initial:[candidate]});
  await page.getByRole('button',{name:'查看 community-2'}).click();
  const publish = page.getByRole('button',{name:'发布版本'});
  await page.getByLabel('需要后端配套更新').check();
  assert.ok(await publish.isDisabled());
  await page.getByRole('button',{name:'保存版本设置'}).click();
  await page.getByText('此版本需要后端配套更新，独立发布已停用。').waitFor();
  assert.equal(await publish.count(),0);
  assert.ok(!calls.some(call=>call.path.endsWith('/publish')));
});
