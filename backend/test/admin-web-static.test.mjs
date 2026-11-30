import assert from 'node:assert/strict';
import test from 'node:test';
import {contractHttp} from './support/arch-01-http.mjs';

test('admin Web uses a restricted local asset map with same-origin CSP and no cache',async t => {
  const {request} = contractHttp(t,{schemaVersion:20,services:{config:{adminOrigin:'https://admin.test'}}});
  const landing = await request('GET','/admin/',{device:null});
  assert.equal(landing.status,200);
  assert.match(landing.headers['content-type'],/^text\/html/);
  assert.equal(landing.headers['cache-control'],'no-store');
  assert.match(landing.headers['content-security-policy'],/default-src 'none'/);
  assert.match(landing.headers['content-security-policy'],/frame-ancestors 'none'/);
  assert.match(landing.bytes.toString(),/心动日记/);
  for(const name of ['styles.css','app.mjs','api.mjs','dom.mjs','devices.mjs','history.mjs','management.mjs','sticker-batch.mjs','admin-account.mjs','location.mjs','member-names.mjs']) {
    const asset = await request('HEAD','/admin/'+name,{device:null});
    assert.equal(asset.status,200,name);
    assert.equal(asset.bytes.length,0);
    assert.ok(Number(asset.headers['content-length'])>0);
  }
  const redirect = await request('GET','/admin',{device:null});
  assert.equal(redirect.status,308);
  assert.equal(redirect.headers.location,'/admin/');
  assert.equal((await request('POST','/admin/',{device:null})).status,405);
  for(const path of ['/admin/%2fetc%2fpasswd','/admin/../backend/src/server.mjs','/admin/app.mjs?debug=1']) {
    assert.notEqual((await request('GET',path,{device:null})).status,200,path);
  }
});

test('admin Web and API default to unavailable without an explicit origin',async t => {
  const {request} = contractHttp(t,{schemaVersion:20});
  for(const path of ['/admin/','/api/admin/v1/session']) {
    assert.equal((await request('GET',path,{device:null})).status,404);
  }
});
