import {resolve,join} from 'node:path';
import {parseArgs} from 'node:util';
import {androidPackage,updatePrefix,updateApkName,validateAndroidManifest} from '../backend/src/updates/android.mjs';

const fail=code=>{throw Object.assign(new Error(code),{inspectionCode:code})};
const usage=`Usage: node tools/inspect-android-apk.mjs --apk APK --title TITLE --base-url HTTPS_ORIGIN
  [--notes TEXT] [--build-tools DIR]

Verify a locally signed APK and print a manifest preview. No files are written
and no server is contacted. Publish through the administrator App versions page.
Set HEART_DIARY_ANDROID_APK_PACKAGE_NAME and HEART_DIARY_ANDROID_SIGNER_SHA256
to match your Android build. --build-tools defaults to the SDK's build-tools/35.0.0.`;

async function main(){
 const {values}=parseArgs({options:{apk:{type:'string'},title:{type:'string'},notes:{type:'string'},
  'base-url':{type:'string'},'build-tools':{type:'string'},help:{type:'boolean'}}});
 if(values.help){console.log(usage);return}
 if(!values.apk||!values.title||!values['base-url'])fail('INVALID_ARGUMENTS');
 let origin;
 try{
  const url=new URL(values['base-url']);
  if(url.protocol!=='https:'||url.origin!==values['base-url'].replace(/\/$/,'')||
     url.pathname!=='/'||url.username||url.password||url.search||url.hash)throw Error();
  origin=url.origin;
 }catch{fail('INVALID_HTTPS_ORIGIN')}
 const sdk=process.env.ANDROID_HOME||process.env.ANDROID_SDK_ROOT;
 const buildTools=values['build-tools']??(sdk&&join(sdk,'build-tools','35.0.0'));
 if(!buildTools)fail('ANDROID_BUILD_TOOLS_REQUIRED');
 const {describeApk}=await import('../backend/src/updates/apk-verifier.mjs');
 const candidate=await describeApk(resolve(values.apk),resolve(buildTools));
 const manifest=validateAndroidManifest({schemaVersion:1,packageName:androidPackage,channel:'stable',
  ...candidate,releaseTitle:values.title,releaseNotes:values.notes??'',
  apkUrl:origin+updatePrefix+updateApkName(candidate.versionCode),
  publishedAt:new Date().toISOString(),minSupportedVersionCode:null},origin);
 console.log(JSON.stringify({mode:'preview',manifest},null,2));
}

main().catch(error=>{
 const code=error.inspectionCode??error.code??(/^[A-Z][A-Z_]+$/.test(error.message)?error.message:'APK_INSPECTION_FAILED');
 console.error('APK inspection refused: '+code);
 process.exitCode=1;
});
