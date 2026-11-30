import {createHash} from 'node:crypto';
import {fail} from '../auth/authorize.mjs';

export const cursorFor = (binding,values) => Buffer.from(JSON.stringify([binding,...values])).toString('base64url');
export const cursorBinding = values => createHash('sha256').update(JSON.stringify(values)).digest('hex');
export function cursorValues(value,binding,valid) {
  if(value===undefined||value===null)return null;
  try {
    if(!/^[A-Za-z0-9_-]{1,1536}$/.test(value))throw Error();
    const [scope,...values]=JSON.parse(Buffer.from(value,'base64url').toString('utf8'));
    if(scope!==binding||!valid(values)||cursorFor(scope,values)!==value)throw Error();
    return values;
  }catch{fail(400,'INVALID_CURSOR');}
}

// Some imports use zero for an unrecorded instant.
export const recordedMillis = column =>
  `CASE WHEN typeof(${column})='integer' AND ${column} BETWEEN 1 AND 253402300799999 THEN ${column} ELSE 0 END`;
