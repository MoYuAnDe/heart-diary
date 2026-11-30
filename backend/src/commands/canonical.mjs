import crypto from 'node:crypto';
function stable(v){if(Array.isArray(v))return v.map(stable);if(v&&typeof v==='object')return Object.fromEntries(Object.keys(v).sort().map(k=>[k,stable(v[k])]));return v}
export const requestHash=(method,path,envelope)=>crypto.createHash('sha256').update(JSON.stringify(stable({method,path,envelope}))).digest('hex');
