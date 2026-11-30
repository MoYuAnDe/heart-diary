param([string]$GradleLib)
$ErrorActionPreference='Stop'
$workspace=[IO.Path]::GetFullPath("$PSScriptRoot/../..")
if(!$GradleLib){
 if($env:GRADLE_USER_HOME){$gradleRoot=$env:GRADLE_USER_HOME}else{$gradleRoot="$HOME/.gradle"}
 $GradleLib=Get-ChildItem "$gradleRoot/wrapper/dists/gradle-8.12-bin/*/gradle-8.12/lib/kotlin-compiler-embeddable-2.0.21.jar" -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty DirectoryName
}
if(!$GradleLib -or !(Test-Path -LiteralPath "$GradleLib/kotlin-compiler-embeddable-2.0.21.jar")){throw 'Pass -GradleLib for the existing Gradle 8.12 library directory'}
$java='java'
$out="$workspace/.cache/reference-catalog-host"
New-Item -ItemType Directory -Path $out -Force | Out-Null
$sources="$workspace/android/app/src/main/java/cn/heartdiary/m1/lab"
$prefix='(?m)^(?:internal )?fun allowedLabApiPath\(.*$'
$pathRule=[regex]::Match((Get-Content -Raw -LiteralPath "$sources/sync/LabApi.kt"),$prefix).Value
if(-not $pathRule){throw 'Expected the production LabApi path validation function'}
$apiReply=[regex]::Match((Get-Content -Raw -LiteralPath "$sources/sync/LabApi.kt"),'(?m)^class ApiReply\(.*$').Value
$stamp=[regex]::Match((Get-Content -Raw -LiteralPath "$sources/LabEngine.kt"),'(?m)^data class RequestStamp\(.*$').Value
[IO.File]::WriteAllLines("$out/PathRule.kt",@('package cn.heartdiary.m1.lab.sync','import org.json.JSONObject',$apiReply,$pathRule))
[IO.File]::WriteAllLines("$out/RequestStamp.kt",@('package cn.heartdiary.m1.lab','import java.util.UUID',$stamp))
$classpath="$GradleLib/kotlin-stdlib-2.0.21.jar;$GradleLib/kotlinx-coroutines-core-jvm-1.6.4.jar;$GradleLib/groovy-3.0.22.jar;$GradleLib/groovy-json-3.0.22.jar"
$production=@("$sources/data/ReferenceCachePolicy.kt","$sources/data/ReferenceCatalogRepository.kt")
$hostSources=@(Get-ChildItem -LiteralPath "$workspace/android/host-tests/reference-cache/catalog" -Filter '*.kt' | ForEach-Object FullName)
if($hostSources.Count -ne 3){throw 'Expected catalog host tests and path fixture'}
& $java -cp "$GradleLib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath $classpath -d "$out/classes" "$out/PathRule.kt" "$out/RequestStamp.kt" "$workspace/android/host-tests/read-visibility/Json.kt" @hostSources @production
if($LASTEXITCODE -ne 0){exit $LASTEXITCODE}
& $java -cp "$out/classes;$classpath" cn.heartdiary.m1.lab.data.CatalogPathTestKt
if($LASTEXITCODE -ne 0){exit $LASTEXITCODE}
& $java -cp "$out/classes;$classpath" cn.heartdiary.m1.lab.data.ReferenceCatalogTestKt
exit $LASTEXITCODE
