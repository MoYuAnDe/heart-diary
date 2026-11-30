param([Parameter(Mandatory=$true)][string]$GradleLib,[Parameter(Mandatory=$true)][string]$GradleCache,[string]$OutputName='green')
$ErrorActionPreference='Stop'
if($OutputName -notmatch '^[a-z0-9-]+$'){throw 'Invalid output name'}
$root=[IO.Path]::GetFullPath("$PSScriptRoot/../..")
$lib=[IO.Path]::GetFullPath($GradleLib)
$java='java'
$out="$root/.cache/reference-stickers/$OutputName"
New-Item -ItemType Directory -Path $out -Force | Out-Null
$coroutines="$GradleCache/caches/modules-2/files-2.1/org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.8.0/ac1dc37a30a93150b704022f8d895ee1bd3a36b3/kotlinx-coroutines-core-jvm-1.8.0.jar"
$kotlinCache="$GradleCache/caches/modules-2/files-2.1/org.jetbrains.kotlin"
function CachedJar([string]$Name,[string]$Version='2.2.21'){$matches=@(Get-ChildItem -LiteralPath "$kotlinCache/$Name/$Version" -Recurse -Filter "$Name-$Version.jar");if($matches.Count -ne 1){throw "Missing cached $Name $Version"};return $matches[0].FullName}
$stdlib=CachedJar 'kotlin-stdlib'
$compiler=@((CachedJar 'kotlin-compiler-embeddable'),$stdlib,(CachedJar 'kotlin-script-runtime'),(CachedJar 'kotlin-reflect' '1.6.10'),(CachedJar 'kotlin-daemon-embeddable'),$coroutines,"$lib/annotations-24.0.1.jar") -join ';'
$cp=@($stdlib,$coroutines) -join ';'
$sources=@("$root/android/app/src/main/java/cn/heartdiary/m1/lab/media/StickerCacheLayout.kt","$root/android/app/src/main/java/cn/heartdiary/m1/lab/media/StickerFlights.kt","$root/android/host-tests/reference-cache/StickerCacheTest.kt")
& $java -cp $compiler org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath $cp -d "$out/classes" @sources 2>&1 | Tee-Object -FilePath "$out/compile.txt"
if($LASTEXITCODE){exit $LASTEXITCODE}
& $java -cp "$out/classes;$cp" cn.heartdiary.m1.lab.media.StickerCacheTestKt 2>&1 | Tee-Object -FilePath "$out/tests.txt"
exit $LASTEXITCODE
