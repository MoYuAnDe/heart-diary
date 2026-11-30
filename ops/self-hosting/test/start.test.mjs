import assert from 'node:assert/strict';
import {createHash} from 'node:crypto';
import test from 'node:test';
import {selfHostEnvironment} from '../start.mjs';

const info={format:1,application:'heart-diary-community',state:'ready',executionProfile:'container',
  schemaVersion:28,origin:'https://diary.example.com',dataRootId:'root-test',datasetEpoch:'epoch-test',authGeneration:'auth-test',
  expectedInstance:createHash('sha256').update('heartdiary-data-instance:epoch-test').digest('hex').slice(0,12),
  backupRecipient:'age1qyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqszqgpqyqs3290gq',backupIdentity:'externally-held'};

test('startup derives only this instance identity and requires device binding',()=>{
  const env=selfHostEnvironment(info,{HEART_DIARY_ORIGIN:info.origin,M1_TEST_MODE:'1',
    HEART_DIARY_REQUIRE_DEVICE_BINDING:'0',HEART_DIARY_ANDROID_SIGNER_SHA256:'a'.repeat(64)});
  assert.equal(env.M1_ADMIN_ORIGIN,'https://diary.example.com');
  assert.equal(env.HEART_DIARY_EXPECTED_INSTANCE,info.expectedInstance);
  assert.equal(env.HEART_DIARY_BACKUP_RECIPIENT,info.backupRecipient);
  assert.equal(env.HEART_DIARY_REQUIRE_DEVICE_BINDING,'1');
  assert.equal(env.M1_TEST_MODE,'0');
  assert.equal(env.HEART_DIARY_ANDROID_SIGNER_SHA256,'a'.repeat(64));
});

test('startup refuses origin drift, local-test instances and a forged instance identity',()=>{
  assert.throws(()=>selfHostEnvironment(info,{HEART_DIARY_ORIGIN:'https://other.example.com'}),
    {message:'EXISTING_CONFIGURATION_MISMATCH'});
  assert.throws(()=>selfHostEnvironment({...info,executionProfile:'local-test'},{}),
    {message:'LOCAL_TEST_DATA_NOT_DEPLOYABLE'});
  assert.throws(()=>selfHostEnvironment({...info,expectedInstance:'0'.repeat(12)},{}),
    {message:'INSTANCE_CONFIGURATION_INVALID'});
});
