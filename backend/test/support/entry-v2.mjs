import fs from 'node:fs';import {spawnSync} from 'node:child_process';import {uid,publication,evidence} from './business-lab.mjs';
export {uid,publication,evidence};
export const command=(s,patch={},revision=null,operationId=uid('op'))=>({apiVersion:2,operationId,deviceId:s.deviceId,datasetEpoch:publication.datasetEpoch,expectedRevision:revision,payload:{entryId:uid('entry'),date:'2026-10-22',time:'12:30',text:'合成完整日记',why:'合成理由',mood:'legacy-label',moodOptionId:null,stickerId:null,favorite:true,memorial:true,photos:[],expectedOrderRevision:revision??0,...patch}});
export const put=(l,s,c)=>l.request('PUT','/api/v2/entries/'+c.payload.entryId,c,s);
export function query(sql,params=[]){
 const source="import Database from 'file:///lab/tools/runtime/database.mjs';const d=new Database('/runtime/roots/business-b/db/main.sqlite');try{const s=d.prepare("+JSON.stringify(sql)+");console.log(JSON.stringify(s.reader?s.all(..."+JSON.stringify(params)+"):s.run(..."+JSON.stringify(params)+")))}finally{d.close()}";
 const p=spawnSync(process.execPath,['backend/test/support/run-as.mjs','10001','20000','data:text/javascript,'+encodeURIComponent(source)],{encoding:'utf8',timeout:10000});if(p.status!==0)throw Error('SYNTHETIC_FIXTURE_SQL_FAILED');return JSON.parse(p.stdout);
}
export function readRoot(){return JSON.parse(query("SELECT payload FROM diary WHERE id='couple-lab'")[0].payload)}
