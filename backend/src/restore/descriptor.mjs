import fs from 'node:fs';import {validateContract} from '../protocol/contracts.mjs';
import {runtimeBase} from '../config/runtime.mjs';
export {runtimeBase};
export function checkDescriptor(pub){if(!validateContract('publication',pub)||pub.dbRelativePath!==`roots/${pub.dataRootId}/db/main.sqlite`||pub.mediaRelativePath!==`roots/${pub.dataRootId}/media`)throw Error('INVALID_PUBLICATION');return pub}
export function noSymlink(base,relative){let file=base;if(fs.lstatSync(file).isSymbolicLink())throw Error('SYMLINK_REJECTED');for(const part of relative.split('/')){if(!part||part==='..'||part==='.')throw Error('INVALID_ROOT_PATH');file+='/'+part;if(fs.lstatSync(file).isSymbolicLink())throw Error('SYMLINK_REJECTED')}return file}
export function readPublication(base){runtimeBase(base);noSymlink(base,'control/current.json');return checkDescriptor(JSON.parse(fs.readFileSync(base+'/control/current.json')))}
