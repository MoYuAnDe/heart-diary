import test from 'node:test';import assert from 'node:assert/strict';
import {parseSuggestionCommand,validSuggestionRow} from '../src/features/suggestions-contract.mjs';
const id='suggestion:peng:12345678-1234-4234-8234-123456789012',e=payload=>({operationId:'op',deviceId:'d',datasetEpoch:'epoch',expectedRevision:null,payload:{suggestionId:id,...payload}});
test('V57 extended grapheme limits and empty preserved description; exact envelope and no author/title injection',()=>{const title='👩‍👩‍👧‍👦'.repeat(100);assert.equal(parseSuggestionCommand('PUT',id,e({title,description:''})).payload.title,title);assert.throws(()=>parseSuggestionCommand('PUT',id,e({title:title+'x',description:''})),{code:'INVALID_SUGGESTION'});assert.equal(parseSuggestionCommand('PUT',id,e({title:' a ',description:' \n '})).payload.title,'a');assert.throws(()=>parseSuggestionCommand('PUT',id,e({title:'a',description:'é'.repeat(5001)})),{code:'INVALID_SUGGESTION'});assert.throws(()=>parseSuggestionCommand('PUT',id,e({title:'a',description:'',authorRole:'ping'})),{code:'INVALID_SUGGESTION'});assert.throws(()=>parseSuggestionCommand('PATCH',id,{...e({title:'edit'}),expectedRevision:1}),{code:'INVALID_SUGGESTION'});});

test('optional processing note is bounded on update and accepts old backup rows',()=>{
 const parse=payload=>parseSuggestionCommand('PATCH',id,{...e(payload),expectedRevision:1});
 const processingNote='👩‍👩‍👧‍👦'.repeat(5000);
 assert.equal(parse({processingNote}).payload.processingNote,processingNote);
 assert.equal(parse({processingNote:''}).payload.processingNote,'');
 assert.throws(()=>parse({processingNote:processingNote+'x'}),{code:'INVALID_SUGGESTION'});
 assert.throws(()=>parse({processingNote:null}),{code:'INVALID_SUGGESTION'});
 assert.throws(()=>parseSuggestionCommand('PUT',id,e({title:'新建议',description:'',processingNote:''})),{code:'INVALID_SUGGESTION'});
 const old={id,authorRole:null,title:'旧建议',description:'',status:'idea',createdAt:null,updatedAt:null,completedAt:null,legacyOrder:0};
 const row=payload=>({id,payload_json:JSON.stringify(payload),source_json:'{}',revision:1,updated_at:0});
 assert.equal(validSuggestionRow(row(old)),true);
 assert.equal(validSuggestionRow(row({...old,processingNote})),true);
 assert.equal(validSuggestionRow(row({...old,processingNote:[]})),false);
});
