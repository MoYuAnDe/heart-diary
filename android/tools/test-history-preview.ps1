param([string]$OutputName='green',[Parameter(Mandatory=$true)][string]$GradleLib)
$ErrorActionPreference='Stop'
if($OutputName -notmatch '^[a-z0-9-]+$'){throw 'Invalid output name'}
$workspace=[IO.Path]::GetFullPath("$PSScriptRoot/../..")
$out="$workspace/.cache/ux-1064-history-preview/$OutputName"
New-Item -ItemType Directory -Path $out -Force | Out-Null
$sources=@("$workspace/android/app/src/main/java/cn/heartdiary/m1/lab/ui/HistoryPreview.kt","$workspace/android/host-tests/read-visibility/Json.kt","$workspace/android/host-tests/history-preview/HistoryPreviewTest.kt")
$lib=[IO.Path]::GetFullPath($GradleLib)
$java='java'
$classpath="$lib/kotlin-stdlib-2.0.21.jar;$lib/groovy-3.0.22.jar;$lib/groovy-json-3.0.22.jar"
& $java -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath $classpath -d "$out/classes" @sources 2>&1 | Tee-Object -FilePath "$out/compile.txt"
if($LASTEXITCODE -ne 0){exit $LASTEXITCODE}
& $java -cp "$out/classes;$classpath" cn.heartdiary.m1.lab.ui.HistoryPreviewTestKt 2>&1 | Tee-Object -FilePath "$out/tests.txt"
exit $LASTEXITCODE
