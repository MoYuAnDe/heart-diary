param([string]$OutputName='green',[Parameter(Mandatory=$true)][string]$GradleLib)
$ErrorActionPreference='Stop'
if($OutputName -notmatch '^[a-z0-9-]+$'){throw 'Invalid output name'}
$workspace=[IO.Path]::GetFullPath("$PSScriptRoot/../..")
$out="$workspace/.cache/ui-copy-20261113/$OutputName"
New-Item -ItemType Directory -Path $out -Force | Out-Null
$source="$workspace/android/app/src/main/java/cn/heartdiary/m1/lab/data"
$model=Get-Content -LiteralPath "$source/AlbumRepository.kt" | Where-Object {$_ -match '^data class AlbumForm\('}
if(@($model).Count -ne 1){throw 'Expected one production AlbumForm declaration'}
# Compile the actual model declaration, following the existing host-test extraction convention.
[IO.File]::WriteAllText("$out/AlbumForm.kt","package cn.heartdiary.m1.lab.data`nimport org.json.JSONObject`n$model`n",[Text.UTF8Encoding]::new($false))
$sources=@("$source/AlbumDateBatch.kt","$out/AlbumForm.kt")+@(Get-ChildItem -LiteralPath "$workspace/android/host-tests/album-date" -Filter '*.kt' | ForEach-Object FullName)
$lib=[IO.Path]::GetFullPath($GradleLib)
$java='java'
$classpath="$lib/kotlin-stdlib-2.0.21.jar"
& $java -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath $classpath -d "$out/classes" @sources 2>&1 | Tee-Object -FilePath "$out/compile.txt"
if($LASTEXITCODE -ne 0){exit $LASTEXITCODE}
& $java -cp "$out/classes;$classpath" cn.heartdiary.m1.lab.data.AlbumDateBatchTestKt 2>&1 | Tee-Object -FilePath "$out/tests.txt"
exit $LASTEXITCODE
