import test from 'node:test';
import assert from 'node:assert/strict';
import {startBusiness,publication,evidence,sha,uid} from './support/business-lab.mjs';
import {query} from './support/entry-v2.mjs';

const dayMs=86400000;
const shiftDate=(date,days)=>new Date(Date.parse(date+'T00:00:00Z')+days*dayMs).toISOString().slice(0,10);
const get=async(l,path,session)=>{const r=await l.request('GET',path,undefined,session);assert.equal(r.status,200);return r.data};
const retain=tables=>Object.fromEntries(tables.map(table=>[table,query('SELECT * FROM '+table)]));
function assertRetained(original){for(const [table,rows]of Object.entries(original)){const ids=new Set(rows.map(r=>r.id)),after=query('SELECT * FROM '+table).filter(r=>ids.has(r.id));assert.equal(sha(JSON.stringify(after)),sha(JSON.stringify(rows)),'existing '+table+' rows must remain exact')}}
async function loginAgain(l,role,session){return {...session,...await l.login(role,session)}}

// Use only this child server's test clock, then verify empty future slots before
// writing. Existing today/history rows are never cleared, reseeded or updated.
async function freshDay(l,offset,table){
 await l.control('advanceClock',{ms:offset*dayMs});let p=await l.login('peng');
 for(let attempt=0;attempt<32;attempt++){
  const today=(await get(l,'/api/v2/daily-moods',p)).today;
  const empty=date=>query('SELECT count(*) n FROM '+table+' WHERE date=?',[date])[0].n===0;
  if(empty(today)&&empty(shiftDate(today,1)))return {p,today};
  await l.control('advanceClock',{ms:dayMs});p=await loginAgain(l,'peng',p);
 }
 throw Error('SYNTHETIC1035_EMPTY_DATE_REQUIRED');
}

test('synthetic questions: concurrent opens share one immutable daily question; historical reads and reveal gate are preserved',async()=>{
 assert.ok(publication.schemaVersion>=9);const l=await startBusiness({managed:true});try{
 const original=retain(['daily_question_assignments','question_answers','daily_moods']);
 let {p,today}=await freshDay(l,120,'daily_question_assignments'),q=await l.login('ping');
 const byDate=date=>'/api/v2/questions?date='+date,assign='/api/v2/questions/assignments',answer='/api/v2/question-answers';
 for(const session of [p,q]){
  await get(l,'/api/v2/questions?view=all',session);await get(l,'/api/v2/questions?view=incomplete',session);await get(l,'/api/v2/home',session);
 }
 assert.equal(query('SELECT count(*) n FROM daily_question_assignments WHERE date=?',[today])[0].n,0);
 const opened=await Promise.all([[p,'/api/v2/questions'],[q,'/api/v2/questions/today'],[p,byDate(today)],[q,byDate(today)]].map(([session,path])=>get(l,path,session)));
 const assigned=opened[0].day;assert.ok(assigned);assert.ok(opened.every(r=>r.day?.id===assigned.id&&r.day.question===assigned.question));
 assert.equal(assigned.date,today);assert.deepEqual(assigned.answered,[false,false]);assert.deepEqual(assigned.answers,{});
 const assignmentRows=query('SELECT * FROM daily_question_assignments WHERE date=?',[today]);assert.equal(assignmentRows.length,1);const frozenAssignment=sha(JSON.stringify(assignmentRows[0]));
 // The retained legacy endpoint still acknowledges the original operation without changing the automatic snapshot.
 const pengAssignment=l.command(p,{date:today}),pingAssignment=l.command(q,{date:today});
 const concurrent=await Promise.all([[p,pengAssignment],[q,pingAssignment],[p,pengAssignment],[q,pingAssignment],[p,l.command(p,{date:today})],[q,l.command(q,{date:today})]].map(([session,command])=>l.request('POST',assign,command,session)));
 assert.ok(concurrent.every(r=>r.status===200&&r.data.result.id===assigned.id));assert.equal(concurrent.filter(r=>r.data.replayed).length,2);
 assert.equal(sha(JSON.stringify(query('SELECT * FROM daily_question_assignments WHERE date=?',[today])[0])),frozenAssignment);
 const peerSecret=uid('synthetic1035-ping-answer'),answerPayload={assignmentId:assigned.id,date:today,text:peerSecret};
 assert.equal((await l.request('PUT',answer,l.command(q,answerPayload),q)).status,200);
 const locked=(await get(l,byDate(today),p)).day,own=(await get(l,byDate(today),q)).day;
 assert.deepEqual(locked.answers,{});assert.deepEqual(locked.answered,[false,true]);assert.equal(locked.ownRevision,null);assert.equal(JSON.stringify(locked).includes(peerSecret),false);
 assert.deepEqual(own.answers,{'1':peerSecret});assert.equal(own.ownRevision,1);
 for(const session of [p,q]){const summary=await get(l,'/api/v2/questions/today',session);assert.equal(Object.hasOwn(summary.day,'answers'),false);assert.equal(JSON.stringify(summary).includes(peerSecret),false)}
 for(const [session,index]of [[p,1],[q,0]])assert.equal((await l.request('PUT',answer,l.command(session,{...answerPayload,index,text:'synthetic1035-forged'}),session)).status,403);
 await l.control('advanceClock',{ms:dayMs});p=await loginAgain(l,'peng',p);q=await loginAgain(l,'ping',q);
 const nextToday=(await get(l,'/api/v2/questions?view=all',p)).today;assert.equal(nextToday,shiftDate(today,1));
 for(const view of ['all','incomplete']){const history=await get(l,'/api/v2/questions?view='+view,p),day=history.items.find(d=>d.id===assigned.id);assert.ok(day);assert.deepEqual(day.answers,{});assert.equal(JSON.stringify(history).includes(peerSecret),false)}
 const ownHistory=(await get(l,'/api/v2/questions?view=all',q)).items.find(d=>d.id===assigned.id);assert.deepEqual(ownHistory.answers,{'1':peerSecret});assert.equal((await get(l,'/api/v2/questions?view=incomplete',q)).items.some(d=>d.id===assigned.id),false);
 const ownTexts=[uid('synthetic1035-peng-answer-a'),uid('synthetic1035-peng-answer-b')];
 const competing=await Promise.all(ownTexts.map(text=>l.request('PUT',answer,l.command(p,{...answerPayload,text}),p)));assert.deepEqual(competing.map(r=>r.status).sort(),[200,409]);
 const chosen=ownTexts[competing.findIndex(r=>r.status===200)];
 for(const session of [p,q]){const day=(await get(l,byDate(today),session)).day;assert.deepEqual(day.answers,{'0':chosen,'1':peerSecret});assert.deepEqual(day.answered,[true,true])}
 assert.equal((await get(l,'/api/v2/questions?view=incomplete',p)).items.some(d=>d.id===assigned.id),false);
 assert.equal(query('SELECT count(*) n FROM question_answers WHERE assignment_id=?',[assigned.id])[0].n,2);
 assert.equal((await l.request('POST',assign,pengAssignment,p)).data.replayed,true);
 assert.equal((await l.request('POST',assign,l.command(p,{date:today}),p)).data.code,'DAY_CHANGED');
 assert.equal(query('SELECT count(*) n FROM daily_question_assignments WHERE date=?',[nextToday])[0].n,0);
 const next=(await get(l,'/api/v2/questions/today',p)).day;assert.equal(next?.date,nextToday);assert.notEqual(next.id,assigned.id);assert.equal((await get(l,byDate(nextToday),q)).day.id,next.id);
 assertRetained(original);evidence('questions-sharing-1035',{date:today,assignmentId:assigned.id,concurrentCalls:opened.length,uniqueAssignments:1,automaticAllocation:true,historicalReadsDoNotAssign:true,ownAnswerGate:true,pastIncompleteGate:true,competingAnswers:[200,409],existingRowsUnchanged:true});
 }finally{await l.stop()}
});

test('synthetic1035 daily moods: actual PUT binds actor/today, updates same ID, preserves partner, and rejects stale-day writes after midnight',async()=>{
 assert.ok(publication.schemaVersion>=9);const l=await startBusiness({managed:true});try{
 const original=retain(['daily_moods','daily_question_assignments','question_answers']);let {p,today}=await freshDay(l,180,'daily_moods'),q=await l.login('ping'),admin=await l.login('admin');
 const path='/api/v2/daily-moods',read=(session,date=today)=>get(l,path+'?date='+date,session),put=(session,payload,revision=null)=>l.request('PUT',path,l.command(session,payload,revision),session);
 const empty=await read(p);assert.equal(empty.dailyMoods.length,0);assert.deepEqual(empty.slots.map(s=>s.revision),[null,null]);
 for(const session of [p,q])for(const role of ['peng','ping'])assert.equal((await put(session,{date:today,moodKey:'sweet',role})).status,403);
 assert.equal((await put(p,{date:shiftDate(today,-1),moodKey:'happy'})).data.code,'DAY_CHANGED');
 for(const session of [p,q])assert.equal((await put(session,{date:shiftDate(today,1),moodKey:'happy'})).data.code,'FUTURE_DATE');
 const firstCommand=l.command(p,{date:today,moodKey:'sweet'});assert.equal((await l.request('PUT',path,firstCommand,p)).status,200);assert.equal((await put(q,{date:today,moodKey:'calm'})).status,200);
 const firstPeng=(await read(p)).dailyMoods.find(m=>m.role==='peng'),firstPing=(await read(q)).dailyMoods.find(m=>m.role==='ping');assert.equal(firstPeng.canEdit,true);assert.equal(firstPeng.canDelete,false);
 assert.equal((await read(q)).dailyMoods.find(m=>m.role==='peng').canEdit,false);assert.equal((await read(p)).dailyMoods.find(m=>m.role==='ping').canEdit,false);assert.equal(firstPing.canEdit,true);
 assert.equal((await put(p,{date:today,moodKey:'happy'},firstPeng.revision)).status,200);const updated=(await read(p)).dailyMoods.find(m=>m.role==='peng');
 for(const key of ['id','date','role','createdAt'])assert.equal(updated[key],firstPeng[key]);assert.equal(updated.revision,2);assert.equal(updated.moodKey,'happy');assert.deepEqual((await read(q)).dailyMoods.find(m=>m.role==='ping'),firstPing);
 assert.equal(query('SELECT count(*) n FROM daily_moods WHERE role=? AND date=?',['peng',today])[0].n,1);
 assert.equal((await put(p,{date:today,moodKey:'tired'},1)).data.code,'REVISION_CONFLICT');assert.equal((await l.request('PUT',path,firstCommand,p)).data.replayed,true);assert.equal((await read(p)).dailyMoods.find(m=>m.role==='peng').revision,2);
 const beforeCrossing=sha(JSON.stringify(query('SELECT * FROM daily_moods WHERE date=? ORDER BY role',[today])));
 await l.control('advanceClock',{ms:dayMs});p=await loginAgain(l,'peng',p);q=await loginAgain(l,'ping',q);admin=await loginAgain(l,'admin',admin);
 const nextToday=(await get(l,path,p)).today;assert.equal(nextToday,shiftDate(today,1));assert.equal((await get(l,path,p)).dailyMoods.length,0);
 assert.equal((await put(p,{date:today,moodKey:'angry'},2)).data.code,'DAY_CHANGED');
 assert.equal((await put(q,{date:today,moodKey:'angry'},1)).data.code,'DAY_CHANGED');
 assert.equal((await l.request('PUT',path,firstCommand,p)).data.replayed,true);
 assert.equal(sha(JSON.stringify(query('SELECT * FROM daily_moods WHERE date=? ORDER BY role',[today]))),beforeCrossing);
 for(const session of [p,q])for(const mood of (await read(session)).dailyMoods)assert.equal(mood.canEdit,false);
 assert.equal((await l.request('GET',path+'?history=1',undefined,p)).status,403);
 const adminPast=(await read(admin)).dailyMoods.find(m=>m.role==='peng');assert.equal(adminPast.canEdit,true);assert.equal(adminPast.canDelete,true);
 assert.equal((await put(admin,{date:today,role:'peng',moodKey:'low'},2)).status,200);const maintained=(await read(admin)).dailyMoods.find(m=>m.role==='peng');assert.equal(maintained.id,firstPeng.id);assert.equal(maintained.createdAt,firstPeng.createdAt);assert.equal(maintained.revision,3);
 assert.equal((await put(p,{date:nextToday,moodKey:'sweet'})).status,200);const next=(await get(l,path,p)).dailyMoods.find(m=>m.role==='peng');assert.notEqual(next.id,firstPeng.id);assert.equal(next.date,nextToday);assert.equal(next.canEdit,true);assert.equal(next.revision,1);
 assertRetained(original);evidence('daily-mood-sharing-1035',{firstDate:today,nextDate:nextToday,sameDayIdentityPreserved:true,partnerUnchanged:true,actorBinding:true,staleDayRejected:true,receiptDoesNotReapply:true,adminPastIdentityPreserved:true,nextDayNewIdentity:true,existingRowsUnchanged:true});
 }finally{await l.stop()}
});
