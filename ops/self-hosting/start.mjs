import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {checkInstance} from './initialize.mjs';

export function selfHostEnvironment(info, env = process.env) {
  checkInstance(info);
  if(info.executionProfile !== 'container') throw Error('LOCAL_TEST_DATA_NOT_DEPLOYABLE');
  if(env.HEART_DIARY_ORIGIN && env.HEART_DIARY_ORIGIN !== info.origin)
    throw Error('EXISTING_CONFIGURATION_MISMATCH');
  return {...env,M1_PUBLICATION_MODE:'managed',M1_ADMIN_ORIGIN:info.origin,M1_TEST_MODE:'0',
    HEART_DIARY_REQUIRE_DEVICE_BINDING:'1',HEART_DIARY_EXPECTED_INSTANCE:info.expectedInstance,
    HEART_DIARY_BACKUP_RECIPIENT:info.backupRecipient};
}

if(process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    const info = JSON.parse(fs.readFileSync('/configuration/instance.json',
      {encoding:'utf8',flag:fs.constants.O_RDONLY | fs.constants.O_NOFOLLOW}));
    Object.assign(process.env,selfHostEnvironment(info));
    await import('../../backend/src/ops/nas-start.mjs');
  } catch(error) {
    console.error(JSON.stringify({ready:false,code:/^[A-Z][A-Z_]+$/.test(error.message)?error.message:'SELF_HOST_STARTUP_FAILED'}));
    process.exitCode = 1;
  }
}
