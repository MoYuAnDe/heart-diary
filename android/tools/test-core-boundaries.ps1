param([ValidateSet('A','B','C')][string]$Phase = 'C')
$ErrorActionPreference = 'Stop'
$root = "$PSScriptRoot/../app/src/main/java/cn/heartdiary/m1/lab"
$issues = [Collections.Generic.List[string]]::new()
$features = @(Get-ChildItem "$root/data","$root/media" -Filter '*.kt')
foreach ($file in $features) {
    if ((Get-Content $file.FullName -Raw) -match ':\s*DiaryRepository\b') {
        $issues.Add("$($file.Name) takes the entire diary repository")
    }
}
if (!(Test-Path "$root/ui/PageNavigation.kt")) {
    $issues.Add('PageNavigation must own the navigation stack in presentation')
}
if (Test-Path "$root/data/DiaryRepository.kt") {
    $diary = Get-Content "$root/data/DiaryRepository.kt" -Raw
    if ($diary -match '\b(fun\s+(go|back|start|scroll)|MutableStateFlow<DiaryPage>|mutableListOf<PageTarget>)\b') {
        $issues.Add('DiaryRepository owns navigation or screen state')
    }
}
foreach ($file in $features) {
    if ((Get-Content $file.FullName -Raw) -match 'import\s+cn\.heartdiary\.m1\.lab\.ui\.(DiaryScreenModel|PageNavigation)\b') {
        $issues.Add("$($file.Name) imports presentation navigation or screen state")
    }
}
if ($Phase -in @('B','C')) {
    $engine = Get-Content "$root/LabEngine.kt" -Raw
    if ($engine -match 'LabDatabase\.open|\bLabApi\(\)|WorkManager\.getInstance|OneTimeWorkRequestBuilder') {
        $issues.Add('LabEngine directly assembles infrastructure or schedules WorkManager')
    }
    if (!(Test-Path "$root/sync/SubmissionCoordinator.kt") -or
        (Get-Content "$root/data/PrivateDraftSync.kt" -Raw) -match ':\s*LabEngine\b') {
        $issues.Add('Frozen delivery and private draft sync need independent dependencies')
    }
}
if ($Phase -eq 'C') {
    foreach ($file in $features) {
        if ((Get-Content $file.FullName -Raw) -match ':\s*LabEngine\b') {
            $issues.Add("$($file.Name) takes the whole process engine")
        }
    }
    foreach ($file in Get-ChildItem "$root/ui" -Filter '*.kt') {
        if ((Get-Content $file.FullName -Raw) -match '\bengine\.(db|api|protection|sessions)\b') {
            $issues.Add("$($file.Name) reaches Room, HTTP or the content key through LabEngine")
        }
    }
    foreach ($owner in @(
        @('\bLabDatabase\.open\(','AppDependencies\.kt$','Room'),
        @('\bLabApi\(\)','AppDependencies\.kt$','JSON HTTP'),
        @('\bMediaHttp\(\)','MediaFiles\.kt$','media HTTP')
    )) {
        $sites = @(rg -n $owner[0] "$root" --glob '*.kt')
        if ($sites.Count -ne 1 -or $sites[0] -notmatch ($owner[1].TrimEnd('$')+':\d+:')) {
            $issues.Add("$($owner[2]) must be assembled in one application location")
        }
    }
}
if ($issues.Count -ne 0) {
    $issues | Write-Output
    exit 1
}
"ARCH-05 phase $Phase architecture boundaries passed"
