param([Parameter(Mandatory=$true)][string]$GradleLib,[Parameter(Mandatory=$true)][string]$GradleCache,[string]$OutputName='green',[switch]$FlushOnly,[switch]$CatalogOnly)
$ErrorActionPreference='Stop'
if($OutputName -notmatch '^[a-z0-9-]+$'){throw 'Invalid output name'}
$root=[IO.Path]::GetFullPath("$PSScriptRoot/../..")
$lib=[IO.Path]::GetFullPath($GradleLib)
$java='java'
$out="$root/.cache/editor-durability-20261114/$OutputName"
New-Item -ItemType Directory -Path $out -Force | Out-Null
$compiled="$root/android/app/build/tmp/kotlin-classes/release"
if(!(Test-Path -LiteralPath "$compiled/cn/heartdiary/m1/lab/data/PageData.class")){throw 'Build release dependency classes before running this host check'}
$coroutines="$GradleCache/caches/modules-2/files-2.1/org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.8.0/ac1dc37a30a93150b704022f8d895ee1bd3a36b3/kotlinx-coroutines-core-jvm-1.8.0.jar"
$kotlinCache="$GradleCache/caches/modules-2/files-2.1/org.jetbrains.kotlin"
function CachedJar([string]$Name,[string]$Version='2.2.21'){$matches=@(Get-ChildItem -LiteralPath "$kotlinCache/$Name/$Version" -Recurse -Filter "$Name-$Version.jar");if($matches.Count -ne 1){throw "Missing cached $Name $Version"};return $matches[0].FullName}
$stdlib=CachedJar 'kotlin-stdlib'
$compiler=@((CachedJar 'kotlin-compiler-embeddable'),$stdlib,(CachedJar 'kotlin-script-runtime'),(CachedJar 'kotlin-reflect' '1.6.10'),(CachedJar 'kotlin-daemon-embeddable'),$coroutines,"$lib/annotations-24.0.1.jar") -join ';'
$cp=@($compiled,"$root/android/app/build/intermediates/javac/release/compileReleaseJavaWithJavac/classes","$env:ANDROID_SDK_ROOT/platforms/android-35/android.jar",$stdlib,"$lib/groovy-3.0.22.jar","$lib/groovy-json-3.0.22.jar",$coroutines) -join ';'
$model=Get-Content -LiteralPath "$root/android/app/src/main/java/cn/heartdiary/m1/lab/ui/DiaryScreenModel.kt" -Raw
function Member([string]$Name){$m=[regex]::Match($model,'(?ms)^ (?:internal |private |suspend )*fun '+$Name+'\(.*?(?=^ (?:internal |private |suspend )*(?:fun |val |var )|^\})');if(!$m.Success){throw "Missing model member $Name"};return $m.Value}
$members=@((Member 'registerEditorInput'),(Member 'flushPending'),(Member 'flushBeforeDeviceCheck'))
if($model -match 'fun flushEditorInput\('){$members+=Member 'flushEditorInput'}
if($model -match 'fun cancelEditorLeaving\('){$members+=Member 'cancelEditorLeaving'}
$flushHost=(Get-Content -LiteralPath "$root/android/host-tests/EditorFlushTest.kt" -Raw).Replace(' // PRODUCTION_MEMBERS',($members -join [Environment]::NewLine))
[IO.File]::WriteAllText("$out/EditorFlushTest.kt",$flushHost)
$sources=@("$root/android/host-tests/read-visibility/Json.kt","$out/EditorFlushTest.kt")
$model=Get-Content -LiteralPath "$root/android/app/src/main/java/cn/heartdiary/m1/lab/LabEngine.kt" -Raw
$catalogHost=(Get-Content -LiteralPath "$root/android/host-tests/CatalogRejectionTest.kt" -Raw).Replace(' // PRODUCTION_DELIVERY',(Member 'deliverSubmitted'))
$repair=if($model -match 'fun reviewCatalogRejection\('){(@('isDiarySaveCheckState','editorOperation','canCheckDiarySave','reviewCatalogRejection','checkDiarySave') | ForEach-Object { Member $_ }) -join [Environment]::NewLine}else{' suspend fun reviewCatalogRejection(stamp:RequestStamp,id:String):String=error("Catalog repair is unavailable")'}
$catalogHost=$catalogHost.Replace(' // PRODUCTION_REPAIR',$repair.Replace('a:AccountRow','a:CatalogAccount'))
$catalogHost=$catalogHost.Replace(' // PRODUCTION_ACK',(Member 'applyAck'))
[IO.File]::WriteAllText("$out/CatalogRejectionTest.kt",$catalogHost)
if($CatalogOnly){$sources=@("$root/android/host-tests/read-visibility/Json.kt","$out/CatalogRejectionTest.kt")}
elseif(!$FlushOnly){$sources+=@("$root/android/app/src/main/java/cn/heartdiary/m1/lab/data/CoupleRepository.kt","$root/android/host-tests/EditorDurabilityTest.kt","$root/android/host-tests/EditorDurabilityUri.kt","$out/CatalogRejectionTest.kt")}
& $java -cp $compiler org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect "-Xfriend-paths=$compiled" -classpath $cp -d "$out/classes" @sources 2>&1 | Tee-Object -FilePath "$out/compile.txt"
if($LASTEXITCODE){exit $LASTEXITCODE}
if(!$FlushOnly -and !$CatalogOnly){
 & $java -cp "$out/classes;$cp" cn.heartdiary.m1.lab.data.EditorDurabilityTestKt 2>&1 | Tee-Object -FilePath "$out/profile-tests.txt"
 if($LASTEXITCODE){exit $LASTEXITCODE}
}
if(!$CatalogOnly){
 & $java -cp "$out/classes;$cp" cn.heartdiary.m1.lab.ui.EditorFlushTestKt 2>&1 | Tee-Object -FilePath "$out/navigation-tests.txt"
 if($LASTEXITCODE){exit $LASTEXITCODE}
}
if(!$FlushOnly){& $java -cp "$out/classes;$cp" cn.heartdiary.m1.lab.CatalogRejectionTestKt 2>&1 | Tee-Object -FilePath "$out/catalog-tests.txt"}
exit $LASTEXITCODE
