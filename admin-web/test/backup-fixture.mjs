const counts = {add:0,replace:2,skip:3,conflict:0,tombstone:0,unsupported:0};
export const review = {
  conflictPolicy:'prefer-backup',stateHash:'review-state-hash',
  inventory:{snapshotAt:'2026-11-19T02:11:12Z',format:1,schema:14,volumes:23,files:344,fingerprint:'manifest-fingerprint'},
  preview:{source:'fixture-sites',conflictPolicy:'prefer-backup',counts,
    modules:{profile:{...counts,replace:2,skip:0},notification:{...counts,replace:0,skip:3}},
    authors:{peng:63,ping:64},verifiedAssets:2,removedPhotos:0,unusedMoods:0,unusedStickers:0,
    items:[{kind:'profile',id:'peng',action:'replace',reason:'BACKUP_PREFERRED'},
      {kind:'profile',id:'ping',action:'replace',reason:'BACKUP_PREFERRED'},
      ...['n1','n2','n3'].map(id=>({kind:'notification',id,action:'skip',reason:'ALREADY_IMPORTED'}))],
    profiles:[{role:'peng',name:'测试甲',avatarKey:'avatar-peng',avatarSha256:'a'.repeat(64)},
      {role:'ping',name:'测试乙',avatarKey:'avatar-ping',avatarSha256:'b'.repeat(64)}],
    archived:{monthlyMemories:2,monthlyMemoryEvents:29},
    warnings:[{code:'SITES_HISTORICAL_MISSING_ENTRY',id:'notice-old',sourceId:'entry-old',targetId:'historical-target'}],
    blocked:false,missingMedia:[],missingDerivatives:[],displayOnly:[],other:{}}
};
export const job = overrides => ({id:'sites-fixture-01',kind:'sites',state:'sites-review',target:'local-test',
  uploaded:24,createdAt:'2026-11-19T02:20:00Z',review:structuredClone(review),...overrides});
export const state = jobs => ({jobs,canBackup:true,canRehearse:true,canRestore:true,canSites:true,target:'local-test'});
