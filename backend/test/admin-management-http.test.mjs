import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
import {execFileSync} from 'node:child_process';
import test from 'node:test';
import {seedCredentials} from '../src/auth/sessions.mjs';
import {migrateCatalogs} from '../src/db/migrations/014-catalog-admin.mjs';
import {migrateQuestions, questionTables, validQuestionBundle} from '../src/db/migrations/008-questions.mjs';
import {businessDate} from '../src/features/couple-contract.mjs';
import {executeQuestionCommand, readQuestions} from '../src/features/questions.mjs';
import {contractHttp, fixtureNow, roleDevice} from './support/arch-01-http.mjs';

const origin = 'https://admin.test';
const api = '/api/admin/v1';

async function fixture(t) {
  const password = 'synthetic-test-admin-password';
  const {db, request} = contractHttp(t, {schemaVersion: 20,
    services: {config: {adminOrigin: origin}, readQuestions, executeQuestionCommand}});
  seedCredentials(db, {admin: password, peng: 'synthetic-peng', ping: 'synthetic-ping'});
  migrateCatalogs(db);
  migrateQuestions(db);
  const login = await request('POST', api + '/login', {device: null, body: {password}, headers: {origin}});
  assert.equal(login.status, 200);
  const headers = {origin, cookie: login.headers['set-cookie'].split(';')[0], 'x-admin-csrf': login.body.csrfToken};
  const admin = (method, path, body, extra) => request(method, api + path, {
    device: null, body, headers: {...headers, ...extra},
  });
  return {db, request, admin};
}

const envelope = (expectedRevision, payload) => ({operationId: randomUUID(), expectedRevision, payload});

test('question import previews both duplicate scopes and retries atomically', async t => {
  const {db,admin,request}=await fixture(t);
  const catalog='/question-catalog';
  const path=catalog+'/import-preview?format=csv&threshold=0.7';
  const revision=(await admin('GET',catalog)).body.revision;
  const seed=await admin('PATCH',catalog,envelope(revision,{action:'create',text:'昨天一起看电影开心吗？',enabled:true}));
  assert.equal(seed.status,200);
  const csv=Buffer.from('题目,启用\r\n昨天　一起看电影 开心吗!,是\r\n昨天一起看电影很开心吗？,是\r\n周末想去哪座城市旅行？,否\r\n周末，想去哪座城市旅行,是\r\n,是\r\n');
  const headers={'content-type':'application/octet-stream'};
  assert.equal((await request('POST',api+path,{device:'device-a',body:csv,headers})).status,403);
  const preview=await admin('POST',path,csv,headers);
  assert.equal(preview.status,200);
  assert.deepEqual(preview.body.counts,{total:5,ready:1,exact:2,similar:1,error:1});
  assert.equal((await admin('GET',catalog)).body.revision,seed.body.revision);
  const payload={action:'import',rows:preview.body.raw,threshold:0.7,confirmedRows:[3]};
  const command=envelope(preview.body.revision,payload);
  db.exec("CREATE TRIGGER import_failure BEFORE INSERT ON couple_questions WHEN NEW.text LIKE '周末想去%' BEGIN SELECT RAISE(ABORT,'synthetic failure'); END;");
  assert.equal((await admin('PATCH',catalog,command)).status,503);
  assert.equal((await admin('GET',catalog)).body.revision,seed.body.revision);
  assert.equal(db.prepare("SELECT COUNT(*) count FROM couple_questions WHERE text LIKE '%很开心吗%' ").get().count,0);
  db.exec('DROP TRIGGER import_failure');
  const saved=await admin('PATCH',catalog,command);
  assert.equal(saved.status,200);
  assert.equal(saved.body.imported,2);
  assert.equal(saved.body.skipped,3);
  assert.equal((await admin('PATCH',catalog,command)).body.replayed,true);
  assert.equal((await admin('GET',catalog)).body.revision,seed.body.revision+1);
});

test('XLSX import accepts shared strings and booleans and rejects a broken archive', async t => {
  const {admin}=await fixture(t);
  const workbook=execFileSync('python3',['-c',String.raw`
import io, sys, zipfile
out=io.BytesIO()
ns='http://schemas.openxmlformats.org/spreadsheetml/2006/main'
rel='http://schemas.openxmlformats.org/officeDocument/2006/relationships'
with zipfile.ZipFile(out,'w',zipfile.ZIP_DEFLATED) as z:
 z.writestr('xl/workbook.xml',f'<workbook xmlns="{ns}" xmlns:r="{rel}"><sheets><sheet r:id="rId1"/></sheets></workbook>')
 z.writestr('xl/_rels/workbook.xml.rels','<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>')
 z.writestr('xl/sharedStrings.xml',f'<sst xmlns="{ns}"><si><t>题目</t></si><si><t>启用</t></si><si><t>一起观星需要带什么？</t></si></sst>')
 z.writestr('xl/worksheets/sheet1.xml',f'<worksheet xmlns="{ns}"><sheetData><row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c></row><row r="2"><c r="A2" t="s"><v>2</v></c><c r="B2" t="b"><v>0</v></c></row></sheetData></worksheet>')
sys.stdout.buffer.write(out.getvalue())
`]);
  const headers={'content-type':'application/octet-stream'};
  const path='/question-catalog/import-preview?format=xlsx&threshold=0.8';
  const preview=await admin('POST',path,workbook,headers);
  assert.equal(preview.status,200);
  assert.deepEqual(preview.body.items,[{row:2,text:'一起观星需要带什么？',enabled:false,status:'ready'}]);
  assert.equal((await admin('POST',path,workbook.subarray(0,20),headers)).body.code,'INVALID_QUESTION_FILE');
});

test('Web catalog writes retain stable IDs and enforce use, revision, replay and admin proof', async t => {
  const {db, request, admin} = await fixture(t);
  const path = '/catalogs';
  for (const device of [roleDevice('peng'), roleDevice('ping'), roleDevice('admin')]) {
    for (const [method, route] of [['GET', path], ['PUT', path], ['POST', '/sticker-uploads'],
      ['PATCH', '/question-catalog'], ['PUT', '/relationship-start']]) {
      assert.equal((await request(method, api + route, {device, body: {}})).status, 403);
    }
  }
  const first = await admin('GET', path);
  assert.equal(first.status, 200);
  const id = randomUUID();
  const create = envelope(first.body.revision, {kind: 'mood', action: 'create', id, label: '测试心情'});
  assert.equal((await admin('PUT', path, create, {'x-admin-csrf': 'invalid'})).body.code, 'ADMIN_CSRF_INVALID');
  assert.equal((await admin('PUT', path, create, {origin: 'https://other.test'})).body.code, 'ADMIN_ORIGIN_FORBIDDEN');
  const result = await admin('PUT', path, create);
  assert.equal(result.status, 200);
  assert.equal(result.body.revision, first.body.revision + 1);
  assert.equal((await admin('PUT', path, create)).body.replayed, true);
  assert.equal((await admin('PUT', path, {...create, payload: {...create.payload, label: '不同'}})).body.code, 'IDEMPOTENCY_MISMATCH');
  assert.equal((await admin('PUT', path, envelope(first.body.revision,
    {kind: 'mood', action: 'update', id, label: '旧修订'}))).body.code, 'REVISION_CONFLICT');
  const snapshot = JSON.stringify({entries: [{id: 'synthetic-history', mood: '原来的心情', moodOptionId: id}]});
  db.prepare('UPDATE diary SET payload=?').run(snapshot);
  const updated = await admin('PUT', path, envelope(result.body.revision,
    {kind: 'mood', action: 'update', id, label: '更改后', enabled: false}));
  assert.equal(updated.status, 200);
  assert.equal((await admin('PUT', path, envelope(updated.body.revision,
    {kind: 'mood', action: 'delete', id, confirm: '这个操作无法撤销。'}))).body.code, 'CATALOG_IN_USE');
  assert.equal(db.prepare('SELECT payload FROM diary').get().payload, snapshot);
  const mood = (await admin('GET', path)).body.moods.find(row => row.id === id);
  assert.deepEqual({label: mood.label, enabled: mood.enabled, canDelete: mood.canDelete},
    {label: '更改后', enabled: 0, canDelete: false});
});

test('Web question editing preserves IDs, the current assignment, and stored answers', async t => {
  const {db, admin} = await fixture(t);
  const path = '/question-catalog';
  const first = (await admin('GET', path)).body;
  const question = first.questions[0];
  const today = businessDate(fixtureNow);
  db.prepare('INSERT INTO daily_question_assignments VALUES (?,?,?,?,?,?,?,?,?)').run(
    'synthetic-day', today, question.id, first.cycleId, question.text, 'daily', null, '{}', 2);
  db.prepare('INSERT INTO question_answers VALUES (?,?,?,?,?,?,?,?)').run(
    'synthetic-answer', 'synthetic-day', 0, '原答案', 1, null, null, '{}');
  const assignment = db.prepare('SELECT * FROM daily_question_assignments').get();
  const answer = db.prepare('SELECT * FROM question_answers').get();
  const edit = envelope(first.revision, {action: 'update', questionId: question.id, text: '修改后的题目', enabled: false});
  const updated = await admin('PATCH', path, edit);
  assert.equal(updated.status, 200);
  assert.equal((await admin('PATCH', path, edit)).body.replayed, true);
  const created = await admin('PATCH', path, envelope(updated.body.revision, {action: 'create', text: '新增测试题', enabled: true}));
  assert.equal(created.status, 200);
  const current = (await admin('GET', path)).body;
  const ordered = current.questions.map(row => row.id).reverse();
  assert.equal((await admin('PATCH', path, envelope(current.revision,
    {action: 'reorder', ids: ordered.slice(1)}))).body.code, 'QUESTION_ORDER_CONFLICT');
  assert.equal((await admin('PATCH', path, envelope(current.revision, {action: 'reorder', ids: ordered}))).status, 200);
  const final = (await admin('GET', path)).body.questions;
  assert.deepEqual(final.map(row => row.id), ordered);
  assert.equal(final.find(row => row.id === question.id).text, '修改后的题目');
  assert.equal(final.find(row => row.id === question.id).enabled, false);
  assert.deepEqual(db.prepare('SELECT * FROM daily_question_assignments').get(), assignment);
  assert.deepEqual(db.prepare('SELECT * FROM question_answers').get(), answer);
  db.prepare('UPDATE couple_questions SET enabled=CASE WHEN id=? THEN 1 ELSE 0 END').run(question.id);
  assert.equal((await admin('PATCH', path, envelope(current.revision + 1,
    {action: 'update', questionId: question.id, enabled: false}))).status, 200);
  const disabled = (await admin('GET', path)).body;
  assert.deepEqual(disabled.enabledTexts, []);
  assert.equal(disabled.availableNewCount, 0);
  const bundle = Object.fromEntries(Object.entries(questionTables).map(([key, table]) =>
    [key, db.prepare('SELECT * FROM ' + table).all()]));
  assert.equal(validQuestionBundle(bundle), true);
});

test('Question appearances, missing legacy provenance and exhaustion use stored business dates', async t => {
  const {db, request, admin} = await fixture(t);
  const path = '/question-catalog';
  const catalog = (await admin('GET', path)).body;
  const used = catalog.questions[0], unverified = catalog.questions[1];
  const today = businessDate(fixtureNow);
  const recent = businessDate(fixtureNow - 86400000), old = businessDate(fixtureNow - 2 * 86400000);
  const unknown = businessDate(fixtureNow - 3 * 86400000);
  db.exec('UPDATE couple_questions SET enabled=0');
  const add = db.prepare('INSERT INTO couple_questions VALUES (?,?,?,?,?,?,?)');
  add.run('alias', used.text, 1, 10, null, null, '{}');
  add.run('missing', '原问题未保存', 0, 11, null, null, '{}');
  const assign = db.prepare('INSERT INTO daily_question_assignments VALUES (?,?,?,?,?,?,?,?,?)');
  for (const date of [recent, old]) assign.run('day:' + date, date, used.id, catalog.cycleId, used.text, 'daily', null, '{}', 1);
  assign.run('day:' + unknown, unknown, 'missing', catalog.cycleId, '原问题未保存', 'legacy-missing', null, '{}', 1);
  const answer = db.prepare('INSERT INTO question_answers VALUES (?,?,?,?,?,?,?,?)');
  for (const index of [0,1]) answer.run('answer-' + index, 'day:' + old, index, 'Synthetic answer ' + index, 1, null, null, '{}');

  const enableUsed = await admin('PATCH',path,envelope(catalog.revision,{action:'update',questionId:used.id,enabled:true}));
  assert.equal(enableUsed.status, 200);
  const before = (await admin('GET', path)).body;
  assert.equal(before.availableNewCount, 0);
  const questions = Object.fromEntries(before.questions.map(row => [row.id, row]));
  assert.deepEqual(questions[used.id].appearance, {status:'appeared', count:2, lastDate:recent});
  assert.equal(questions.alias.appearance.status, 'unknown');
  assert.equal(questions.alias.appearance.matchingCount, 2);
  assert.equal(questions[unverified.id].appearance.status, 'unknown');
  assert.equal(questions.missing.appearance.status, 'unknown');
  assert.equal(JSON.stringify(before).includes('Synthetic answer'), false);

  const routes = ['/api/v2/questions', '/api/v2/questions/today', '/api/v2/questions?date=' + today];
  for (const url of routes) {
    const reply = await request('GET', url, {device:roleDevice('ping')});
    assert.equal(reply.status, 200);
    assert.deepEqual(reply.body, {today, day:null, availability:'exhausted'});
  }
  const pengDevice = roleDevice('peng');
  const assignment = {...envelope(null,{date:today}), deviceId:pengDevice, datasetEpoch:'epoch'};
  const explicit = () => request('POST', '/api/v2/questions/assignments', {device:pengDevice, body:assignment});
  assert.equal((await explicit()).body.code, 'QUESTION_POOL_EXHAUSTED');
  assert.equal(db.prepare('SELECT COUNT(*) n FROM question_cycles').get().n, 1);
  assert.equal(db.prepare('SELECT 1 FROM daily_question_assignments WHERE date=?').get(today), undefined);

  const create = await admin('PATCH', path, envelope(before.revision, {action:'create',text:'真正的新题',enabled:true}));
  assert.equal(create.status, 200);
  const concurrent = await Promise.all([request('GET', routes[0]), request('GET', routes[1], {device:roleDevice('ping')}), explicit()]);
  assert.ok(concurrent.every(reply => reply.status === 200));
  assert.equal(concurrent[0].body.day.question, '真正的新题');
  assert.equal(concurrent[1].body.day.id, concurrent[0].body.day.id);
  assert.equal(concurrent[2].body.result.id, concurrent[0].body.day.id);
  const replay = (await explicit()).body;
  assert.equal(replay.replayed, true);
  assert.deepEqual(replay.result, concurrent[2].body.result);
  assert.equal(db.prepare('SELECT COUNT(*) n FROM daily_question_assignments WHERE date=?').get(today).n, 1);
  const after = (await admin('GET', path)).body;
  const added = after.questions.find(question => question.text === '真正的新题');
  assert.deepEqual(added.appearance, {status:'appeared', count:1, lastDate:today});
  assert.deepEqual((await request('GET','/api/v2/questions?date='+old)).body.day.answers,
    {'0':'Synthetic answer 0','1':'Synthetic answer 1'});
});

test('Duplicate question edits identify the existing question, including prior frozen wording', async t => {
  const {db, admin} = await fixture(t);
  const path = '/question-catalog';
  const initial = (await admin('GET', path)).body;
  const first = initial.questions[0], second = initial.questions[1];
  const date = businessDate(fixtureNow - 86400000);
  db.prepare('INSERT INTO daily_question_assignments VALUES (?,?,?,?,?,?,?,?,?)').run(
    'day:' + date,date,first.id,initial.cycleId,first.text,'daily',null,'{}',1);
  const edit = await admin('PATCH',path,envelope(initial.revision,{action:'update',questionId:first.id,text:'已用题修改后'}));
  assert.equal(edit.status, 200);
  const revision = edit.body.revision;
  for (const payload of [
    {action:'create',text:'  ' + first.text + '  ',enabled:true},
    {action:'update',questionId:second.id,text:'已用题修改后'},
  ]) {
    const duplicate = await admin('PATCH', path, envelope(revision,payload));
    assert.equal(duplicate.status, 409);
    assert.equal(duplicate.body.code, 'QUESTION_DUPLICATE');
    assert.equal(duplicate.body.question.id, first.id);
    assert.deepEqual(duplicate.body.question.appearance,{status:'appeared',count:1,lastDate:date});
  }
  const same = await admin('PATCH', path, envelope(revision,{action:'update',questionId:first.id,text:'  已用题修改后  '}));
  assert.equal(same.status, 200);
  assert.equal(db.prepare('SELECT question_snapshot FROM daily_question_assignments').get().question_snapshot, first.text);
});

test('Web relationship update is revision-checked and audited once without changing diary dates', async t => {
  const {db, admin} = await fixture(t);
  const path = '/relationship-start';
  const first = await admin('GET', path);
  assert.equal(first.status, 200);
  assert.deepEqual(first.body.profiles, [
    {role:'peng',name:null,avatarAssetId:null,revision:null},
    {role:'ping',name:null,avatarAssetId:null,revision:null},
  ]);
  db.prepare('INSERT INTO profiles VALUES (?,?,NULL,?,?)').run('peng','成员甲',1,Date.now());
  assert.equal((await admin('GET',path)).body.profiles[0].name,'成员甲');
  const originalDiary = db.prepare('SELECT * FROM diary').get();
  const command = envelope(first.body.revision, {date: '2024-02-29'});
  assert.equal((await admin('PUT', path, command)).status, 200);
  assert.equal((await admin('PUT', path, command)).body.replayed, true);
  assert.equal((await admin('GET', path)).body.date, command.payload.date);
  assert.equal((await admin('PUT', path, envelope(first.body.revision, {date: '2024-03-01'}))).body.code, 'REVISION_CONFLICT');
  assert.deepEqual(db.prepare('SELECT * FROM diary').get(), originalDiary);
  const rows = db.prepare("SELECT actor,target_type,operation_id FROM admin_audit_events WHERE event_type='RELATIONSHIP_START_UPDATED'").all();
  assert.deepEqual(rows.map(row => ({...row})), [{actor: 'admin', target_type: 'relationship', operation_id: command.operationId}]);
});
