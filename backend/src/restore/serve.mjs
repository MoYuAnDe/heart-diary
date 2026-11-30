import fs from 'node:fs';
import {spawnSync} from 'node:child_process';
import {runtimeBase,readPublication} from './descriptor.mjs';
import {RecoveryManager} from './manager.mjs';
import {reconcileWebRestore} from './web-restore.mjs';

// The only root process coordinates publication; request handling stays unprivileged.
try {
  if (process.platform!=='linux'||process.getuid()!==0) throw Error('MANAGER_IDENTITY_REQUIRED');
  const base=runtimeBase(process.env.M1_RUNTIME_BASE??'/runtime');
  const operation=process.argv[2]??'serve';
  if (!['serve','finish','review-rollback','rollback'].includes(operation)||
      (operation==='rollback'?process.argv.length!==5:process.argv.length>3)) throw Error('INVALID_RECOVERY_OPERATION');
  const lock=fs.openSync(base+'/control/restore.lock',fs.constants.O_RDWR|fs.constants.O_NOFOLLOW);
  if (!fs.fstatSync(lock).isFile()||spawnSync('/usr/bin/flock',['-n','-x','3'],{stdio:['ignore','ignore','ignore',lock]}).status!==0)
    throw Error('OS_LOCK_REQUIRED');
  const manager=new RecoveryManager(base);
  try {
    readPublication(base); // Never create or replace an instance implicitly.
    let stopping=false;
    const stop=async code=>{
      if(stopping)return;
      stopping=true;
      await manager.stop();
      process.exit(code);
    };
    process.once('SIGTERM',()=>void stop(0));
    process.once('SIGINT',()=>void stop(0));
    manager.onUnexpectedExit=()=>void stop(1);
    reconcileWebRestore(base);
    const ready=await manager.start();
    if(!ready.healthy) throw Error('API_NOT_READY');
    if(operation==='finish'){await manager.finish();reconcileWebRestore(base);}
    if(operation==='review-rollback'){
      const review=await manager.reviewRollback();
      console.log(JSON.stringify({protectionId:review.protectionId,diffHash:review.diffHash,
        added:review.added.length,deleted:review.deleted.length,modified:review.modified.length}));
      await stop(0);
    }
    if(operation==='rollback')await manager.rollback({protectionId:process.argv[3],reviewedDiffHash:process.argv[4]});
    console.log(fs.existsSync(base+'/control/maintenance.json')?'RECOVERY_REVIEW_REQUIRED':'API_READY');
  } catch(error) {await manager.stop();throw error;}
} catch(error) {
  console.error(/^[A-Z][A-Z0-9_]{2,64}$/.test(error.message)?error.message:'RECOVERY_START_FAILED');
  process.exitCode=1;
}
