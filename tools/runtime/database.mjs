import {createRequire} from 'node:module';
import fs from 'node:fs';
import crypto from 'node:crypto';
import {bindingPath} from '../../backend/src/db/sqlite.mjs';

export {default,bindingPath} from '../../backend/src/db/sqlite.mjs';
const require=createRequire(import.meta.url);
export function bindingIdentity(){
  if(!require.cache[bindingPath])throw new Error('COMPILED_BINDING_NOT_LOADED');
  return {loadedPath:bindingPath,sha256:crypto.createHash('sha256').update(fs.readFileSync(bindingPath)).digest('hex'),origin:'offline-source-build'};
}
