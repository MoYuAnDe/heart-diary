import {readFileSync} from 'node:fs';
import {spawn} from 'node:child_process';
import {fileURLToPath} from 'node:url';

// Explicit host-safe inventory. The remaining historical suites need isolated
// Linux mounts and synthetic input datasets; they must not run on live volumes.
const files=JSON.parse(readFileSync(new URL('./portable-tests.json',import.meta.url),'utf8'));
const child=spawn(process.execPath,['--test','--test-concurrency=4',...files],
  {cwd:fileURLToPath(new URL('../',import.meta.url)),stdio:'inherit'});
child.once('error',error=>{console.error(error.message);process.exitCode=1;});
child.once('exit',(code,signal)=>{process.exitCode=signal?1:code??1;});
