import test from 'node:test';import assert from 'node:assert/strict';
let modules;try{modules=await import('../src/backup/modules.mjs')}catch(e){if(e.code!=='ERR_MODULE_NOT_FOUND')throw e}
test('backup module declaration binds complete field/catalog schemas and rejects unsupported modules/versions',()=>{
 assert.equal(typeof modules?.backupModule,'function');for(const name of ['entries','entry-moods','stickers']){const m=modules.backupModule(name,1);assert.ok(m.columns.length);assert.ok(m.relations);assert.equal(typeof m.validate,'function')}
 assert.throws(()=>modules.backupModule('credentials',1),/UNSUPPORTED_MODULE/);assert.throws(()=>modules.backupModule('entries',99),/UNSUPPORTED_MODULE/);
});
test('schema2 field/catalog whitelist uses independent read-only snapshot and actual empty-root HTTP restore',async()=>{const {fieldProtection}=await import('./support/entry-fields-protection.mjs');const r=await fieldProtection();assert.equal(r.emptyRootRestored,true);assert.equal(r.oldTokenRejected,true);assert.equal(r.backupUid,10002)});
