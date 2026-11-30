import fs from 'node:fs';import {spawnSync} from 'node:child_process';
// flock acts on the inherited open-file description; the parent FD keeps the lock after flock exits.
export function acquireCoordination(file,{exclusive=false}={}){const fd=fs.openSync(file,exclusive?'a+':'r');try{const r=spawnSync('/usr/bin/flock',['-n',exclusive?'-x':'-s','3'],{stdio:['ignore','ignore','pipe',fd]});if(r.status!==0)throw Error(r.status===1?'BACKUP_RECOVERY_LOCKED':'COORDINATION_FAILED');return fd}catch(e){fs.closeSync(fd);throw e}}
export function inheritedRecoveryLock(file){try{const a=fs.statSync(file),b=fs.fstatSync(3);return a.ino===b.ino&&a.dev===b.dev&&/FLOCK\s+ADVISORY\s+WRITE/.test(fs.readFileSync('/proc/self/fdinfo/3','utf8'))}catch{return false}}
