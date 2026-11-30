import assert from 'node:assert/strict';
// HTTP-only page traversal: independent restore must compare every list item and
// every complete source detail rather than treating page one as all history.
export async function allNotePages(get){const notes=[],cursors=new Set();let cursor=null,today;do{const page=await get('/api/v2/small-notes'+(cursor===null?'':'?cursor='+encodeURIComponent(cursor)));assert.ok(Array.isArray(page.notes));assert.ok(page.notes.length<=20);assert.ok(page.nextCursor===null||typeof page.nextCursor==='string');today??=page.today;notes.push(...page.notes);cursor=page.nextCursor;if(cursor!==null){assert.equal(cursors.has(cursor),false,'notes cursor must make progress');cursors.add(cursor)}}while(cursor!==null);assert.equal(new Set(notes.map(n=>n.id)).size,notes.length);return {today,notes,nextCursor:null}}
export async function allNoteDetails(get,notes){return Promise.all(notes.map(n=>get('/api/v2/small-notes/'+encodeURIComponent(n.id))))}
