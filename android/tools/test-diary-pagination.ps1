param([Parameter(Mandatory=$true)][string]$GradleLib)
$ErrorActionPreference = 'Stop'
$workspace = [IO.Path]::GetFullPath("$PSScriptRoot/../..")
$source = "$workspace/android/app/src/main/java/cn/heartdiary/m1/lab"
$java = 'java'
$out = "$env:TEMP/heartdiary-pagination-" + [guid]::NewGuid().ToString('N')
New-Item -ItemType Directory -Path $out | Out-Null
$allowlist = @(Get-Content -LiteralPath "$source/sync/LabApi.kt" | Where-Object{$_ -match '^internal fun allowedLabApiPath\('})
if($allowlist.Count -ne 1){throw 'Expected one production allowedLabApiPath method'}
@('package cn.heartdiary.m1.lab.sync', $allowlist[0]) | Set-Content -Encoding utf8 "$out/Allowlist.kt"
$classpath = "$GradleLib/kotlin-stdlib-2.0.21.jar;$GradleLib/groovy-3.0.22.jar;$GradleLib/groovy-json-3.0.22.jar;$GradleLib/kotlinx-coroutines-core-jvm-1.6.4.jar"
$sources = @("$source/data/StoryReading.kt", "$workspace/android/host-tests/read-visibility/Json.kt", "$out/Allowlist.kt")
if(Test-Path -LiteralPath "$source/data/DiaryPagination.kt"){$sources += "$source/data/DiaryPagination.kt"}
$sources += @("$source/data/DiaryReadRepository.kt", "$source/data/PrivateReads.kt", "$source/data/HomeReadContext.kt")
$repositoryHost = Get-Content -Raw -LiteralPath "$workspace/android/host-tests/diary-pagination/RepositoryHost.kt"
$validation = @(Get-Content -LiteralPath "$source/data/DiaryRepository.kt" | Where-Object{$_ -match '^ internal fun validateEntry\(' -or $_ -match '^internal fun checkedEntryId\('})
if($validation.Count -ne 2){throw 'Expected the production entry validator and ID validator'}
[IO.File]::WriteAllText("$out/RepositoryHost.kt",$repositoryHost.Replace('    // PRODUCTION_ENTRY_VALIDATION',($validation -join [Environment]::NewLine)))
$sources += "$out/RepositoryHost.kt"
$sources += @(Get-ChildItem -LiteralPath "$workspace/android/host-tests/diary-pagination" -Filter '*.kt' | Where-Object Name -ne 'RepositoryHost.kt' | ForEach-Object FullName)
& $java -cp "$GradleLib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath $classpath -d "$out/classes" @sources
if($LASTEXITCODE -ne 0){exit $LASTEXITCODE}
& $java -cp "$out/classes;$classpath" cn.heartdiary.m1.lab.data.DiaryPaginationTestKt "$workspace/protocol/fixtures/arch-02/diary-pagination.json"
if($LASTEXITCODE -ne 0){exit $LASTEXITCODE}
& $java -cp "$out/classes;$classpath" cn.heartdiary.m1.lab.data.DiaryReadRepositoryTestKt "$workspace/protocol/fixtures/arch-02/diary-pagination.json"
exit $LASTEXITCODE
