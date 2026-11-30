import {execFile} from 'node:child_process';
import {createHash} from 'node:crypto';
import {access} from 'node:fs/promises';
import {join} from 'node:path';
import {promisify} from 'node:util';
import {androidPackage, validAndroidSigner, maxApkBytes, openReleaseFile} from './android.mjs';

const run = promisify(execFile);
const appBinary = name => name + (process.platform === 'win32' ? '.exe' : '');
export const releaseError = code => Object.assign(new Error(code),{releaseCode:code});

export async function fingerprintApk(path) {
  const {handle,stat} = await openReleaseFile(path,maxApkBytes);
  try {
    const hash = createHash('sha256');
    let size = 0;
    for await (const bytes of handle.createReadStream({autoClose:false})) {
      size += bytes.length;
      if (size > stat.size) throw releaseError('APK_CHANGED');
      hash.update(bytes);
    }
    if (size !== stat.size) throw releaseError('APK_CHANGED');
    return {apkSizeBytes:size,sha256:hash.digest('hex')};
  } finally { await handle.close(); }
}

async function invoke(executable,args,errorCode) {
  try {
    return (await run(executable,args,{windowsHide:true,timeout:60000,maxBuffer:1024*1024})).stdout;
  } catch (error) {
    if (typeof error.code === 'string' && ['ENOENT','EACCES','ENOEXEC','EPERM'].includes(error.code)) {
      throw releaseError('APK_VERIFIER_UNAVAILABLE');
    }
    throw releaseError(errorCode);
  }
}

export async function describeApk(apk,buildTools) {
  if (!buildTools) throw releaseError('APK_VERIFIER_UNAVAILABLE');
  const signer = join(buildTools,'lib','apksigner.jar');
  const badgingTool = join(buildTools,appBinary('aapt2'));
  try { await Promise.all([access(signer),access(badgingTool)]); }
  catch { throw releaseError('APK_VERIFIER_UNAVAILABLE'); }

  const checksum = await fingerprintApk(apk);
  const java = process.env.JAVA_HOME ? join(process.env.JAVA_HOME,'bin',appBinary('java')) : appBinary('java');
  const certificate = await invoke(java,['-Duser.language=en','-Duser.country=US','-jar',signer,
    'verify','--verbose','--print-certs',apk],'APK_SIGNATURE_INVALID');
  const certs = [...certificate.matchAll(/^Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]{64})\s*$/gm)];
  if (!/^Number of signers: 1\s*$/m.test(certificate) ||
      !/^Verified using v(?:2|3(?:\.1)?) scheme[^\r\n]*: true\s*$/m.test(certificate) ||
      certs.length !== 1 || !validAndroidSigner(certs[0][1].toLowerCase())) throw releaseError('APK_SIGNER_MISMATCH');

  const badging = await invoke(badgingTool,['dump','badging',apk],'APK_METADATA_INVALID');
  const packageLine = badging.split(/\r?\n/,1)[0];
  const parsed = /^package: name='([^']+)' versionCode='([1-9][0-9]*)' versionName='([^']+)'(?:\s|$)/.exec(packageLine);
  if (!parsed || parsed[1] !== androidPackage || /(?:^|\s)split='[^']+'/.test(packageLine) ||
      /^uses-split:/m.test(badging)) throw releaseError('APK_METADATA_INVALID');
  const checkAgain = await fingerprintApk(apk);
  if (checksum.sha256 !== checkAgain.sha256 || checksum.apkSizeBytes !== checkAgain.apkSizeBytes) {
    throw releaseError('APK_CHANGED');
  }
  return {versionCode:Number(parsed[2]),versionName:parsed[3],signerCertSha256:certs[0][1].toLowerCase(),...checksum};
}
