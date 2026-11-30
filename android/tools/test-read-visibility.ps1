param(
 [string]$OutputName='green',
 [switch]$Baseline,
 [string]$SourceRevision,
 [Parameter(Mandatory=$true)][string]$GradleLib
)
$ErrorActionPreference='Stop'
if($OutputName -notmatch '^[a-z0-9-]+$'){throw 'Invalid output name'}
if($SourceRevision -and ($Baseline -or $SourceRevision -notmatch '^[a-fA-F0-9]{7,40}$')){throw 'Pass a commit ID or use -Baseline for the historical B1 fixture'}
$workspace=[IO.Path]::GetFullPath("$PSScriptRoot/../..")
$batch="$workspace/.cache/b1-read-visibility-20261105"
$out="$batch/$OutputName"
New-Item -ItemType Directory -Path $out -Force | Out-Null
$lib=[IO.Path]::GetFullPath($GradleLib)
$java='java'
if(!(Test-Path -LiteralPath "$lib/kotlin-compiler-embeddable-2.0.21.jar")){throw 'Pass -GradleLib for the existing Gradle 8.12 library directory'}
$source='android/app/src/main/java/cn/heartdiary/m1/lab'
$before="$batch/before"
if($Baseline -and !(Test-Path -LiteralPath "$before/$source/LabEngine.kt")){
 $before="$workspace/.cache/b1-read-visibility-20261105/before"
}

function Get-ProductionFile([string]$Path,[switch]$Historical){
 if($SourceRevision){
  $lines=@(git -C $workspace --no-pager show "$($SourceRevision):$source/$Path")
  if($LASTEXITCODE -ne 0){throw "Unable to read $Path at $SourceRevision"}
  $copy=Join-Path $out (Split-Path -Leaf $Path)
  [IO.File]::WriteAllLines($copy,[string[]]$lines)
  return $copy
 }
 if($Baseline -and $Historical){return "$before/$source/$Path"}
 return "$workspace/$source/$Path"
}

function Get-KotlinMember([string[]]$Lines,[string]$Name){
 $starts=@(0..($Lines.Count-1) | Where-Object{$Lines[$_] -match ('^\s*(?:internal |private |suspend )*fun '+$Name+'\(')})
 if($starts.Count -ne 1){throw "Expected one production member $Name"}
 $start=$starts[0]
 $indent=[regex]::Escape([regex]::Match($Lines[$start],'^\s*').Value)
 $end=$start+1
 while($end -lt $Lines.Count -and $Lines[$end] -notmatch ("^$($indent)(?:internal |private |suspend )*(?:fun |val |var |class )|^\}")){
  $end++
 }
 return ($Lines[$start..($end-1)] -join [Environment]::NewLine).TrimEnd()
}

$repo=Get-ProductionFile 'data/NotificationsRepository.kt' -Historical
$engineSource=Get-ProductionFile 'LabEngine.kt' -Historical
# Compile the actual cache acceptance method against synthetic transaction/DAO IO.
# Extract the complete member and any production helpers it uses from the source under test.
$engineLines=@(Get-Content -Encoding utf8 -LiteralPath $engineSource)
$cacheMethod=Get-KotlinMember $engineLines 'writePageCache'
$cacheMembers=@($cacheMethod)
if($cacheMethod -match '\bstorePrivateCache\('){
 foreach($name in @('privateAccount','privateCache','storePrivateCache')){
  $cacheMembers+=Get-KotlinMember $engineLines $name
 }
}
$privateReads=Get-ProductionFile 'data/PrivateReads.kt'
$privateReadsSource=Get-Content -Encoding utf8 -Raw -LiteralPath $privateReads
$notificationsSource=Get-Content -Encoding utf8 -Raw -LiteralPath $repo
# The historical B1 comparison pairs its archived writer/repository with today's read cache.
$readsUsePorts=$privateReadsSource -match '\brequests\s*:\s*PageRequests'
$notificationsUsePorts=$notificationsSource -match '\bdata\s*:\s*PageData'
$usesPorts=$readsUsePorts -or $notificationsUsePorts
$pageData=''
if($usesPorts){
 $adapterSource=if($Baseline){Get-ProductionFile 'LabEngine.kt'}else{$engineSource}
 $adapterText=Get-Content -Encoding utf8 -Raw -LiteralPath $adapterSource
 $adapterMatch=[regex]::Match($adapterText,'(?ms)^[ \t]*internal val pageData\s*:\s*AppPageData\s*=\s*object\s*:\s*AppPageData\s*\{.*?^[ \t]?\}[ \t]*(?=\r?$)')
 if(!$adapterMatch.Success){throw 'Expected the production LabEngine.pageData declaration'}
 $pageData=$adapterMatch.Value
}
if($usesPorts -and $cacheMethod -notmatch '\baccept\s*:'){
 # Only the archived writer predates accept. The adapter may call it without an observation.
 $cacheMembers+=@'
 internal suspend fun writePageCache(stamp:RequestStamp,key:String,value:String,immutable:Boolean,current:()->Boolean,accept:(()->Boolean)?):Boolean {
  check(accept==null){"The historical cache writer has no acceptance argument"}
  return writePageCache(stamp,key,value,immutable,current)
 }
'@
}
$engineTemplate=Get-Content -LiteralPath "$workspace/android/host-tests/read-visibility/EngineHost.kt" -Raw
if($cacheMethod -match '\bfilterPageDrafts\(') {
 $engineTemplate=$engineTemplate.Replace('import cn.heartdiary.m1.lab.data.PrivateDraftForms',"import cn.heartdiary.m1.lab.data.filterPageDrafts`nimport cn.heartdiary.m1.lab.data.PrivateDraftForms")
}
$engineHost=$engineTemplate.Replace(' // PRODUCTION_PAGE_DATA',$pageData)
[IO.File]::WriteAllText("$out/EngineHost.kt",$engineHost.Replace(' // PRODUCTION_WRITE_PAGE_CACHE: runner inserts the real LabEngine method here.',($cacheMembers -join [Environment]::NewLine)))
$privateReadsArguments=if($readsUsePorts){'repo.data,repo.data,repo::current'}elseif($privateReadsSource -match 'class PrivateReads\(private val engine:LabEngine'){'repo.engine,repo::current'}else{'repo'}
$pageDataExpression=if($usesPorts){'engine.pageData'}else{'engine'}
$pageAccess=''
$notificationArguments='repo'
if($notificationsSource -match '\bpageAccess\s*:\s*PageAccess'){
 $pageFile=Get-ProductionFile 'data/DiaryPage.kt'
 $pageSource=Get-Content -Encoding utf8 -Raw -LiteralPath $pageFile
 $pageMatch=[regex]::Match($pageSource,'(?ms)^internal class PageAccess\(.*?^\}')
 if(!$pageMatch.Success){throw 'Expected the production PageAccess declaration'}
 $pageAccess=$pageMatch.Value
 $notificationData=if($notificationsUsePorts){'repo.engine.pageData'}else{'repo.engine'}
 $notificationArguments="$notificationData,"+'PageAccess(repo::current,{repo.state.value},{repo.state.value=it},{_,_->error("Unexpected draft removal")}),repo.privateReads'
}
[IO.File]::WriteAllLines("$out/FixtureBindings.kt",[string[]]@(
 'package cn.heartdiary.m1.lab.data'
 $pageAccess
 "internal fun fixturePageData(engine:cn.heartdiary.m1.lab.HostEngine)=$pageDataExpression"
 "internal fun fixturePrivateReads(repo:DiaryRepository)=PrivateReads($privateReadsArguments)"
 "internal fun fixtureNotifications(repo:DiaryRepository)=NotificationsRepository($notificationArguments)"
))
$formFile=Get-ProductionFile 'data/PrivateDraftForms.kt'
$sources=@(
 $repo
 Get-ProductionFile 'data/ReadVisibility.kt'
 $privateReads
 Get-ProductionFile 'data/StoryReading.kt'
 Get-ProductionFile 'data/HomeFeedbackPolicy.kt'
 $formFile
 "$out/EngineHost.kt"
 "$out/FixtureBindings.kt"
)+@(Get-ChildItem -LiteralPath "$workspace/android/host-tests/read-visibility" -Filter '*.kt' | Where-Object Name -ne 'EngineHost.kt' | ForEach-Object FullName)
if(Select-String -Quiet -LiteralPath $formFile -Pattern 'hasFormDraftContent') {
 $sources+=Get-ProductionFile 'data/DraftContent.kt'
}
if($privateReadsSource -match '\bhomeReadContext\(' -or $notificationsSource -match '\breadFailureKind\('){
 $sources+=Get-ProductionFile 'data/HomeReadContext.kt'
}
if($usesPorts){
 $sources+=@(Get-ProductionFile 'data/PageData.kt'; Get-ProductionFile 'AppPageData.kt')
}
$classpath="$lib/kotlin-stdlib-2.0.21.jar;$lib/kotlinx-coroutines-core-jvm-1.6.4.jar;$lib/groovy-3.0.22.jar;$lib/groovy-json-3.0.22.jar"
& $java -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath $classpath -d "$out/classes" @sources 2>&1 | Tee-Object -FilePath "$out/compile.txt"
if($LASTEXITCODE -ne 0){exit $LASTEXITCODE}
$failed=0
[IO.File]::WriteAllText("$out/tests.txt",'')
foreach($suite in @('ReadVisibilityTestKt','NotificationConcurrencyTestKt')){
 & $java -cp "$out/classes;$classpath" "cn.heartdiary.m1.lab.data.$suite" 2>&1 | Tee-Object -FilePath "$out/$suite-tests.txt" | Tee-Object -FilePath "$out/tests.txt" -Append
 if($LASTEXITCODE -ne 0){$failed=$LASTEXITCODE}
}
exit $failed
