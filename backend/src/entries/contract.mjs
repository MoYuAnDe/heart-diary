import fs from 'node:fs';import {validateSchema,assertSupportedSchema} from '../protocol/contracts.mjs';import {fail} from '../auth/authorize.mjs';
const schema=JSON.parse(fs.readFileSync(new URL('../../../protocol/entry-v2.schema.json',import.meta.url)));assertSupportedSchema(schema);
function plainTree(x){if(x===null||typeof x!=='object')return true;if(!Array.isArray(x)&&![Object.prototype,null].includes(Object.getPrototypeOf(x)))return false;return Object.values(x).every(plainTree)}
export const validateLocationFields=value=>validateSchema(schema.$defs.location,value,schema);
export function parseEntryV2(input){
 if(!plainTree(input)||!validateSchema(schema,input))fail(400,'INVALID_ENTRY');const value=structuredClone(input),p=value.payload;p.text=p.text.trim();p.why=p.why.trim();
 if(p.text.length>3000||p.why.length>500||p.photos.some((a,i)=>a.attachmentId===a.assetId||a.sortOrder!==i)||new Set(p.photos.map(a=>a.attachmentId)).size!==p.photos.length)fail(400,'INVALID_ENTRY');
 if(!p.text&&!p.photos.length&&!p.stickerId)fail(400,'EMPTY_ENTRY');return value;
}
