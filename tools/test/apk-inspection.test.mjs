import assert from 'node:assert/strict';
import {execFile} from 'node:child_process';
import {promisify} from 'node:util';
import {fileURLToPath} from 'node:url';
import test from 'node:test';

const run=promisify(execFile);
const cli=fileURLToPath(new URL('../inspect-android-apk.mjs',import.meta.url));
test('inspection describes the administrator publication path without SDK or APK access',async()=>{
 const {stdout}=await run(process.execPath,[cli,'--help']);
 assert.match(stdout,/No files are written/);
 assert.match(stdout,/Publish through the administrator/);
});
test('inspection requires an explicit instance origin before looking at a local APK',async()=>{
 await assert.rejects(run(process.execPath,[cli,'--apk','absent.apk','--title','Test']),
  error=>error.code===1&&/INVALID_ARGUMENTS/.test(error.stderr));
 for(const origin of ['http://diary.example.com','https://user:pass@diary.example.com','https://diary.example.com/path']){
  await assert.rejects(run(process.execPath,[cli,'--apk','absent.apk','--title','Test','--base-url',origin]),
   error=>error.code===1&&/INVALID_HTTPS_ORIGIN/.test(error.stderr));
 }
});
test('inspection has no unauthenticated publish mode',async()=>{
 await assert.rejects(run(process.execPath,[cli,'--publish']),
  error=>error.code===1&&/ERR_PARSE_ARGS_UNKNOWN_OPTION/.test(error.stderr));
});
