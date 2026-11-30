import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import test from 'node:test';
import {assertSupportedSchema, validateSchema} from '../src/protocol/contracts.mjs';

const protocol = new URL('../../protocol/', import.meta.url);
const json = name => JSON.parse(readFileSync(new URL(name, protocol), 'utf8'));
const schemaNames = ['authentication','dashboard','devices','login-audit','deletion-audit','history','restore','management','password'];

test('ADMIN-01 manifest registers the management contracts and fixture group', () => {
  const manifest = json('contracts/manifest.json');
  for (const name of schemaNames) {
    const file = `admin/${name}.schema.json`;
    assert.ok(manifest.contracts.some(contract => contract.schema === file), file);
    assertSupportedSchema(json('contracts/' + file));
  }
  assert.ok(manifest.fixtures.includes('../fixtures/admin/console.json'));
});

test('ADMIN-01 fixture responses reference supported definitions and validate complete samples', () => {
  const {cases} = json('fixtures/admin/console.json');
  const ids = cases.map(scenario => scenario.fixtureId);
  assert.equal(new Set(ids).size, cases.length);
  for (const expected of ['admin-login','member-denied','pending-devices','bind-device','rebind-device',
    'revoke-device','security-failed-login','deletion-list','history-detail','history-version',
    'restore-preview','restore-confirmation-required','restore-commit','restore-replay']) {
    assert.ok(ids.includes(expected), expected);
  }
  for (const {fixtureId,request,expected} of cases) {
    assert.match(request.path,/^\/api\/(admin\/v1\/|v2\/device-auth\/complete$)/,fixtureId);
    const root = json(`contracts/admin/${expected.schema}.schema.json`);
    const definition = root.$defs[expected.definition];
    assert.ok(definition, fixtureId);
    if (expected.sample) assert.ok(validateSchema(definition,expected.sample,root), fixtureId);
  }
});

test('ADMIN-01 schemas reject extra credentials and require explicit restore confirmation', () => {
  const auth = json('contracts/admin/authentication.schema.json');
  const {session} = auth.$defs;
  const response = {role:'admin',adminId:'admin',csrfToken:'a'.repeat(64),expiresAt:'2026-11-11T01:00:00.000Z'};
  assert.equal(validateSchema(session,response,auth),true);
  assert.equal(validateSchema(session,{...response,token:'unexpected'},auth),false);
  const restore = json('contracts/admin/restore.schema.json');
  const commit = {operationId:'fixture-op',proof:'a.'+'b'.repeat(43),confirm:true,reason:'合成恢复'};
  assert.equal(validateSchema(restore.$defs.commitRequest,commit,restore),true);
  assert.equal(validateSchema(restore.$defs.commitRequest,{...commit,confirm:false},restore),false);
});
