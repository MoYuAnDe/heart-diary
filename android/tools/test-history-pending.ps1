param([string]$OutputName='green',[Parameter(Mandatory=$true)][string]$GradleLib)
$ErrorActionPreference='Stop'
if($OutputName -notmatch '^[a-z0-9-]+$'){throw 'Invalid output name'}
$workspace=[IO.Path]::GetFullPath("$PSScriptRoot/../..")
$out="$workspace/.cache/ux-1064-history-pending/$OutputName"
New-Item -ItemType Directory -Path $out -Force | Out-Null
$source="$workspace/android/app/src/main/java/cn/heartdiary/m1/lab"
$lines=@(Get-Content -LiteralPath "$source/ui/DiaryScreenModel.kt")
function Get-Method([string]$Name){
 $starts=@(0..($lines.Count-1)|Where-Object{$lines[$_] -match ('^ (?:private |internal |suspend )*fun '+$Name+'\(')})
 if($starts.Count -ne 1){throw "Expected exactly one $Name"}
 $start=$starts[0];$end=$start+1
 while($end -lt $lines.Count -and $lines[$end] -notmatch '^ (?:private |internal |suspend )*(?:fun |val |var )|^\}'){$end++}
 return ($lines[$start..($end-1)] -join "`n")
}
$methods=@('pendingChanges','shownChange','prepareChange','executeChange')
foreach($optional in @('acknowledgeChange','reviewPendingChange')){if($lines -match ('^ (?:private |internal |suspend )*fun '+$optional+'\(')){$methods+=$optional}}
$template=Get-Content -Raw -LiteralPath "$workspace/android/host-tests/history-pending/ModelHost.kt"
[IO.File]::WriteAllText("$out/ModelHost.kt",$template.Replace(' // PRODUCTION_METHODS',(($methods|ForEach-Object{Get-Method $_}) -join "`n")),[Text.UTF8Encoding]::new($false))
$sources=@("$out/ModelHost.kt","$source/data/ChangeConfirmation.kt","$source/ui/HistoryPreview.kt","$workspace/android/host-tests/read-visibility/Json.kt")+@(Get-ChildItem -LiteralPath "$workspace/android/host-tests/history-pending" -Filter '*.kt'|Where-Object Name -ne 'ModelHost.kt'|ForEach-Object FullName)
if(Test-Path -LiteralPath "$source/ui/HistoryRestoreReview.kt"){$sources+="$source/ui/HistoryRestoreReview.kt"}
$lib=[IO.Path]::GetFullPath($GradleLib);$java='java'
$classpath="$lib/kotlin-stdlib-2.0.21.jar;$lib/kotlinx-coroutines-core-jvm-1.6.4.jar;$lib/groovy-3.0.22.jar;$lib/groovy-json-3.0.22.jar"
& $java -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath $classpath -d "$out/classes" @sources 2>&1|Tee-Object -FilePath "$out/compile.txt"
if($LASTEXITCODE -ne 0){exit $LASTEXITCODE}
& $java -cp "$out/classes;$classpath" cn.heartdiary.m1.lab.ui.HistoryPendingTestKt 2>&1|Tee-Object -FilePath "$out/tests.txt"
exit $LASTEXITCODE
