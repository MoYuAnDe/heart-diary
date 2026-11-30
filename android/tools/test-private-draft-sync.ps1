param([Parameter(Mandatory=$true)][string]$GradleLib, [ValidateSet('loopback','nas')][string]$Endpoint='loopback')
$ErrorActionPreference = 'Stop'
$workspace = [IO.Path]::GetFullPath("$PSScriptRoot/../..")
$java = 'java'
$out = "$env:TEMP/heartdiary-private-draft-sync-" + [guid]::NewGuid().ToString('N')
New-Item -ItemType Directory -Path $out | Out-Null
$classpath = "$GradleLib/kotlin-stdlib-2.0.21.jar;$GradleLib/groovy-3.0.22.jar;$GradleLib/groovy-json-3.0.22.jar"
$source = "$workspace/android/app/src/main/java/cn/heartdiary/m1/lab/data"
$testOrigin=if($Endpoint -eq 'nas'){'https://selfhost.example.org'}else{'http://127.0.0.1:47831'}
@"
package cn.heartdiary.m1.lab
internal object BuildConfig { const val API_BASE = "$testOrigin" }
"@ | Set-Content -Encoding utf8 "$out/BuildConfig.kt"
$digest = Get-Content -LiteralPath "$source/PrivateReads.kt" | Select-String -Pattern '^internal fun cacheDigest' -Context 0,1
@("package cn.heartdiary.m1.lab.data", "import java.security.MessageDigest", $digest.Line, $digest.Context.PostContext) |
    Set-Content -Encoding utf8 "$out/CacheDigest.kt"
& $java -cp "$GradleLib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath $classpath -d "$out/classes" `
    "$source/PrivateDraftForms.kt" "$source/DraftContent.kt" "$workspace/android/host-tests/read-visibility/Json.kt" `
    "$source/DraftLedger.kt" "$source/PrivateDraftClock.kt" `
    "$workspace/android/host-tests/PrivateDraftFormsTest.kt" "$workspace/android/host-tests/PrivateDraftLedgerTest.kt" `
    "$workspace/android/host-tests/PrivateDraftClockTest.kt" "$out/BuildConfig.kt" "$out/CacheDigest.kt"
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
foreach ($main in @('PrivateDraftFormsTestKt', 'PrivateDraftLedgerTestKt', 'PrivateDraftClockTestKt')) {
    & $java -cp "$out/classes;$classpath" "cn.heartdiary.m1.lab.data.$main"
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}
