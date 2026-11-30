import fs from 'node:fs';
import {checkInstance} from './initialize.mjs';
import {coldBackup} from '../../backend/src/ops/nas-cold-backup.mjs';

try {
  const info = checkInstance(JSON.parse(fs.readFileSync('/source/config/instance.json',
    {encoding:'utf8',flag:fs.constants.O_RDONLY | fs.constants.O_NOFOLLOW})));
  if(info.executionProfile !== 'container') throw Error('LOCAL_TEST_DATA_NOT_DEPLOYABLE');
  console.log(JSON.stringify(await coldBackup({...process.env,
    HEART_DIARY_EXPECTED_INSTANCE:info.expectedInstance,HEART_DIARY_BACKUP_RECIPIENT:info.backupRecipient})));
} catch(error) {
  console.error(JSON.stringify({ok:false,code:/^[A-Z][A-Z_]+$/.test(error.message)?error.message:'SELF_HOST_BACKUP_FAILED'}));
  process.exitCode = 1;
}
