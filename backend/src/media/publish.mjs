import {publicationMode} from '../config/runtime.mjs';
import fs from 'node:fs';import path from 'node:path';import crypto from 'node:crypto';
export const sha=bytes=>crypto.createHash('sha256').update(bytes).digest('hex');
export function syncDir(dir){const fd=fs.openSync(dir,'r');try{fs.fsyncSync(fd)}finally{fs.closeSync(fd)}}
export function ensureDir(dir){if(fs.existsSync(dir))return;ensureDir(path.dirname(dir));fs.mkdirSync(dir,{mode:publicationMode()!=='legacy'?0o2750:0o700});syncDir(path.dirname(dir))}
export function fileIdentity(file){const bytes=fs.readFileSync(file);return {bytes:bytes.length,sha256:sha(bytes)}}
export function publishImmutable(temp,destination,expected){
 ensureDir(path.dirname(destination));
 try{fs.linkSync(temp,destination)}catch(e){if(e.code!=='EEXIST')throw e;const existing=fileIdentity(destination);if(existing.bytes!==expected.bytes||existing.sha256!==expected.sha256)throw Error('IMMUTABLE_IDENTITY_CONFLICT')}
 syncDir(path.dirname(destination));if(fs.existsSync(temp)){fs.unlinkSync(temp);syncDir(path.dirname(temp))}
}
