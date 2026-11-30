param([Parameter(Mandatory=$true)][string]$GradleLib)
$ErrorActionPreference = 'Stop'
$workspace = [IO.Path]::GetFullPath("$PSScriptRoot/../..")
$lib = [IO.Path]::GetFullPath($GradleLib)
$java = 'java'
$out = "$workspace/.cache/location-sharing/host-test"
$source = "$workspace/android/app/src/main/java/cn/heartdiary/m1/lab/location/LocationSharingPolicy.kt"
$tests = "$workspace/android/host-tests/LocationSharingPolicyTest.kt"
$classpath = "$lib/kotlin-stdlib-2.0.21.jar"
New-Item -ItemType Directory -Path $out -Force | Out-Null
$sources = @(@($source, $tests) | Where-Object { Test-Path -LiteralPath $_ })
& $java -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath $classpath -d $out @sources
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& $java -cp "$out;$classpath" cn.heartdiary.m1.lab.location.LocationSharingPolicyTestKt
exit $LASTEXITCODE
