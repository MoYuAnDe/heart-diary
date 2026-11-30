import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import test from 'node:test';
import {seedCredentials} from '../src/auth/sessions.mjs';
import {assertSupportedSchema, validateSchema} from '../src/protocol/contracts.mjs';
import {contractHttp, fixtureNow, roleDevice} from './support/arch-01-http.mjs';

const origin = 'https://admin.test';
const base = '/api/admin/v1';
const passwords = {admin:'fixture-admin-password', peng:'fixture-peng-password', ping:'fixture-ping-password'};
const replacement = '  Fixture replacement 密码  ';
const changeBody = {currentPassword:passwords.admin, newPassword:replacement, confirmPassword:replacement};

function fixture(t) {
  let at = fixtureNow;
  const {db,request} = contractHttp(t,{schemaVersion:20, now:() => at, services:{config:{adminOrigin:origin}}});
  seedCredentials(db,passwords);
  const logIn = password => request('POST',base+'/login',{device:null, headers:{origin}, body:{password}});
  async function browser(password = passwords.admin) {
    const reply = await logIn(password);
    assert.equal(reply.status,200);
    const headers = {origin, cookie:reply.headers['set-cookie'].split(';')[0], 'x-admin-csrf':reply.body.csrfToken};
    return {
      session:() => request('GET',base+'/session',{device:null,headers}),
      change:(body = changeBody, options = {}) => request('POST',base+'/password',{
        device:options.device ?? null, body, headers:{...headers,...options.headers},
      }),
    };
  }
  return {db,request,logIn,browser,advance:ms => {at += ms;}};
}

test('administrator password change commits once, expires Web and legacy admin sessions, and preserves App device bindings', async t => {
  const f = fixture(t);
  const browser = await f.browser();
  const other = await f.browser();
  const devices = f.db.prepare('SELECT * FROM devices ORDER BY device_id');
  const installations = f.db.prepare('SELECT * FROM auth_installations ORDER BY installation_id');
  const deviceState = devices.all();
  const installationState = installations.all();
  const roleState = f.db.prepare("SELECT role,kdf_params,password_hash FROM credentials WHERE role!='admin' ORDER BY role");
  const ordinaryCredentials = JSON.stringify(roleState.all());
  for (let attempt = 0; attempt < 5; attempt++) {
    assert.equal((await f.logIn('fixture-incorrect-login')).status,401);
  }
  assert.equal((await f.logIn(passwords.admin)).status,429);

  const replies = await Promise.all([browser.change(),other.change()]);
  assert.deepEqual(replies.map(reply => reply.status).sort(),[200,401]);
  const changed = replies.find(reply => reply.status===200);
  assert.deepEqual(changed.body,{changed:true,reauthenticationRequired:true});
  assert.equal(changed.headers['cache-control'],'no-store');
  assert.equal(changed.headers['set-cookie'],
    '__Secure-heartdiary-admin=; Path=/api/admin/v1/; Secure; HttpOnly; SameSite=Strict; Max-Age=0');
  assert.equal((await browser.session()).status,401);
  assert.equal((await other.session()).status,401);
  assert.deepEqual(f.db.prepare('SELECT DISTINCT revoked_at FROM admin_web_sessions').all().map(row => row.revoked_at),[fixtureNow]);

  for (const role of ['admin','peng','ping']) {
    const reply = await f.request('GET','/api/v1/entries',{device:roleDevice(role)});
    assert.equal(reply.status,role==='admin' ? 401 : 200,role);
  }
  assert.deepEqual(devices.all(),deviceState);
  assert.deepEqual(installations.all(),installationState);
  assert.ok(JSON.stringify(roleState.all())===ordinaryCredentials,'ordinary role credentials are unchanged');
  assert.equal((await f.logIn(passwords.admin)).status,401);
  const next = await f.browser(replacement);
  assert.equal((await next.session()).status,200);

  const events = f.db.prepare("SELECT * FROM admin_audit_events WHERE event_type='ADMIN_PASSWORD_CHANGED' AND result='success'").all();
  assert.equal(events.length,1);
  assert.equal(events[0].actor,'admin');
  assert.equal(events[0].owner,'admin');
  assert.deepEqual(JSON.parse(events[0].after_json),{revokedSessionCount:3});
  assert.ok(!JSON.stringify(events).includes('fixture-admin-password') && !JSON.stringify(events).includes(replacement));

  const schema = JSON.parse(readFileSync(new URL('../../protocol/contracts/admin/password.schema.json',import.meta.url),'utf8'));
  assertSupportedSchema(schema);
  assert.ok(validateSchema(schema.$defs.changeRequest,changeBody,schema));
  assert.ok(validateSchema(schema,changed.body,schema));
});

test('administrator password change rejects invalid authorization and input while preserving the current session', async t => {
  const f = fixture(t);
  const browser = await f.browser();
  const check = (reply,status,code) => {
    assert.equal(reply.status,status);
    assert.deepEqual(reply.body,{code});
    assert.equal(reply.headers['set-cookie'],undefined);
  };

  check(await f.request('POST',base+'/password',{device:null,headers:{origin},body:changeBody}),401,'ADMIN_UNAUTHENTICATED');
  check(await browser.change(changeBody,{device:roleDevice('admin')}),403,'FORBIDDEN');
  check(await browser.change(changeBody,{headers:{origin:'https://foreign.test'}}),403,'ADMIN_ORIGIN_FORBIDDEN');
  check(await browser.change(changeBody,{headers:{'x-admin-csrf':undefined}}),403,'ADMIN_CSRF_INVALID');
  check(await browser.change({...changeBody,targetRole:'peng'}),400,'INVALID_SECURITY_REQUEST');
  for (const invalid of ['short','😀'.repeat(129)]) {
    check(await browser.change({...changeBody,newPassword:invalid,confirmPassword:invalid}),400,'INVALID_NEW_PASSWORD');
  }
  check(await browser.change({...changeBody,confirmPassword:'different'}),400,'PASSWORD_MISMATCH');
  for (const existing of Object.values(passwords)) {
    check(await browser.change({...changeBody,newPassword:existing,confirmPassword:existing}),400,'PASSWORD_REUSED');
  }
  assert.equal((await browser.session()).status,200);
  assert.equal((await f.logIn(passwords.admin)).status,200);
});

test('incorrect current password attempts are audited and throttled across administrator browsers', async t => {
  const f = fixture(t);
  const browsers = [await f.browser(),await f.browser()];
  const wrong = 'fixture-incorrect-current-password';
  for (let attempt = 0; attempt < 5; attempt++) {
    const reply = await browsers[attempt%2].change({...changeBody,currentPassword:wrong});
    assert.equal(reply.status,403);
    assert.deepEqual(reply.body,{code:'CURRENT_PASSWORD_INVALID'});
    assert.equal(reply.headers['set-cookie'],undefined);
  }
  const throttled = await browsers[1].change();
  assert.equal(throttled.status,429);
  assert.deepEqual(throttled.body,{code:'LOGIN_THROTTLED'});
  assert.equal(throttled.headers['set-cookie'],undefined);
  assert.equal((await browsers[0].session()).status,200);
  assert.equal((await browsers[1].session()).status,200);

  const events = f.db.prepare("SELECT * FROM admin_audit_events WHERE event_type='ADMIN_PASSWORD_CHANGED' AND result='failure' ORDER BY seq").all();
  assert.deepEqual(events.map(event => event.reason_code),[...Array(5).fill('CURRENT_PASSWORD_INVALID'),'LOGIN_THROTTLED']);
  const eventText = JSON.stringify(events);
  assert.ok(!eventText.includes(wrong) && !eventText.includes(replacement));
  f.advance(60_000);
  assert.equal((await browsers[0].change()).status,200);
});

test('an audit write failure rolls back the password and both kinds of administrator sessions', async t => {
  const f = fixture(t);
  const browser = await f.browser();
  f.db.exec(`CREATE TRIGGER reject_password_audit BEFORE INSERT ON admin_audit_events
    WHEN NEW.event_type='ADMIN_PASSWORD_CHANGED' AND NEW.result='success'
    BEGIN SELECT RAISE(ABORT,'fixture audit failure'); END`);

  const reply = await browser.change();
  assert.equal(reply.status,503);
  assert.equal(reply.headers['set-cookie'],undefined);
  assert.equal((await browser.session()).status,200);
  assert.equal((await f.request('GET','/api/v1/entries',{device:roleDevice('admin')})).status,200);
  assert.equal((await f.logIn(replacement)).status,401);
  assert.equal((await f.logIn(passwords.admin)).status,200);
  assert.equal(f.db.prepare("SELECT count(*) AS n FROM admin_audit_events WHERE event_type='ADMIN_PASSWORD_CHANGED' AND result='success'").get().n,0);
});
