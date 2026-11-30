param([Parameter(Mandatory=$true)][string]$GradleLib,[Parameter(Mandatory=$true)][string]$GradleCache,[string]$OutputName='green',[switch]$BoundedOnly)
$ErrorActionPreference='Stop'
if($OutputName -notmatch '^[a-z0-9-]+$'){throw 'Invalid output name'}
$root=[IO.Path]::GetFullPath("$PSScriptRoot/../..")
$lib=[IO.Path]::GetFullPath($GradleLib)
$java='java'
$out="$root/.cache/mobile-network-1065-20261114/$OutputName"
New-Item -ItemType Directory -Path $out -Force | Out-Null
$compiled="$root/android/app/build/tmp/kotlin-classes/release"
if(!(Test-Path -LiteralPath "$compiled/cn/heartdiary/m1/lab/data/PageData.class")){throw 'Current release classes are required for unchanged domain dependencies'}
$coroutines="$GradleCache/caches/modules-2/files-2.1/org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.8.0/ac1dc37a30a93150b704022f8d895ee1bd3a36b3/kotlinx-coroutines-core-jvm-1.8.0.jar"
$kotlinCache="$GradleCache/caches/modules-2/files-2.1/org.jetbrains.kotlin"
function CachedJar([string]$Name,[string]$Version='2.2.21'){$matches=@(Get-ChildItem -LiteralPath "$kotlinCache/$Name/$Version" -Recurse -Filter "$Name-$Version.jar");if($matches.Count -ne 1){throw "Missing cached $Name $Version"};return $matches[0].FullName}
$stdlib=CachedJar 'kotlin-stdlib'
$compiler=@((CachedJar 'kotlin-compiler-embeddable'),$stdlib,(CachedJar 'kotlin-script-runtime'),(CachedJar 'kotlin-reflect' '1.6.10'),(CachedJar 'kotlin-daemon-embeddable'),$coroutines,"$lib/annotations-24.0.1.jar") -join ';'
$cp=@($compiled,"$root/android/app/build/intermediates/javac/release/compileReleaseJavaWithJavac/classes","$env:ANDROID_SDK_ROOT/platforms/android-35/android.jar",$stdlib,"$lib/groovy-3.0.22.jar","$lib/groovy-json-3.0.22.jar",$coroutines) -join ';'
$sources=@("$root/android/host-tests/read-visibility/Json.kt","$root/android/app/src/main/java/cn/heartdiary/m1/lab/sync/EndpointPolicy.kt","$root/android/app/src/main/java/cn/heartdiary/m1/lab/sync/LabApi.kt","$root/android/app/src/main/java/cn/heartdiary/m1/lab/media/MediaHttp.kt")+@(Get-ChildItem -LiteralPath "$root/android/host-tests/mobile-network" -Filter '*.kt' | ForEach-Object FullName)
$policy="$root/android/app/src/main/java/cn/heartdiary/m1/lab/sync/HttpTimeouts.kt"
if(Test-Path -LiteralPath $policy){$sources += $policy}
& $java -cp $compiler org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect "-Xfriend-paths=$compiled" -classpath $cp -d "$out/classes" @sources 2>&1 | Tee-Object -FilePath "$out/compile.txt"
if($LASTEXITCODE){exit $LASTEXITCODE}
# Production transport sources are compiled above and placed before release classes.
# Test-only BuildConfig and ProxySelector keep all network I/O on a synthetic random port.
$testArgs=@()
if($BoundedOnly){$testArgs+= '--bounded-only'}
& $java --add-modules jdk.httpserver -cp "$out/classes;$cp" cn.heartdiary.m1.lab.sync.MobileNetworkTransportTestKt @testArgs 2>&1 | Tee-Object -FilePath "$out/tests.txt"
exit $LASTEXITCODE
