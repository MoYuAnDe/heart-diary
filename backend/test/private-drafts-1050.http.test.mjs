import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import crypto from 'node:crypto';
import {publication,startBusiness,sha,uid} from './support/business-lab.mjs';

const list='/api/v2/private-drafts';
const entry=(lab,ctx,id)=>({
  apiVersion:2,...lab.command(ctx,{entryId:id,date:'2026-11-10',time:null,text:'synthetic formal',
    why:'',mood:null,moodOptionId:null,stickerId:null,favorite:false,memorial:false,photos:[],expectedOrderRevision:0}),
});
const expect=(response,status,code)=>{
  assert.equal(response.status,status);
  if(code)assert.equal(response.data.code,code);
  return response.data;
};

test('device-bound A and B sync; C and admin are isolated; a lost formal response replays',async(timeline)=>{
  assert.equal(publication.schemaVersion,19);
  const lab=await startBusiness({requireDeviceBinding:true});
  try{
    const admin=await lab.login('admin');
    const adminPassword=JSON.parse(fs.readFileSync('/publication/bootstrap.json')).admin;
    async function bind(role){
      const installationId=uid('install'),keys=crypto.generateKeyPairSync('ec',{namedCurve:'prime256v1'});
      const publicKey=keys.publicKey.export({type:'spki',format:'der'}).toString('base64');
      async function authenticate(purpose){
        const body={installationId,purpose,...(purpose==='register'?{publicKey}:{})};
        const challenge=expect(await lab.request('POST','/api/v2/device-auth/challenge',body),200);
        const signature=crypto.sign('sha256',Buffer.from(challenge.payload,'base64'),keys.privateKey).toString('base64');
        return expect(await lab.request('POST','/api/v2/device-auth/complete',{challengeId:challenge.challengeId,signature}),200);
      }
      await authenticate('register');
      async function rebind(targetRole,expectedBindingGeneration){
        expect(await lab.request('POST','/api/v2/account-security/bind-installation',
          {installationId,targetRole,expectedBindingGeneration,adminPassword},admin),200);
        return authenticate('session');
      }
      return {ctx:await rebind(role,0),rebind};
    }
    const one=await bind('peng'),two=await bind('peng'),other=await bind('ping');
    const a=one.ctx,b=two.ctx,c=other.ctx;
    const id=uid('draft'),draft=list+'/diary/'+id,formal='/api/v2/entries/'+id;
    const bytes=Buffer.from('synthetic private attachment'),hash=sha(bytes),file='/api/v2/private-draft-files/'+hash;
    const make=(mutationId,editedAt,parentMutationId=null,attachments=[])=>({
      mutationId,editedAt,parentMutationId,attachments,targetId:id,state:'active',
      content:{body:{text:mutationId,date:'2026-11-10',mood:'calm',stickerId:'sample'},fileMimes:attachments.map(()=> 'image/jpeg')},
    });
    expect(await lab.request('GET',list),401,'UNAUTHENTICATED');
    expect(await lab.request('GET',list,undefined,admin),403,'FORBIDDEN');
    expect(await lab.request('GET',list+'?after=1&ownerId=peng',undefined,c),400,'INVALID_CURSOR');
    assert.equal((await lab.raw('HEAD',file,undefined,a)).status,404);
    assert.equal((await lab.raw('PUT',file,bytes,a)).status,200);
    assert.equal((await lab.raw('HEAD',file,undefined,b)).headers.get('content-length'),String(bytes.length));
    assert.equal((await lab.raw('GET',file,undefined,c)).status,404);
    const t=Date.now(),initial=make('initial',t-5000,null,[hash]),remoteEdit=make('remote-edit',t-1000,'initial');
    expect(await lab.request('PUT',draft,initial,a),200);
    const bFirst=expect(await lab.request('GET',list+'?after=0',undefined,b),200);
    assert.equal(bFirst.rows[0].mutationId,'initial');
    assert.deepEqual(Buffer.from(await (await lab.raw('GET',file,undefined,b)).arrayBuffer()),bytes);
    assert.deepEqual(expect(await lab.request('GET',list,undefined,c),200).rows,[]);
    expect(await lab.request('PUT',draft,make('other',t),c),404,'NOT_FOUND');
    expect(await lab.request('GET',draft+'/revisions',undefined,c),404,'NOT_FOUND');
    expect(await lab.request('GET',formal,undefined,c),404,'NOT_FOUND');
    timeline.diagnostic('1. Bound A saved a private draft and original. Same-role B read both. Other-role C could not read, edit, or download them. No shared entry existed.');
    expect(await lab.request('PUT',draft,remoteEdit,b),200);
    assert.equal(expect(await lab.request('PUT',draft,make('old-late',t-3000,'initial'),a),200).current.mutationId,'remote-edit');
    assert.equal(expect(await lab.request('GET',list+'?after='+bFirst.cursor,undefined,a),200).rows[0].mutationId,'remote-edit');
    const restored=expect(await lab.request('GET',draft+'/revisions',undefined,b),200).rows.find(r=>r.mutationId==='initial');
    assert.deepEqual(restored.attachments,[hash]);
    timeline.diagnostic('2. B continued the draft. A uploaded its older edit later. The change feed kept B’s version and the prior attachment reference remained recoverable.');

    const headers={'X-Private-Draft-Id':id,'X-Private-Draft-Mutation':'remote-edit'},command=entry(lab,b,id);
    await lab.pauseAt('response.held');
    const held=lab.waitFor('response.held');
    const lost=lab.request('PUT',formal,command,b,headers).catch(()=>null);
    await held;
    await lab.kill();
    await lost;
    await lab.restart();
    const result=expect(await lab.request('GET','/api/v1/operations/'+command.operationId,undefined,b),200).result;
    assert.equal(expect(await lab.request('PUT',formal,entry(lab,a,id),a,headers),200).replayed,true);
    assert.equal(result.id,id);
    assert.equal(expect(await lab.request('GET',list,undefined,a),200).rows[0].state,'complete');
    assert.equal(expect(await lab.request('GET','/api/v2/entries',undefined,c),200).entries.length,1);
    timeline.diagnostic('3. B explicitly submitted the draft. After a killed response and service restart, the original receipt was available. A’s duplicate formal submission replayed the result. Exactly one shared entry was visible.');
    const legacyId=uid('legacy');
    expect(await lab.request('PUT','/api/v2/entries/'+legacyId,entry(lab,b,legacyId),b),200);
    const rebound=await one.rebind('ping',1);
    expect(await lab.request('GET',list,undefined,a),401,'UNAUTHENTICATED');
    assert.deepEqual(expect(await lab.request('GET',list,undefined,rebound),200).rows,[]);
    assert.equal((await lab.raw('GET',file,undefined,rebound)).status,404);
    timeline.diagnostic('4. A was rebound to C’s role. Its old token was rejected and its old draft and original remained inaccessible.');

    for(const largeId of ['large-one','large-two']){
      const body={...make(largeId,t),targetId:largeId,content:{body:{text:'x'.repeat(1_000_000)},fileMimes:[]}};
      expect(await lab.request('PUT',list+'/diary/'+largeId,body,rebound),200);
    }
    const largePage=expect(await lab.request('GET',list,undefined,c),200);
    assert.equal(largePage.rows[0].content.body.text.length,1_000_000);
    assert.equal(largePage.rows.length,1);
    assert.equal(largePage.more,true);
    const lastPage=expect(await lab.request('GET',list+'?after='+largePage.cursor,undefined,c),200);
    assert.equal(lastPage.rows[0].draftId,'large-two');
    assert.equal(lastPage.more,false);
  }finally{await lab.stop()}
});
