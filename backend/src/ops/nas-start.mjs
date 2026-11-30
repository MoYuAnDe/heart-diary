import {checkNasRuntime} from './nas-preflight.mjs';
try{
 const status=await checkNasRuntime();
 console.log(JSON.stringify({nasPreflight:status}));
 if(process.argv[2]!=='--check')await import('../server.mjs');
}catch(error){
 console.error(JSON.stringify({ready:false,code:/^[A-Z][A-Z_]+$/.test(error.message)?error.message:'NAS_PREFLIGHT_FAILED'}));
 process.exitCode=1;
}
