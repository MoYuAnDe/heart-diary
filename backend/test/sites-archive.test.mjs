import assert from 'node:assert/strict';
import fs from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {spawnSync} from 'node:child_process';
import test from 'node:test';
import {readSitesArchive} from '../src/import/sites-archive.mjs';

test('requires the exact original Sites set and verifies manifest, local checksums and media bytes',async t=>{
  const root=fs.mkdtempSync(join(tmpdir(),'hd-sites-archive-'));
  t.after(()=>fs.rmSync(root,{recursive:true,force:true}));
  const script=`
import sys,json,hashlib,zipfile,pathlib
p=pathlib.Path(sys.argv[1])
b=json.dumps(dict(diary=dict(id="couple-lab",payload=dict(entries=[])))).encode()
img=b"synthetic bytes"
def meta(b): return dict(size=len(b),sha256=hashlib.sha256(b).hexdigest())
files=[dict(fileKey="photo",backupPath="files/diary/images/photo",category="diary/images",contentType="image/png",**meta(img))]
parts=[dict(index=0,name="heart-diary-data.zip",files=[],bytes=0),dict(index=1,name="heart-diary-files-0001.zip",files=["photo"],bytes=len(img))]
m=dict(format="heart-diary-backup",formatVersion=1,schemaVersion=14,backupId="synthetic",complete=True,databaseSnapshotAt="2026-11-10T06:08:20.158Z",timezone="Asia/Shanghai",dataSha256=meta(b)["sha256"],totalBytes=len(img),counts=dict(entries=0),files=files,parts=parts)
(p/"manifest.json").write_text(json.dumps(m))
for part, members in zip(parts,[{"data.json":b},{files[0]["backupPath"]:img}]):
 with zipfile.ZipFile(p/part["name"],"w") as z:
  z.writestr("volume.json",json.dumps(dict(format=m["format"],formatVersion=1,backupId="synthetic",index=part["index"],name=part["name"])))
  z.writestr("checksums.json",json.dumps({k:meta(v) for k,v in members.items()}))
  for k,v in members.items(): z.writestr(k,v)
`;
  assert.equal(spawnSync('python3',['-c',script,root]).status,0);
  const pass=await readSitesArchive(root);
  assert.equal(pass.inventory.files,1);
  assert.equal(pass.inventory.entries,0);
  const manifestFile=join(root,'manifest.json'),original=fs.readFileSync(manifestFile,'utf8');
  fs.writeFileSync(manifestFile,JSON.stringify({...JSON.parse(original),databaseSnapshotAt:'not-a-date'}));
  await assert.rejects(readSitesArchive(root),/SITES_SNAPSHOT_INVALID/);
  fs.writeFileSync(manifestFile,original);
  fs.renameSync(join(root,'heart-diary-files-0001.zip'),join(root,'missing.zip'));
  await assert.rejects(readSitesArchive(root),/SITES_PART_MISSING/);
});
