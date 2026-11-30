import assert from 'node:assert/strict';
import test from 'node:test';
import {memberOptions, memberRoles, roleName, setMemberProfiles} from '../src/member-names.mjs';

test('member names change display labels without changing binding and filter identities', () => {
  setMemberProfiles([{role:'peng',name:'  小林  '},{role:'ping',name:'小周'}]);
  assert.deepEqual(memberOptions(), [['peng','小林'],['ping','小周']]);
  assert.equal(roleName('admin'), '管理员');
  setMemberProfiles([{role:'peng',name:'同名'},{role:'ping',name:'同名'}]);
  assert.deepEqual(memberOptions(), [['peng','同名'],['ping','同名']]);
  assert.deepEqual(memberRoles, ['peng','ping']);
});

test('missing and empty profile data restore neutral labels instead of keeping stale names', () => {
  setMemberProfiles([{role:'peng',name:'原姓名'},{role:'ping',name:'原姓名'}]);
  setMemberProfiles([{role:'peng',name:' '},{role:'ping',name:null}]);
  assert.deepEqual(memberOptions(), [['peng','成员一'],['ping','成员二']]);
  setMemberProfiles([{role:'ping',name:'新姓名'}]);
  assert.deepEqual(memberOptions(), [['peng','成员一'],['ping','新姓名']]);
  setMemberProfiles(undefined);
  assert.deepEqual(memberOptions(), [['peng','成员一'],['ping','成员二']]);
});

test('unexpected roles cannot replace admin or inherited object properties', () => {
  setMemberProfiles([null,{role:'admin',name:'冒充管理员'},{role:'__proto__',name:'无效'},
    {role:'constructor',name:'无效'},{role:'peng',name:123}]);
  assert.equal(roleName('admin'), '管理员');
  assert.equal(roleName('__proto__'), '未记录');
  assert.equal(roleName('constructor',null), null);
  assert.equal(roleName(undefined), '未记录');
  assert.deepEqual(memberOptions(), [['peng','成员一'],['ping','成员二']]);
});
