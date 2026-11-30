import {allNotePages,allNoteDetails} from './support/notes-pages.mjs';
import http from 'node:http';
import test from 'node:test';import assert from 'node:assert/strict';import fs from 'node:fs';import crypto from 'node:crypto';import {spawn,fork} from 'node:child_process';import {once} from 'node:events';
import Database from '../../tools/runtime/database.mjs';
import {identity} from '../src/backup/verify.mjs';
import {digests,hash} from '../src/backup/policy.mjs';

import {RecoveryManager} from '../src/restore/manager.mjs';
test('new empty root preserves questions graph and648 originals then proves unanswered peer omission and original-day reveal',async()=>{
 assert.equal(fs.existsSync('/source'),false);assert.equal(fs.existsSync('/publication'),false);assert.equal(fs.existsSync('/fixtures'),false);assert.equal(fs.existsSync('/runtime/control/current.json'),false);
 const expected=JSON.parse(fs.readFileSync('/input/expected.json')),manager=new RecoveryManager('/runtime');
 // The outer command holds the existing flock used by RecoveryManager.
 try{await manager.start();const ready=await manager.initialize({bundle:'/input/bundle'}),pub=ready.publication;assert.notEqual(pub.datasetEpoch,expected.oldEpoch);assert.notEqual(pub.dataRootId,expected.sourceRoot);
  const passwords=JSON.parse(fs.readFileSync('/runtime/secrets/'+pub.publicationId+'.json')),login=await fetch(ready.baseUrl+'/api/v1/login',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({role:'peng',password:passwords.peng})});assert.equal(login.status,200,'shared business reader peng must authenticate using fresh restored credentials');const session=await login.json(),headers={authorization:'Bearer '+session.token};
  const checkpoints=[];const checkpoint=(phase,details={})=>{checkpoints.push({phase,...details});fs.mkdirSync('/runtime/roots/results',{recursive:true});fs.writeFileSync('/runtime/roots/results/questions-backup-only-progress.json',JSON.stringify({checkpoints},null,2))};
  const get=path=>new Promise((resolve,reject)=>{
   const diagnostic=error=>new Error('shared business reader peng GET '+path+' failed; '+JSON.stringify({apiExitCode:manager.api?.exitCode??null,apiSignalCode:manager.api?.signalCode??null,cause:{name:error?.name,code:error?.code,message:error?.message}}));
   const request=http.get(ready.baseUrl+path,{agent:false,headers},response=>{const chunks=[];response.on('data',chunk=>chunks.push(chunk));response.on('error',error=>reject(diagnostic(error)));response.on('end',()=>{try{assert.equal(response.statusCode,200,'shared business reader peng GET '+path);resolve(JSON.parse(Buffer.concat(chunks).toString('utf8')))}catch(error){reject(diagnostic(error))}})});request.on('error',error=>reject(diagnostic(error)));
  });
  checkpoint('restored-and-authenticated');
  const couple=await get('/api/v2/couple');assert.deepEqual(couple.profiles,expected.couple.profiles);assert.deepEqual(couple.start,expected.couple.start);assert.deepEqual(await get('/api/v2/entries'),expected.entries);
  assert.deepEqual((await get('/api/v2/wishes')).wishes,expected.wishes.wishes);
  const notes=await allNotePages(get);assert.deepEqual(notes.notes,expected.notes.notes);const details=await allNoteDetails(get,notes.notes);assert.deepEqual(details,expected.noteDetails);assert.deepEqual(await get('/api/v2/small-notes/'+encodeURIComponent(expected.deleted.id)),expected.deleted);
  const unknown=details.find(n=>n.id===expected.unknownId);assert.equal(Object.hasOwn(unknown,'role'),false);assert.equal(unknown.createdAt,null);assert.equal(unknown.date,'');assert.deepEqual(unknown.future,{keep:['all',3]});assert.deepEqual(unknown.legacyMetadata,{originalExtension:{raw:true}});assert.equal(unknown.display.phase,'invalid');
  assert.deepEqual(await Promise.all(expected.moodDates.map(date=>get('/api/v2/daily-moods?date='+date))),expected.moods);assert.equal(expected.hashes.length,648);
  const restoredDb=new Database('/runtime/'+pub.dbRelativePath,{readonly:true,fileMustExist:true});try{assert.deepEqual(restoredDb.prepare('SELECT * FROM daily_moods ORDER BY date DESC,role').all(),expected.rawMoods);assert.equal(restoredDb.prepare("SELECT payload FROM diary WHERE id='couple-lab'").get().payload,expected.rawDiary);for(const [table,rows]of Object.entries(expected.questionRows))assert.deepEqual(restoredDb.prepare('SELECT * FROM '+table+' ORDER BY id').all(),rows)}finally{restoredDb.close()}
  checkpoint('question-raw-graph-verified',{tables:Object.keys(expected.questionRows).length,rawDiaryUnchanged:true});
  const strip=e=>{const {display,...stored}=e;return stored};assert.deepEqual((await get('/api/v2/events')).events.map(strip),expected.events.events.map(strip));
  // Complete backup-original verification includes private and historical media;
  // authenticate the restored administrator rather than expanding peng media access.
  const adminLogin=await fetch(ready.baseUrl+'/api/v1/login',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({role:'admin',password:passwords.admin})});assert.equal(adminLogin.status,200,'complete-backup verifier admin must authenticate using fresh restored credentials');const adminSession=await adminLogin.json(),adminHeaders={authorization:'Bearer '+adminSession.token};
  const chain=[];for(const h of expected.hashes){const r=await fetch(ready.baseUrl+'/api/v1/media/'+h.assetId+'/original',{headers:adminHeaders});assert.equal(r.status,200,'assetId='+h.assetId+' permission context=restored admin complete-backup original verification');const bytes=Buffer.from(await r.arrayBuffer()),restored=crypto.createHash('sha256').update(bytes).digest('hex');assert.equal(restored,h.sha256,'assetId='+h.assetId+' permission context=restored admin original SHA256');assert.equal(bytes.length,h.bytes,'assetId='+h.assetId+' permission context=restored admin original bytes');chain.push({...h,restoreSha256:restored})}
  checkpoint('original-hash-chain-verified',{originalCount:chain.length,verifierRole:'admin'});
  const originalPublication=fs.readFileSync('/runtime/control/current.json');
  for(const fault of ['wrong-digest','missing-moods','invalid-mood','missing-module','question-relation','question-snapshot','question-row']){
   checkpoint('fault-start',{fault});
   const bundle='/runtime/roots/fault-'+fault;fs.cpSync('/input/bundle',bundle,{recursive:true});const file=bundle+'/business.sqlite',m=JSON.parse(fs.readFileSync(bundle+'/manifest.json'));
   if(fault==='wrong-digest')m.businessDigests.question_answers.sha256='0'.repeat(64);
   else if(fault==='missing-module'){m.includedModules=m.includedModules.filter(n=>n!=='questions')}else{const db=new Database(file);try{if(fault==='missing-moods')db.exec('DROP TABLE daily_moods');else{if(fault==='question-relation'){db.exec('PRAGMA foreign_keys=OFF');try{db.prepare("UPDATE daily_question_assignments SET question_id='missing' WHERE id=(SELECT id FROM daily_question_assignments LIMIT 1)").run()}finally{db.exec('PRAGMA foreign_keys=ON')}}else if(fault==='question-snapshot')db.prepare("UPDATE daily_question_assignments SET question_snapshot='' WHERE id=(SELECT id FROM daily_question_assignments LIMIT 1)").run();else if(fault==='question-row')db.prepare("UPDATE question_answers SET metadata_json='[]' WHERE id=(SELECT id FROM question_answers LIMIT 1)").run();else db.prepare("UPDATE daily_moods SET payload_json='{}' WHERE id=(SELECT id FROM daily_moods LIMIT 1)").run();m.businessDigests=digests(db)}}finally{db.close()}m.database={relativePath:'business.sqlite',...identity(file)}}
   fs.writeFileSync(bundle+'/manifest.json',JSON.stringify(m));fs.writeFileSync(bundle+'/COMPLETE',JSON.stringify({backupId:m.backupId,manifestSha256:hash(fs.readFileSync(bundle+'/manifest.json'))}));
   await assert.rejects(()=>manager.restore({bundle}));checkpoint('fault-rejected',{fault});assert.deepEqual(fs.readFileSync('/runtime/control/current.json'),originalPublication);assert.deepEqual(await get('/api/v2/entries'),expected.entries);assert.deepEqual((await allNotePages(get)).notes,expected.notes.notes);assert.deepEqual(await Promise.all(expected.moodDates.map(date=>get('/api/v2/daily-moods?date='+date))),expected.moods);checkpoint('fault-current-root-preserved',{fault});
  }

  assert.deepEqual(await get('/api/v2/questions?date='+expected.questionDate),expected.questionBefore.peng);
  const pingLogin=await fetch(ready.baseUrl+'/api/v1/login',{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({role:'ping',password:passwords.ping})});assert.equal(pingLogin.status,200);const pingSession=await pingLogin.json(),pingHeaders={authorization:'Bearer '+pingSession.token,'content-type':'application/json'};
  const pingGet=async path=>{const r=await fetch(ready.baseUrl+path,{headers:pingHeaders});assert.equal(r.status,200);return r.json()};
  const locked=await pingGet('/api/v2/questions?date='+expected.questionDate);assert.deepEqual(locked,expected.questionBefore.ping);assert.deepEqual(locked.day.answers,{});assert.equal(JSON.stringify(locked).includes('BACKUP-SECRET-A'),false);
  for(const path of ['/api/v2/questions?view=all','/api/v2/questions/today','/api/v1/entries','/api/v2/entries','/api/v2/home'])assert.equal(JSON.stringify(await pingGet(path)).includes('BACKUP-SECRET-A'),false);
  checkpoint('question-peer-omission-verified',{readerRole:'ping',originalDate:expected.questionDate});
  const answer={operationId:'restore-own-answer',deviceId:pingSession.deviceId,datasetEpoch:pub.datasetEpoch,expectedRevision:locked.day.ownRevision,payload:{assignmentId:locked.day.id,date:expected.questionDate,text:'restored B answer'}};
  const answered=await fetch(ready.baseUrl+'/api/v2/question-answers',{method:'PUT',headers:pingHeaders,body:JSON.stringify(answer)});assert.equal(answered.status,200);assert.equal((await pingGet('/api/v2/questions?date='+expected.questionDate)).day.answers['0'],'BACKUP-SECRET-A');
  const replay=await fetch(ready.baseUrl+'/api/v2/question-answers',{method:'PUT',headers:pingHeaders,body:JSON.stringify(answer)});assert.equal((await replay.json()).replayed,true);

  checkpoint('question-original-day-reveal-verified',{readerRole:'ping',originalDate:expected.questionDate,originalAssignmentPreserved:true,replay:true});
  checkpoint('all-checks-passed');
  fs.mkdirSync('/runtime/roots/results',{recursive:true});fs.writeFileSync('/runtime/roots/results/questions-backup-only.json',JSON.stringify({passed:true,sourceMounted:false,fixturesMounted:false,independentRoot:true,newEpoch:true,credentialsFresh:true,sharedBusinessReaderRole:'peng',completeBackupOriginalVerifierRole:'admin',faultyInputsPreservedCurrentRoot:true,questionGraphAndBatchesUnchanged:true,restoredUnansweredPeerOmitted:true,restoredOriginalDayAnswerRevealed:true,dailyMoodsMetadataAndTombstonesUnchanged:true,notesImmutableMetadataOrderAndTombstonesUnchanged:true,wishesUnchanged:true,unknownHistoricalAttributionPreserved:true,profilesAndStartUnchanged:true,diariesUnchanged:true,hashes:chain}));
 }finally{await manager.stop()}
});
