param([Parameter(Mandatory=$true)][string]$GradleLib,[Parameter(Mandatory=$true)][string]$GradleCache,[ValidateSet('all','catalog','media','moods')][string]$Scenario='all')
$ErrorActionPreference='Stop'
$runners=[ordered]@{catalog='test-reference-catalog.ps1';media='test-reference-stickers.ps1';moods='test-daily-mood-selector.ps1'}
foreach($item in $runners.Keys){
 if($Scenario -ne 'all' -and $Scenario -ne $item){continue}
 $runnerArgs=@('-NoProfile','-File',"$PSScriptRoot/$($runners[$item])",'-GradleLib',$GradleLib)
 if($item -ne 'catalog'){$runnerArgs+=@('-GradleCache',$GradleCache)}
 & pwsh @runnerArgs
 if($LASTEXITCODE){exit $LASTEXITCODE}
}
if($Scenario -in @('all','moods')){
 & node "$PSScriptRoot/../../tools/export-daily-mood-options.mjs" --check
 if($LASTEXITCODE){exit $LASTEXITCODE}
}
