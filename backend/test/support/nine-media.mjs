import fs from 'node:fs';import {uploaded} from './media-fixtures.mjs';
const dir='/runtime/roots/fixtures-m2';export const nine=()=>JSON.parse(fs.readFileSync(dir+'/manifest.json')).images.map((x,i)=>({...x,content:fs.readFileSync(dir+'/'+x.name),attachmentId:'att-'+i}));
export async function uploadNine(l,s){const rows=[];for(const f of nine()){const a=await uploaded(l,s,f);rows.push({attachmentId:'attachment-'+a.assetId,assetId:a.assetId,sortOrder:rows.length,H0:f.H0,bytes:f.bytes,mime:f.mime})}return rows}
export const photos=rows=>rows.map(({attachmentId,assetId,sortOrder})=>({attachmentId,assetId,sortOrder}));
