param([string]$OutputName='green',[string]$SourceRevision,[Parameter(Mandatory=$true)][string]$GradleLib)
$ErrorActionPreference='Stop'
if($OutputName -notmatch '^[a-z0-9-]+$'){throw 'Invalid output name'}
if($SourceRevision -and $SourceRevision -notmatch '^[a-fA-F0-9]{7,40}$'){throw 'Pass a commit ID'}
$workspace=[IO.Path]::GetFullPath("$PSScriptRoot/../..")
$out="$workspace/.cache/ux-1064-album-viewer/$OutputName"
New-Item -ItemType Directory -Path $out -Force | Out-Null
$relative='android/app/src/main/java/cn/heartdiary/m1/lab/media/AlbumViewerSession.kt'
$production=if($SourceRevision){(git -C $workspace show "$($SourceRevision):$relative") -join "`n"}else{Get-Content -Raw -LiteralPath "$workspace/$relative"}
if($SourceRevision -and $LASTEXITCODE -ne 0){throw 'Unable to read baseline'}
# The real session runs unchanged except for replacing the Android main dispatcher.
# All HTTP/file/bitmap boundaries are synthetic; no service, photos, or credentials are read.
[IO.File]::WriteAllText("$out/AlbumViewerSession.kt",$production.Replace('Dispatchers.Main.immediate','Dispatchers.Unconfined'),[Text.UTF8Encoding]::new($false))
# The historical baseline has no non-advancing API; keep its original seven-case red run usable.
$cursorRetry=$production -match 'fun more\(advance:Boolean'
$sources=@("$out/AlbumViewerSession.kt","$workspace/android/host-tests/read-visibility/Json.kt")+@(Get-ChildItem -LiteralPath "$workspace/android/host-tests/album-viewer" -Filter '*.kt' | Where-Object {$cursorRetry -or $_.Name -ne 'AlbumViewerCursorRetryTest.kt'} | ForEach-Object FullName)
$lib=[IO.Path]::GetFullPath($GradleLib)
$java='java'
$classpath="$lib/kotlin-stdlib-2.0.21.jar;$lib/kotlinx-coroutines-core-jvm-1.6.4.jar;$lib/groovy-3.0.22.jar;$lib/groovy-json-3.0.22.jar"
& $java -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath $classpath -d "$out/classes" @sources 2>&1 | Tee-Object -FilePath "$out/compile.txt"
if($LASTEXITCODE -ne 0){exit $LASTEXITCODE}
& $java -cp "$out/classes;$classpath" cn.heartdiary.m1.lab.media.AlbumViewerTestKt 2>&1 | Tee-Object -FilePath "$out/tests.txt"
if($LASTEXITCODE -ne 0){exit $LASTEXITCODE}
if($cursorRetry){& $java -cp "$out/classes;$classpath" cn.heartdiary.m1.lab.media.AlbumViewerCursorRetryTest 2>&1 | Tee-Object -FilePath "$out/tests.txt" -Append}
exit $LASTEXITCODE
