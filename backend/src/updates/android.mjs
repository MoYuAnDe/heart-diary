import {constants} from 'node:fs';
import {lstat, open} from 'node:fs/promises';
import {join} from 'node:path';
import {androidApkPackageSetting, androidSignerSettings, androidUpdatesDirectory as configuredDirectory, androidUpdatesSetting} from '../config/runtime.mjs';
import {pipeline} from 'node:stream/promises';
import {fail} from '../auth/authorize.mjs';
import {sameUpdateDevice} from './device-access.mjs';

export const updatePrefix='/updates/android/stable/';
export const updateManifestPath=updatePrefix+'latest.json';
export const androidPackage=androidApkPackageSetting();
const signing = androidSignerSettings();
export const androidSignerSha256=signing.androidSignerSha256;
export const legacyAndroidSignerSha256=signing.androidLegacySignerSha256 ?? androidSignerSha256;
const acceptedSigners=new Set([legacyAndroidSignerSha256,androidSignerSha256].filter(Boolean));
export const validAndroidSigner = signer => typeof signer === 'string' && acceptedSigners.has(signer);
export const maxApkBytes=256*1024*1024;
export const androidManagementStateName='versions.json';
export const maxAndroidManagementStateBytes=32*1024*1024;
const maxManifestBytes=32768;
export const validAndroidVersionCode=value=>Number.isSafeInteger(value)&&value>0&&value<=2100000000;
const digest=value=>typeof value==='string'&&/^[a-f0-9]{64}$/.test(value);
const apkNamePattern=/^heart-diary-([1-9][0-9]{0,9})\.apk$/;
const fields=[
 'schemaVersion','packageName','channel','versionCode','versionName','releaseTitle','releaseNotes',
 'apkUrl','apkSizeBytes','sha256','signerCertSha256','publishedAt','minSupportedVersionCode'
];
const managedFields = [
 'versionCode','versionName','packageName','apkSizeBytes','sha256','signerCertSha256','revision','status',
 'uploadedAt','publishedAt','publishedBy','releaseTitle','releaseNotes','minSupportedVersionCode',
 'forceUpdate','requiresBackendUpdate',
];

export const updateApkName=value=>{
 if(!validAndroidVersionCode(value))throw Error('INVALID_VERSION_CODE');
 return 'heart-diary-'+value+'.apk';
};
export const apkVersionFromName=name=>{
 const match=apkNamePattern.exec(name);
 return match&&validAndroidVersionCode(Number(match[1]))?Number(match[1]):null;
};
const validString=(s,max,{multiline=false,empty=false}={})=>typeof s==='string'&&
 (empty||s.trim().length>0)&&s.length<=max&&
 !(multiline?/[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]/:/[\x00-\x1f\x7f]/).test(s);
const validPublicationTime = value => typeof value === 'string' &&
 /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.\d{3}Z$/.test(value) &&
 Number.isFinite(Date.parse(value)) && new Date(value).toISOString() === value;
const validReleaseTextAndMinimum = (m,version) => validString(m.releaseTitle,120) &&
 validString(m.releaseNotes,4000,{multiline:true,empty:true}) &&
 (m.minSupportedVersionCode === null || validAndroidVersionCode(m.minSupportedVersionCode) && m.minSupportedVersionCode <= version);
export const validManagedAndroidSettings = (m,version) => validReleaseTextAndMinimum(m,version) &&
 typeof m.forceUpdate === 'boolean' && typeof m.requiresBackendUpdate === 'boolean';

export const validAndroidApkIdentity = m => validAndroidVersionCode(m.versionCode) && validString(m.versionName,80) &&
 m.packageName === androidPackage && acceptedSigners.has(m.signerCertSha256) && digest(m.sha256) &&
 Number.isSafeInteger(m.apkSizeBytes) && m.apkSizeBytes >= 1 && m.apkSizeBytes <= maxApkBytes;

export function validateAndroidManifest(m,expectedOrigin){
 if(!m||typeof m!=='object'||Array.isArray(m)||Object.keys(m).length!==fields.length||
    fields.some(key=>!Object.hasOwn(m,key))||m.schemaVersion!==1||m.channel!=='stable'||
    !validAndroidApkIdentity(m)||!validReleaseTextAndMinimum(m,m.versionCode)){
  throw Error('INVALID_UPDATE_MANIFEST');
 }
 if(!validPublicationTime(m.publishedAt))throw Error('INVALID_PUBLICATION_TIME');
 if(typeof m.apkUrl!=='string'||m.apkUrl.length>512)throw Error('INVALID_APK_URL');
 const url=new URL(m.apkUrl);
 if(url.protocol!=='https:'||url.username||url.password||url.search||url.hash||
    url.pathname!==updatePrefix+updateApkName(m.versionCode)||url.href!==m.apkUrl||
    expectedOrigin&&url.origin!==expectedOrigin)throw Error('INVALID_APK_URL');
 return m;
}

/** The release store is independent of diary storage. It must already exist. */
export async function androidUpdatesDirectory(configured){return configuredDirectory(configured)}

export async function openReleaseFile(path,limit){
 if(!(await lstat(path)).isFile())throw Error('INVALID_RELEASE_FILE');
 const handle=await open(path,constants.O_RDONLY|(constants.O_NOFOLLOW??0));
 try{
  const stat=await handle.stat();
  if(!stat.isFile()||stat.size<1||stat.size>limit)throw Error('INVALID_RELEASE_FILE');
  return {handle,stat};
 }catch(error){await handle.close();throw error}
}

export async function readAndroidManifest(directory,expectedOrigin){
 let file;
 try{file=await openReleaseFile(join(directory,'latest.json'),maxManifestBytes)}
 catch(error){if(error.code==='ENOENT')return null;throw error}
 try{
  const data=await file.handle.readFile();
  if(data.length!==file.stat.size)throw Error('INVALID_UPDATE_MANIFEST');
  return validateAndroidManifest(JSON.parse(data.toString('utf8')),expectedOrigin);
 }finally{await file.handle.close()}
}

export async function readStableRelease(directory){
 const manifest=await readAndroidManifest(directory);
 if(!manifest)return null;
 const {handle,stat}=await openReleaseFile(join(directory,updateApkName(manifest.versionCode)),maxApkBytes);
 await handle.close();
 if(stat.size!==manifest.apkSizeBytes)throw Error('APK_SIZE_MISMATCH');
 return manifest;
}

export async function readManagedAndroidVersions(directory) {
 if (!directory) return [];
 let file;
 try { file = await openReleaseFile(join(directory,androidManagementStateName),maxAndroidManagementStateBytes); }
 catch (error) { if (error.code === 'ENOENT') return []; throw error; }
 try {
  const bytes = await file.handle.readFile();
  const {schemaVersion,versions} = JSON.parse(bytes.toString('utf8'));
  if (bytes.length !== file.stat.size || schemaVersion !== 1 || !Array.isArray(versions)) throw Error('INVALID_APK_MANAGEMENT_STATE');
  const codes = new Set();
  for (const version of versions) {
   if (!version || typeof version !== 'object' || Object.keys(version).length !== managedFields.length ||
       managedFields.some(field => !Object.hasOwn(version,field)) || !validAndroidApkIdentity(version) ||
       !validManagedAndroidSettings(version,version.versionCode) || !Number.isSafeInteger(version.revision) || version.revision < 1 ||
       !validPublicationTime(version.uploadedAt) || codes.has(version.versionCode) ||
       !['draft','published','withdrawn'].includes(version.status) ||
       (version.status === 'draft' ? version.publishedAt !== null || version.publishedBy !== null :
        !validPublicationTime(version.publishedAt) || version.publishedBy !== 'admin' || version.requiresBackendUpdate)) {
    throw Error('INVALID_APK_MANAGEMENT_STATE');
   }
   codes.add(version.versionCode);
  }
  return versions.sort((left,right) => right.versionCode - left.versionCode);
 } finally { await file.handle.close(); }
}

export function androidReleaseUrl(origin,versionCode) {
 return origin + updatePrefix + updateApkName(versionCode);
}

export async function readAvailableAndroidRelease({androidUpdatesDir,androidApkManagementDir,adminOrigin}, versions, signer=androidSignerSha256) {
 const managed = versions ?? await readManagedAndroidVersions(androidApkManagementDir);
 const storedLegacy = androidUpdatesDir ? await readStableRelease(await androidUpdatesDirectory(androidUpdatesDir)) : null;
 const legacy = storedLegacy?.signerCertSha256===signer ? storedLegacy : null;
 const current = managed.find(version => version.status === 'published' && version.signerCertSha256===signer);
 if (legacy && legacy.versionCode > (current?.versionCode ?? 0) &&
     !managed.some(version => version.versionCode === legacy.versionCode)) return legacy;
 if (!current) return null;
 const {versionCode,versionName,packageName,apkSizeBytes,sha256,signerCertSha256,publishedAt,releaseTitle,releaseNotes} = current;
 const {handle,stat} = await openReleaseFile(join(androidApkManagementDir,updateApkName(versionCode)),maxApkBytes);
 await handle.close();
 if (stat.size !== apkSizeBytes) throw Error('APK_SIZE_MISMATCH');
 return validateAndroidManifest({schemaVersion:1,channel:'stable',versionCode,versionName,packageName,
  apkSizeBytes,sha256,signerCertSha256,publishedAt,releaseTitle,releaseNotes,apkUrl:androidReleaseUrl(adminOrigin,versionCode),
  minSupportedVersionCode:current.forceUpdate ? versionCode : current.minSupportedVersionCode},adminOrigin);
}

function json(req,res,status,data,headers={}){
 const payload=JSON.stringify(data);
 res.writeHead(status,{'content-type':'application/json; charset=utf-8','content-length':Buffer.byteLength(payload),
  'cache-control':'no-store','x-content-type-options':'nosniff',...headers});
 res.end(req.method==='HEAD'?undefined:payload);
}

function singleRange(header,size){
 const match=typeof header==='string'&&/^bytes=(\d{0,16})-(\d{0,16})$/.exec(header);
 if(!match||!match[1]&&!match[2])return null;
 if(!match[1]){
  const length=Number(match[2]);
  return Number.isSafeInteger(length)&&length>0?[Math.max(0,size-length),size-1]:null;
 }
 const start=Number(match[1]),end=match[2]?Number(match[2]):size-1;
 return Number.isSafeInteger(start)&&Number.isSafeInteger(end)&&start<size&&end>=start?[start,Math.min(end,size-1)]:null;
}

/** Only owns the update namespace; caller keeps the existing business route/auth rules. */
export async function serveAndroidUpdates(req,res,configured=androidUpdatesSetting(),config={},security){
 if(!req.url?.startsWith('/updates/android/'))return false;
 if(!security){json(req,res,401,{code:'UNAUTHENTICATED'});return true}
 let device,version,action='check';
 function recheck(){
  if(!sameUpdateDevice(device,security.authorize()))fail(401,'DEVICE_BINDING_REQUIRED');
 }
 function audit(status,reason){security.access.audit(action,status,device,reason,version??undefined)}
 try{
  const name=req.url.slice(updatePrefix.length);
  const issue=name.startsWith('ticket/');
  version=apkVersionFromName(issue?name.slice('ticket/'.length):name);
  action=issue?'issue':version===null?'check':'download';
  device=security.authorize();security.access.limit(device,action);
  if(!req.url.startsWith(updatePrefix)||name!=='latest.json'&&version===null){
   audit(404,'UPDATE_NOT_FOUND');
   json(req,res,404,{code:'UPDATE_NOT_FOUND'});return true;
  }
  const methods=issue?['POST']:['GET','HEAD'];
  if(!methods.includes(req.method)){audit(405,'METHOD_NOT_ALLOWED');json(req,res,405,{code:'METHOD_NOT_ALLOWED'},{allow:methods.join(', ')});return true}
  const managedDirectory=config.androidApkManagementDir;
  const versions=await readManagedAndroidVersions(managedDirectory);
  if(name==='latest.json'||issue){
   if(!configured&&!managedDirectory)throw Error('UPDATES_UNAVAILABLE');
   // Clients without this header retain the old certificate's release during the signing transition.
   const signer=req.headers['x-android-signer-sha256'] ?? legacyAndroidSignerSha256;
   if(!acceptedSigners.has(signer))fail(400,'INVALID_UPDATE_SIGNER');
   const manifest=await readAvailableAndroidRelease({...config,androidUpdatesDir:configured},versions,signer);
   recheck();
   if(!manifest){audit(404,'NO_STABLE_RELEASE');json(req,res,404,{code:'NO_STABLE_RELEASE'});return true}
   if(issue){
    if(manifest.versionCode!==version)fail(404,'APK_NOT_FOUND');
    const ticket=security.access.issue(device,version);
    audit(200);
    req.resume();
    json(req,res,200,ticket);return true;
   }
   audit(200);
   json(req,res,200,manifest);return true;
  }
  const managed=versions.find(item=>item.versionCode===version);
  if(managed&&managed.status!=='published'||!managed&&managedDirectory&&!configured){
   audit(404,'APK_NOT_FOUND');
   json(req,res,404,{code:'APK_NOT_FOUND'});return true;
  }
  const directory=managed?managedDirectory:await androidUpdatesDirectory(configured);
  let file;
  try{file=await openReleaseFile(join(directory,name),maxApkBytes)}
  catch(error){if(error.code!=='ENOENT')throw error;audit(404,'APK_NOT_FOUND');json(req,res,404,{code:'APK_NOT_FOUND'});return true}
  const {handle,stat}=file;
  try{
   recheck();
   security.access.consume(req.headers['x-apk-download-ticket'],device,version);
   if(managed&&stat.size!==managed.apkSizeBytes)throw Error('APK_SIZE_MISMATCH');
   const size=stat.size,etag='"'+version+'-'+size+'-'+Math.trunc(stat.mtimeMs)+'"';
   const rangeHeader=req.headers.range&&(!req.headers['if-range']||req.headers['if-range']===etag)?req.headers.range:null;
   const range=rangeHeader?singleRange(rangeHeader,size):null;
   if(rangeHeader&&!range){audit(416,'INVALID_BYTE_RANGE');json(req,res,416,{code:'INVALID_BYTE_RANGE'},{'accept-ranges':'bytes','content-range':'bytes */'+size});return true}
   const [start,end]=range??[0,size-1];
   const headers={'content-type':'application/vnd.android.package-archive','content-length':end-start+1,
    'accept-ranges':'bytes','cache-control':'private, no-store',
    'content-disposition':'attachment; filename="'+name+'"','x-content-type-options':'nosniff',etag};
   if(range)headers['content-range']='bytes '+start+'-'+end+'/'+size;
   audit(range?206:200);
   res.writeHead(range?206:200,headers);
   if(req.method==='HEAD'){res.end();return true}
   res.setTimeout(30000,()=>res.destroy());
   const check=setInterval(()=>{try{recheck()}catch{res.destroy()}},5_000).unref();
   try{await pipeline(handle.createReadStream({start,end,autoClose:false}),res)}
   finally{clearInterval(check)}
  }finally{await handle.close()}
 }catch(error){
  const status=error.status??503,code=error.status?error.code:'UPDATES_UNAVAILABLE';
  audit(status,code);
  if(!res.headersSent&&!res.destroyed)json(req,res,status,{code},status===429?{'retry-after':'60'}:{});
  else if(!res.destroyed)res.destroy();
 }
 return true;
}
