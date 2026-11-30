param(
 [Parameter(Mandatory=$true)][string]$JavaHome,
 [Parameter(Mandatory=$true)][string]$GradleLib
)
$ErrorActionPreference='Stop'
$root=[IO.Path]::GetFullPath("$PSScriptRoot/../..")
$out=Join-Path $root '.cache/nas-validation/endpoint'
New-Item -ItemType Directory -Force -Path $out | Out-Null
$java=Join-Path $JavaHome 'bin/java.exe'
$jars=@(Get-ChildItem -LiteralPath $GradleLib -Filter '*.jar' | ForEach-Object FullName)
$stdlib=Join-Path $GradleLib 'kotlin-stdlib-2.0.21.jar'
& $java '-cp' ($jars -join [IO.Path]::PathSeparator) 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler' '-no-stdlib' '-no-reflect' '-classpath' $stdlib '-d' "$out/test.jar" "$root/android/app/src/main/java/cn/heartdiary/m1/lab/sync/EndpointPolicy.kt" "$root/android/host-tests/NasEndpointTest.kt"
if($LASTEXITCODE){throw 'Endpoint test compilation failed'}
& $java '-cp' ("$out/test.jar"+[IO.Path]::PathSeparator+$stdlib) 'cn.heartdiary.m1.lab.sync.NasEndpointTestKt'
if($LASTEXITCODE){throw 'Endpoint tests failed'}
