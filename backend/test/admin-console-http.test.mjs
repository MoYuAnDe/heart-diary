import assert from 'node:assert/strict';
import {generateKeyPairSync, randomUUID, sign} from 'node:crypto';
import {readFileSync} from 'node:fs';
import test from 'node:test';
import {seedCredentials} from '../src/auth/sessions.mjs';
import {validateSchema} from '../src/protocol/contracts.mjs';
import {contractHttp, fixtureNow, roleDevice} from './support/arch-01-http.mjs';

const origin = 'https://admin.test';
const adminBase = '/api/admin/v1';
const deviceBase = '/api/v2/device-auth';
const protocol = new URL('../../protocol/', import.meta.url);
const json = name => JSON.parse(readFileSync(new URL(name,protocol), 'utf8'));
const cases = new Map(json('fixtures/admin/console.json').cases.map(scenario => [scenario.fixtureId,scenario]));
const passwords = {admin:'synthetic-admin-password',peng:'synthetic-peng-password',ping:'synthetic-ping-password'};

test('Web-enabled Schema 20 requires browser authorization for legacy installation commands', async t => {
  const {db,request} = contractHttp(t,{schemaVersion:20,services:{config:{adminOrigin:origin}}});
  seedCredentials(db,passwords);
  const response = await request('POST','/api/v2/account-security/bind-installation',{
    device:roleDevice('admin'),body:{installationId:'install-device-a',expectedBindingGeneration:0,
      adminPassword:passwords.admin,targetRole:'ping'},
  });
  assert.equal(response.status,403);
  assert.equal(response.body.code,'ADMIN_WEB_REQUIRED');
  assert.equal(db.prepare("SELECT binding_generation FROM auth_installations WHERE installation_id='install-device-a'").get().binding_generation,0);
});

test('a runtime without the Web origin preserves the legacy installation route', async t => {
  const {db,request} = contractHttp(t,{schemaVersion:20});
  seedCredentials(db,passwords);
  const response = await request('POST','/api/v2/account-security/bind-installation',{
    device:roleDevice('admin'),body:{installationId:'install-device-a',expectedBindingGeneration:0,
      adminPassword:passwords.admin,targetRole:'ping'},
  });
  assert.equal(response.status,200);
  assert.equal(response.body.role,'ping');
  assert.equal(response.body.bindingGeneration,1);
});

function substitute(value,variables) {
  if (typeof value === 'string') return value.replace(/\$([A-Za-z][A-Za-z0-9]*)/g,(_,name) => {
    assert.ok(Object.hasOwn(variables,name), `Fixture variable ${name}`);
    return variables[name];
  });
  if (Array.isArray(value)) return value.map(field => substitute(field,variables));
  if (value && typeof value === 'object') return Object.fromEntries(
    Object.entries(value).map(([key,field]) => [key,substitute(field,variables)]));
  return value;
}

function fixture(t,executed) {
  let at = fixtureNow;
  const {db,request} = contractHttp(t,{
    schemaVersion:20, now:() => at, services:{config:{adminOrigin:origin}},
  });
  seedCredentials(db,passwords);
  const variables = {adminPassword:passwords.admin,memberPassword:passwords.peng};
  let cookie,csrf;
  async function adminRequest(method,path,{body,headers={}}={}) {
    return request(method,adminBase+path,{device:null,body,headers:{
      origin,cookie,'x-admin-csrf':csrf,...headers,
    }});
  }
  async function run(id,overrides={}) {
    const scenario = cases.get(id);
    assert.ok(scenario,id);
    const {method,path,body,headers} = substitute(scenario.request,variables);
    const auth = scenario.auth;
    if (auth==='admin') assert.ok(cookie,'fixture requires an active admin cookie');
    const device = auth==='member' ? roleDevice() : auth==='mobile-admin' ? roleDevice('admin') : null;
    const response = await request(method,path,{
      device,body,headers:{...(path.startsWith(adminBase) && {origin}),
        ...(auth==='admin' && {cookie,'x-admin-csrf':csrf}),...headers,...overrides},
    });
    const {status,schema,definition,body:expectedBody} = scenario.expected;
    assert.equal(response.status,status,`${id}: ${JSON.stringify(response.body)}`);
    const contract = json(`contracts/admin/${schema}.schema.json`);
    assert.ok(validateSchema(contract.$defs[definition],response.body,contract),
      `${id} violates ${schema}.${definition}: ${JSON.stringify(response.body)}`);
    if (expectedBody) for (const [key,value] of Object.entries(expectedBody)) {
      assert.deepEqual(response.body[key],value,`${id}.${key}`);
    }
    if (path.startsWith(adminBase)) {
      assert.equal(response.headers['cache-control'],'no-store',id);
      assert.equal(response.headers['x-content-type-options'],'nosniff',id);
    }
    if (id==='admin-login') {
      const cookieHeader = response.headers['set-cookie'];
      assert.match(cookieHeader,/^__Secure-heartdiary-admin=[a-f0-9]{64};/);
      assert.match(cookieHeader,/; Secure; HttpOnly; SameSite=Strict;/);
      cookie = cookieHeader.split(';')[0];
      csrf = response.body.csrfToken;
    }
    executed.add(id);
    return response.body;
  }
  return {db,request,run,adminRequest,variables,advance:ms => {at+=ms;}};
}

function phone(f, name) {
  const {publicKey,privateKey} = generateKeyPairSync('ec',{namedCurve:'prime256v1'});
  const installationId = randomUUID();
  async function challenge(purpose) {
    const body = {installationId,purpose};
    if (purpose==='register') Object.assign(body,{
      publicKey:publicKey.export({type:'spki',format:'der'}).toString('base64'),deviceName:name,
    });
    const reply = await f.request('POST',deviceBase+'/challenge',{device:null,body});
    assert.equal(reply.status,200,JSON.stringify(reply.body));
    return {challengeId:reply.body.challengeId,
      signature:sign('sha256',Buffer.from(reply.body.payload,'base64'),privateKey).toString('base64')};
  }
  async function prove(purpose,headers={}) {
    const body = await challenge(purpose);
    return f.request('POST',deviceBase+'/complete',{device:null,body,headers});
  }
  return {installationId,challenge,prove};
}

async function writeEntry(f,id,text,{role='peng',revision=null,orderRevision=0}={}) {
  const deviceId = roleDevice(role);
  const body = {apiVersion:2,operationId:randomUUID(),deviceId,datasetEpoch:'epoch',expectedRevision:revision,
    payload:{entryId:id,date:'2026-11-11',time:'19:30',text,why:'完整缘由',mood:null,moodOptionId:null,
      stickerId:null,favorite:false,memorial:false,photos:[],expectedOrderRevision:orderRevision}};
  const reply = await f.request('PUT','/api/v2/entries/'+id,{body,device:deviceId});
  assert.equal(reply.status,200,JSON.stringify(reply.body));
  return reply.body.result;
}

test('shared ADMIN-01 fixtures execute the real Schema 20 HTTP handler',async t => {
  const executed = new Set();
  await t.test('Web auth, Origin and CSRF enforcement, expiry and dashboard',async t => {
    const f = fixture(t,executed);
    await f.run('member-login-denied');
    await f.run('member-denied');
    await f.run('app-admin-denied');
    await f.run('admin-login-failure');
    const login = await f.run('admin-login');
    const session = await f.run('admin-session');
    assert.equal(session.csrfToken,login.csrfToken);
    const dashboard = await f.run('dashboard');
    assert.deepEqual(dashboard.accounts.map(account => account.role),['peng','ping']);
    assert.equal(dashboard.backup,null);
    assert.equal(dashboard.stableAndroid,null);
    const success = await f.run('security-successful-login');
    assert.ok(success.events.some(event => event.actor==='admin'));
    const failure = await f.run('security-failed-login');
    assert.ok(failure.events.some(event => event.reasonCode==='INVALID_ADMIN_LOGIN'));
    assert.equal((await f.adminRequest('POST','/logout',{headers:{origin:'https://other.test'}})).body.code,'ADMIN_ORIGIN_FORBIDDEN');
    assert.equal((await f.adminRequest('POST','/logout',{headers:{'x-admin-csrf':'bad'}})).body.code,'ADMIN_CSRF_INVALID');
    f.advance(60 * 60 * 1000);
    assert.equal((await f.adminRequest('GET','/session')).status,401);
    await f.run('admin-login');
    await f.run('admin-logout');
    assert.equal((await f.adminRequest('GET','/session')).status,401);
  });

  await t.test('signed device proofs, pairing expiry, binding, rebind and revocation',async t => {
    const f = fixture(t,executed);
    await f.run('admin-login');
    const first = phone(f,'合成手机一');
    const second = phone(f,'合成手机二');
    Object.assign(f.variables,await first.challenge('register'),{pendingInstallationId:first.installationId});
    const pending = await f.run('pending-proof-pairing',{'x-device-model':'合成机型','x-android-version':'15','x-app-version':'1052'});
    assert.equal(pending.installationId,first.installationId);
    const {devices} = await f.run('pending-devices');
    assert.equal(devices[0].installationId,first.installationId);
    assert.equal(devices[0].deviceModel,'合成机型');
    assert.equal(devices[0].pairingValid,true);
    assert.ok(!Object.hasOwn(devices[0],'pairingCode'));
    const bindPath = `/devices/${first.installationId}/bind`;
    const bindBody = {targetRole:'peng',expectedBindingGeneration:0,pairingCode:pending.pairingCode};
    f.advance(Date.parse(pending.pairingExpiresAt)-fixtureNow);
    assert.deepEqual((await f.adminRequest('POST',bindPath,{body:bindBody})).body,{code:'DEVICE_PAIRING_EXPIRED'});
    const refreshed = await first.prove('session',{'x-device-pairing':'refresh'});
    assert.equal(refreshed.status,200);
    f.variables.pairingCode = refreshed.body.pairingCode;
    assert.equal((await f.run('bind-device')).device.role,'peng');
    assert.equal((await f.adminRequest('POST',bindPath,{body:{...bindBody,pairingCode:f.variables.pairingCode}})).status,409);
    const other = await second.prove('register',{'x-device-pairing':'refresh'});
    assert.equal(other.status,200);
    Object.assign(f.variables,{otherPendingInstallationId:second.installationId,otherPairingCode:other.body.pairingCode});
    assert.equal((await f.run('bind-other-role')).device.role,'ping');

    const existing = await first.prove('session');
    assert.equal(existing.body.role,'peng');
    const {device} = await f.run('rebind-device');
    assert.equal(device.role,'ping');
    const mobileGet = token => f.request('GET',deviceBase+'/session',{device:null,headers:{authorization:`Bearer ${token}`}});
    assert.equal((await mobileGet(existing.body.token)).status,401);
    const latest = await first.prove('session');
    assert.equal(latest.body.role,'ping');
    assert.equal((await f.run('revoke-device')).device.state,'revoked');
    assert.equal((await mobileGet(latest.body.token)).status,401);
    const history = await f.adminRequest('GET',`/devices/${first.installationId}/history`);
    assert.equal(history.status,200);
    for (const type of ['DEVICE_BOUND','DEVICE_REBOUND','DEVICE_REVOKED']) {
      assert.ok(history.body.events.some(event => event.eventType===type && event.result==='success'),type);
    }
  });

  await t.test('real mobile writes feed admin history, deletion audit and idempotent restore',async t => {
    const f = fixture(t,executed);
    const entryId = 'fixture-admin-history';
    const deletedEntryId = 'fixture-admin-trash';
    const first = await writeEntry(f,entryId,'合成日记旧版');
    const second = await writeEntry(f,entryId,'合成日记现版',{revision:first.revision,orderRevision:first.orderRevision});
    await writeEntry(f,'fixture-partner','另一位成员的合成正文',{role:'ping'});
    const toDelete = await writeEntry(f,deletedEntryId,'待恢复的合成正文');
    const deleted = await f.request('DELETE','/api/v1/entries/'+deletedEntryId,{
      device:roleDevice(),body:{operationId:'fixture-delete',deviceId:roleDevice(),datasetEpoch:'epoch',
        expectedRevision:toDelete.revision,payload:{entryId:deletedEntryId}},
    });
    assert.equal(deleted.status,200,JSON.stringify(deleted.body));
    Object.assign(f.variables,{entryId,deletedEntryId});
    await f.run('admin-login');
    const list = await f.run('history-list');
    assert.equal(list.items[0].owner,'peng');
    assert.equal(Object.hasOwn(list.items[0],'content'),false);
    const detail = await f.run('history-detail');
    assert.equal(detail.current.content.text,'合成日记现版');
    assert.equal(detail.versions.length,1);
    f.variables.versionId = detail.versions[0].versionId;
    const historical = await f.run('history-version');
    assert.equal(historical.version.content.text,'合成日记旧版');
    const comparison = await f.run('history-compare');
    assert.deepEqual(comparison.differences.find(diff => diff.field==='text'),
      {field:'text',before:'合成日记旧版',after:'合成日记现版'});
    const deletions = await f.run('deletion-list');
    assert.ok(deletions.events.some(event => event.targetId===deletedEntryId && event.source==='audit' &&
      event.operationId==='fixture-delete' && event.owner==='peng' && event.recoverable));
    const trashPreview = await f.run('restore-trash-preview');
    assert.equal(trashPreview.after.content.text,'待恢复的合成正文');
    const trashCommit = await f.adminRequest('POST','/restores/commit',{body:{
      operationId:trashPreview.operationId,proof:trashPreview.proof,confirm:true,reason:'恢复合成回收站记录',
    }});
    assert.equal(trashCommit.status,200,JSON.stringify(trashCommit.body));
    assert.equal(trashCommit.body.owner,'peng');
    const restoredTrash = await f.adminRequest('GET',`/history/entry/${deletedEntryId}`);
    assert.equal(restoredTrash.body.record.state,'active');
    assert.equal(restoredTrash.body.current.content.text,'待恢复的合成正文');
    const preview = await f.run('restore-preview');
    assert.equal(preview.before.content.text,'合成日记现版');
    assert.equal(preview.after.content.text,'合成日记旧版');
    Object.assign(f.variables,{operationId:preview.operationId,proof:preview.proof});
    await f.run('restore-confirmation-required');
    const commit = await f.run('restore-commit');
    assert.equal(commit.revision,second.revision+1);
    assert.equal(commit.restoredFrom,f.variables.versionId);
    const replay = await f.run('restore-replay');
    assert.deepEqual(replay,{...commit,replayed:true});
    const restored = await f.run('history-detail');
    assert.equal(restored.current.content.text,'合成日记旧版');
    assert.ok(restored.versions.some(version => version.versionId===f.variables.versionId));
    const expired = await f.run('restore-preview');
    f.advance(expired.expiresAt-fixtureNow);
    const late = await f.adminRequest('POST','/restores/commit',{body:{
      operationId:expired.operationId,proof:expired.proof,confirm:true,reason:'合成过期预览',
    }});
    assert.equal(late.status,409);
    assert.deepEqual(late.body,{code:'RESTORE_PREVIEW_EXPIRED'});
  });
  assert.deepEqual([...executed].sort(),[...cases.keys()].sort(),'all shared admin fixtures exercised');
});
