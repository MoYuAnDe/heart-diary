import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {DatabaseSync} from 'node:sqlite';
import test from 'node:test';
import {adminConsoleDDL} from '../src/db/migrations/019-admin-console.mjs';
import {executeDailyMoodCommand} from '../src/features/daily-moods.mjs';
import {executeEventCommand} from '../src/features/events.mjs';
import {executeMonthlyCommand} from '../src/features/monthly-memories.mjs';
import {executeNoteCommand} from '../src/features/notes.mjs';
import {executeQuestionCommand} from '../src/features/questions.mjs';
import {executeWishCommand} from '../src/features/wishes.mjs';

const date='2026-11-10',stamp=`${date}T08:00:00.000Z`,at=Date.parse(stamp),month='2026-11';
const confirmation='这个操作无法撤销。';
const adminAudit={publication:{schemaVersion:20,datasetEpoch:'epoch'},meta:{requestId:'request'}};
const ctx={role:'admin',deviceId:'device',datasetEpoch:'epoch',adminAudit};
const couple={...ctx,role:'peng'};
const command=(operationId,payload,expectedRevision=1)=>({operationId,deviceId:ctx.deviceId,datasetEpoch:ctx.datasetEpoch,expectedRevision,payload});

function database(t) {
  const db=new DatabaseSync(':memory:');
  t.after(()=>db.close());
  db.transaction=fn=>({immediate(){
    db.exec('BEGIN IMMEDIATE');
    try{const result=fn();db.exec('COMMIT');return result;}
    catch(error){db.exec('ROLLBACK');throw error;}
  }});
  db.exec(readFileSync(new URL('../src/db/schema.sql',import.meta.url),'utf8'));
  db.exec(adminConsoleDDL);
  db.prepare('INSERT INTO diary VALUES (?,?,?)').run('couple-lab','{"entries":[]}',0);
  db.prepare('INSERT INTO small_notes VALUES (?,?,?,?,?)').run('legacy:note',JSON.stringify({role:'ping',date,content:'保留原纸条'}),1,null,at);
  db.prepare('INSERT INTO daily_moods VALUES (?,?,?,?,?,?,?)').run('mood','peng',date,JSON.stringify({role:'peng',date,moodKey:'calm'}),1,null,at);
  db.prepare('INSERT INTO wishes VALUES (?,?,?,?,?)').run('wish',JSON.stringify({addedBy:'ping',text:'保留原愿望'}),1,null,at);
  db.prepare('INSERT INTO events VALUES (?,?,?,?,?)').run('event',JSON.stringify({date,title:'保留原事件'}),1,null,at);
  db.prepare('INSERT INTO couple_questions VALUES (?,?,?,?,?,?,?)').run('question','问题',1,1,stamp,stamp,'{}');
  db.prepare('INSERT INTO question_cycles VALUES (?,?,?)').run(1,stamp,'{}');
  db.prepare('INSERT INTO daily_question_assignments VALUES (?,?,?,?,?,?,?,?,?)').run('day:'+date,date,'question',1,'问题','daily',stamp,'{}',1);
  db.prepare('INSERT INTO question_answers VALUES (?,?,?,?,?,?,?,?)').run('answer','day:'+date,0,'保留原回答',1,stamp,stamp,'{}');
  db.prepare('INSERT INTO monthly_memories(id,month,cutoff_date,revision,status,summary,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?)').run('month',month,date,1,'draft','保留原摘要',stamp,stamp);
  const insert=db.prepare('INSERT INTO monthly_memory_events(id,monthly_id,date_start,date_precision,title,body,origin,status,revision,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?)');
  for(const id of ['monthly-event-a','monthly-event-b'])insert.run(id,'month',date,'day','保留原标题','保留原月度正文','manual','active',1,stamp,stamp);
  return db;
}

test('business deletes persist attributable metadata once and never copy content into admin audit',t=>{
  const db=database(t);
  const note=command('delete-note',{noteId:'legacy:note'});
  executeNoteCommand(db,ctx,note,'DELETE','legacy:note',at);
  assert.equal(executeNoteCommand(db,ctx,note,'DELETE','legacy:note',at).replayed,true);
  executeDailyMoodCommand(db,ctx,command('delete-mood',{role:'peng',date,confirm:confirmation}),'DELETE',at);
  executeWishCommand(db,couple,command('delete-wish',{wishId:'wish'}),'DELETE','wish',at);
  executeEventCommand(db,couple,command('delete-event',{eventId:'event'}),'DELETE','event',at);
  executeQuestionCommand(db,ctx,command('clear-question',{assignmentId:'day:'+date,date,confirm:confirmation}),'DELETE','/api/v2/admin/question-answers',at);
  executeMonthlyCommand(db,couple,command('delete-monthly-event',{type:'deleteEvent',eventId:'monthly-event-a'}),month,at);
  executeMonthlyCommand(db,couple,command('delete-month',{type:'deleteMonth'},2),month,at);
  const audit=db.prepare('SELECT event_type,target_type,target_id,actor,owner,operation_id,before_json,after_json FROM admin_audit_events ORDER BY seq').all();
  assert.deepEqual(audit.map(row=>[row.event_type,row.target_type,row.target_id,row.actor,row.owner,row.operation_id]),[
    ['small_note_deleted','small_note','legacy:note','admin','ping','delete-note'],
    ['daily_mood_deleted','daily_mood','mood','admin','peng','delete-mood'],
    ['wish_deleted','wish','wish','peng','ping','delete-wish'],
    ['event_deleted','event','event','peng',null,'delete-event'],
    ['question_answers_deleted','question','day:'+date,'admin',null,'clear-question'],
    ['monthly_memory_event_deleted','monthly_memory_event','monthly-event-a','peng',null,'delete-monthly-event'],
    ['monthly_memory_event_deleted','monthly_memory_event','monthly-event-b','peng',null,'delete-month'],
    ['monthly_memory_deleted','monthly_memory','month','peng',null,'delete-month'],
  ]);
  assert.ok(audit.every(row=>JSON.parse(row.after_json).state==='deleted'&&JSON.parse(row.after_json).revision===JSON.parse(row.before_json).revision+1));
  assert.equal(JSON.stringify(audit).includes('保留原'),false);
});

test('failed deletion audit rolls back the original row and its receipt',t=>{
  const db=database(t);
  db.exec(`CREATE TRIGGER test_audit_failure BEFORE INSERT ON admin_audit_events
    WHEN NEW.event_type='small_note_deleted' BEGIN SELECT RAISE(ABORT,'synthetic audit failure'); END;`);
  assert.throws(()=>executeNoteCommand(db,ctx,command('delete-note',{noteId:'legacy:note'}),'DELETE','legacy:note',at),/synthetic audit failure/);
  const note=db.prepare('SELECT revision,deleted_at FROM small_notes WHERE id=?').get('legacy:note');
  assert.equal(note.revision,1);
  assert.equal(note.deleted_at,null);
  assert.equal(db.prepare('SELECT count(*) AS count FROM operation_receipts').get().count,0);
  assert.equal(db.prepare('SELECT count(*) AS count FROM change_log').get().count,0);
});
