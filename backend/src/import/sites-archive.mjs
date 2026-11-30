import {execFile} from 'node:child_process';
import {promisify} from 'node:util';
import {fileURLToPath} from 'node:url';

const exec = promisify(execFile);
const script = fileURLToPath(new URL('./sites-archive.py',import.meta.url));
export async function readSitesArchive(source,output) {
  const {stdout} = await exec('python3',['-B',script,source,...(output?[output]:[])],
    {timeout:30*60_000,maxBuffer:4*1024**2}).catch(error=>({stdout:error.stdout}));
  let result;
  try{result=JSON.parse(stdout);}catch{throw Error('SITES_ARCHIVE_INVALID');}
  if (!result.ok) throw Error(result.code);
  if (result.inventory.missingParts) throw Object.assign(Error('SITES_PART_MISSING'),{details:result.inventory});
  return result;
}
