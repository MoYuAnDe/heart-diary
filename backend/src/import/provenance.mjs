import crypto from 'node:crypto';
// Object key order is serialization detail; arrays, types and missing keys are not.
function canonical(value){
 if(value===null||typeof value!=='object')return JSON.stringify(value);
 if(Array.isArray(value))return '['+value.map(canonical).join(',')+']';
 return '{'+Object.keys(value).sort().map(k=>JSON.stringify(k)+':'+canonical(value[k])).join(',')+'}';
}
export const provenanceHash=value=>{assertBusinessSource(value);return crypto.createHash('sha256').update(canonical(value)).digest('hex')};
export function assertBusinessSource(value){
 const seen=new Set();function walk(x){
  if(x===null||typeof x==='string'||typeof x==='boolean')return;
  if(typeof x==='number'){if(!Number.isFinite(x))throw Error('UNCLASSIFIED_SOURCE_VALUE');return}
  if(typeof x!=='object')throw Error('UNCLASSIFIED_SOURCE_VALUE');
  if(seen.has(x)||!Array.isArray(x)&&![Object.prototype,null].includes(Object.getPrototypeOf(x))||Object.getOwnPropertySymbols(x).length)throw Error('UNCLASSIFIED_SOURCE_STRUCTURE');
  const keys=Object.keys(x);if(Array.isArray(x)&&(keys.length!==x.length||keys.some((k,i)=>k!==String(i))))throw Error('UNCLASSIFIED_SOURCE_STRUCTURE');
  seen.add(x);for(const [k,d]of Object.entries(Object.getOwnPropertyDescriptors(x))){
   if(Array.isArray(x)&&k==='length')continue;
   if(!d.enumerable||!Object.hasOwn(d,'value'))throw Error('UNCLASSIFIED_SOURCE_STRUCTURE');
   if(/token|password|credential|secret|grant|authorization|api.?key/i.test(k))throw Error('SECRET_FIELD_REVIEW_REQUIRED');walk(d.value);
  }seen.delete(x);
 }walk(value);
}
