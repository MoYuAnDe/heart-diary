param([string]$OutputName='green',[switch]$Baseline,[Parameter(Mandatory=$true)][string]$GradleLib)
$ErrorActionPreference='Stop'
if($OutputName -notmatch '^[a-z0-9-]+$'){throw 'Invalid output name'}
$workspace=[IO.Path]::GetFullPath("$PSScriptRoot/../..")
$batch="$workspace/.cache/b2-entry-contract-20261105";$out="$batch/$OutputName"
New-Item -ItemType Directory -Path $out -Force | Out-Null
$lib=[IO.Path]::GetFullPath($GradleLib)
$java='java'
$source="$workspace/android/app/src/main/java/cn/heartdiary/m1/lab/data"
$repo=if($Baseline){"$batch/before/android/app/src/main/java/cn/heartdiary/m1/lab/data/EntryRepository.kt"}else{"$source/EntryRepository.kt"}
$sources=@($repo,"$source/DraftRepository.kt","$source/DiaryDraftContent.kt","$source/DraftContent.kt","$workspace/android/host-tests/read-visibility/Json.kt")+@(Get-ChildItem -LiteralPath "$workspace/android/host-tests/entry-submission" -Filter '*.kt' | ForEach-Object FullName)
if(Test-Path "$source/EntrySubmissionValidation.kt"){$sources+="$source/EntrySubmissionValidation.kt"}
$classpath="$lib/kotlin-stdlib-2.0.21.jar;$lib/kotlinx-coroutines-core-jvm-1.6.4.jar;$lib/groovy-3.0.22.jar;$lib/groovy-json-3.0.22.jar"
& $java -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath $classpath -d "$out/classes" @sources 2>&1 | Tee-Object -FilePath "$out/compile.txt"
if($LASTEXITCODE -ne 0){exit $LASTEXITCODE}
& $java -cp "$out/classes;$classpath" cn.heartdiary.m1.lab.data.EntrySubmissionTestKt "$workspace/protocol/fixtures/entry-submission-b2.json" "$out" 2>&1 | Tee-Object -FilePath "$out/tests.txt"
exit $LASTEXITCODE
