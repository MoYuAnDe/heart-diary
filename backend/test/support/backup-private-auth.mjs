import fs from 'node:fs';import crypto from 'node:crypto';
if(process.platform!=='linux'||process.getuid()!==10002||process.getgid()!==10003)throw Error('PRIVATE_AUTH_WRITER_IDENTITY');
const auth=fs.readFileSync(0);if(auth.length>8192)throw Error('PRIVATE_AUTH_LIMIT');const v=JSON.parse(auth);if(!Array.isArray(v.canaries)||v.canaries.length!==1||!v.canaries[0]||typeof v.oldEpoch!=='string'||typeof v.oldOperationId!=='string')throw Error('PRIVATE_AUTH_INVALID');
fs.writeFileSync('/vault/b1-negative-auth.json',auth,{flag:'wx',mode:0o640});fs.writeFileSync('/vault/b1-negative-auth-proof.json',JSON.stringify({bytes:auth.length,sha256:crypto.createHash('sha256').update(auth).digest('hex')}),{flag:'wx',mode:0o640});console.log(JSON.stringify({written:true,uid:process.getuid(),count:1}));
