import fs from 'node:fs';
const schemas=Object.fromEntries([['api','api-v1'],['publication','publication'],['backup','backup-m1'],['backup2','backup-m2']].map(([key,name])=>[key,JSON.parse(fs.readFileSync(new URL(`../../../protocol/${name}.schema.json`,import.meta.url),'utf8'))]));
const keywords=new Set(['$schema','$id','$ref','$defs','title','description','type','properties','required','additionalProperties','enum','const','pattern','minLength','maxLength','minimum','maximum','items','minItems','maxItems','format']);
export function validateSchema(schema,value,root=schema){
 assertSupportedSchema(root);
 return evaluate(schema,value,root);
}
export function assertSupportedSchema(root){
 const seen=new Set();
 const own=(s,k)=>Object.hasOwn(s,k),plain=s=>s&&typeof s==='object'&&!Array.isArray(s)&&[Object.prototype,null].includes(Object.getPrototypeOf(s));
 const primitive=v=>v===null||['string','boolean'].includes(typeof v)||typeof v==='number'&&Number.isFinite(v);
 function walk(s){
  if(!plain(s))throw new Error('UNSUPPORTED_SCHEMA_STRUCTURE');
  if(seen.has(s))return;seen.add(s);
  if(Object.keys(s).some(k=>!keywords.has(k)))throw new Error('UNSUPPORTED_SCHEMA_KEYWORD');
  if(own(s,'$ref')){
   if(Object.keys(s).some(k=>!['$ref','$defs','$id','$schema','title','description'].includes(k)))throw new Error('UNSUPPORTED_SCHEMA_REF_SIBLINGS');
   if(typeof s.$ref!=='string'||!/^#\/\$defs\/[A-Za-z0-9_]+$/.test(s.$ref)||!Object.hasOwn(root.$defs??{},s.$ref.slice(8)))throw new Error('INVALID_SCHEMA_REF');
  }
  if(own(s,'type')){const types=Array.isArray(s.type)?s.type:[s.type];if(!types.length||new Set(types).size!==types.length||!types.every(t=>['object','array','string','integer','number','boolean','null'].includes(t)))throw new Error('UNSUPPORTED_SCHEMA_TYPE')}
  if(own(s,'format')&&s.format!=='date')throw new Error('UNSUPPORTED_SCHEMA_FORMAT');
  for(const k of ['$schema','$id','title','description'])if(own(s,k)&&typeof s[k]!=='string')throw new Error('INVALID_SCHEMA_ANNOTATION');
  if(own(s,'additionalProperties')&&s.additionalProperties!==false)throw new Error('UNSUPPORTED_SCHEMA_ADDITIONAL');
  for(const k of ['properties','$defs'])if(own(s,k)){if(!plain(s[k]))throw new Error('INVALID_SCHEMA_MAP');for(const child of Object.values(s[k]))walk(child)}
  if(own(s,'items'))walk(s.items);
  if(own(s,'required')&&(!Array.isArray(s.required)||s.required.some(k=>typeof k!=='string')||new Set(s.required).size!==s.required.length))throw new Error('INVALID_SCHEMA_REQUIRED');
  if(own(s,'enum')&&(!Array.isArray(s.enum)||!s.enum.length||s.enum.some(v=>!primitive(v))))throw new Error('INVALID_SCHEMA_ENUM');
  if(own(s,'const')&&!primitive(s.const))throw new Error('UNSUPPORTED_SCHEMA_CONST');
  for(const k of ['minLength','maxLength','minItems','maxItems','minimum','maximum'])if(own(s,k)&&(!Number.isSafeInteger(s[k])||!['minimum','maximum'].includes(k)&&s[k]<0))throw new Error('INVALID_SCHEMA_BOUND');
  for(const [min,max]of [['minLength','maxLength'],['minItems','maxItems'],['minimum','maximum']])if(own(s,min)&&own(s,max)&&s[min]>s[max])throw new Error('INVALID_SCHEMA_BOUND');
  if(own(s,'pattern')){if(typeof s.pattern!=='string')throw new Error('INVALID_SCHEMA_PATTERN');try{new RegExp(s.pattern)}catch{throw new Error('INVALID_SCHEMA_PATTERN')}}
 }
 walk(root);const active=new Set(),done=new Set();
 function acyclic(s){if(active.has(s))throw new Error('UNSUPPORTED_SCHEMA_CYCLE');if(done.has(s))return;active.add(s);for(const child of [...Object.values(s.properties??{}),...Object.values(s.$defs??{}),...(s.items?[s.items]:[]),...(s.$ref?[root.$defs[s.$ref.slice(8)]]:[])])acyclic(child);active.delete(s);done.add(s)}
 acyclic(root);return true;
}
for(const schema of Object.values(schemas))assertSupportedSchema(schema);
function evaluate(schema,value,root){
 if(Object.keys(schema).some(key=>!keywords.has(key)))throw new Error('UNSUPPORTED_SCHEMA_KEYWORD');
 if(schema.$ref){if(!/^#\/\$defs\/[A-Za-z0-9_]+$/.test(schema.$ref))throw new Error('LOCAL_SCHEMA_REF_REQUIRED');const target=root.$defs?.[schema.$ref.slice(8)];if(!target)throw new Error('MISSING_SCHEMA_REF');return validateSchema(target,value,root)}
 if('const'in schema&&value!==schema.const)return false;
 if(schema.enum&&!schema.enum.includes(value))return false;
 const type=value===null?'null':Array.isArray(value)?'array':typeof value==='number'&&Number.isInteger(value)?'integer':typeof value;
 if(schema.type&&![schema.type].flat().some(t=>t===type||t==='number'&&type==='integer'))return false;
 if(type==='object'){
  if(schema.required?.some(key=>!Object.hasOwn(value,key)))return false;
  if(schema.additionalProperties===false&&Object.keys(value).some(key=>!Object.hasOwn(schema.properties??{},key)))return false;
  for(const [key,child]of Object.entries(schema.properties??{}))if(Object.hasOwn(value,key)&&!validateSchema(child,value[key],root))return false;
 }
 if(type==='array'){
  if(schema.minItems!==undefined&&value.length<schema.minItems||schema.maxItems!==undefined&&value.length>schema.maxItems)return false;
  if(schema.items&&value.some(item=>!validateSchema(schema.items,item,root)))return false;
 }
 if(type==='string'){
  if(schema.pattern&&!new RegExp(schema.pattern).test(value))return false;
  if(schema.minLength!==undefined&&[...value].length<schema.minLength||schema.maxLength!==undefined&&[...value].length>schema.maxLength)return false;
  if(schema.format){if(schema.format!=='date')throw new Error('UNSUPPORTED_SCHEMA_FORMAT');const parsed=new Date(value+'T00:00:00Z');if(!/^\d{4}-\d{2}-\d{2}$/.test(value)||!Number.isFinite(parsed.getTime())||parsed.toISOString().slice(0,10)!==value)return false}
 }
 if(typeof value==='number'&&(!Number.isFinite(value)||schema.minimum!==undefined&&value<schema.minimum||schema.maximum!==undefined&&value>schema.maximum))return false;
 return true;
}
export function validateContract(kind,value){
 const definition=['media','requestStamp','authContext'].includes(kind);
 if(typeof kind!=='string'||!definition&&!Object.hasOwn(schemas,kind))return false;
 const root=schemas[definition?'api':kind==='backup'&&Object.hasOwn(value??{},'formatVersion')?'backup2':kind];if(!root)return false;
 const schema=definition?root.$defs[kind]:root;
 if(!validateSchema(schema,value,root))return false;
 if(kind==='publication')return value.dbRelativePath===`roots/${value.dataRootId}/db/main.sqlite`&&value.mediaRelativePath===`roots/${value.dataRootId}/media`;
 if(kind==='media')return value.storageFormat==='plain'?value.storageSha256===value.plaintextContentSha256&&value.storageBytes===value.plaintextBytes:value.storageSha256!==value.plaintextContentSha256&&value.storageBytes===value.plaintextBytes+28;
 if(kind==='backup')return value.media.every(item=>item.relativePath===`media/originals/${item.assetId}/${item.sha256}`||['preview','thumb'].some(v=>['png','webp'].some(extension=>item.relativePath===`media/variants/${item.assetId}/${v}.${extension}`)))&&new Set(value.media.map(x=>x.relativePath)).size===value.media.length;
 return true;
}
