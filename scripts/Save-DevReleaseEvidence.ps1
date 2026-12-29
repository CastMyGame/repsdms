# Run in PowerShell 7 on Windows from the reviewed backend root, during the DEV hold.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$EvidenceDirectory)
$ErrorActionPreference = 'Stop'
if (!$IsWindows) { throw 'A Windows DPAPI operator session is required.' }
$folder = (Resolve-Path -LiteralPath $EvidenceDirectory).Path
$root = (git rev-parse --show-toplevel)
if ($LASTEXITCODE -or !$root -or $folder.StartsWith((Resolve-Path $root).Path, [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Select a restricted recovery directory outside the checkout.'
}
function Read-DevConfig {
    $raw = gcloud.cmd @args --project=repsdev31 --format=json
    if ($LASTEXITCODE) { throw 'Cannot verify DEV deployment.' }
    $raw | ConvertFrom-Json -AsHashtable
}
$service = Read-DevConfig app services describe default
$versions = @{}
foreach ($id in $service.split.allocations.Keys) {
    $v = Read-DevConfig app versions describe $id --service=default
    $flags = @{}
    foreach ($name in $v.envVariables.Keys) {
        if ($name -match '^(SPRING_PROFILES_ACTIVE|REPS_.*_ENABLED|REPS_EMAIL_DELIVERY_HOLD)$') {
            $flags[$name] = $v.envVariables[$name]
        }
    }
    if ($flags.SPRING_PROFILES_ACTIVE -ne 'dev') { throw 'Wrong profile.' }
    $versions[$id] = $flags
}
if (!$versions.Count) { throw 'No serving DEV revision.' }
$deployments = gh api 'repos/CastMyGame/reps_ui/deployments?per_page=30' --jq '.[]|select(.environment=="Production – reps-dev")|[.id,.sha]|@tsv'
if ($LASTEXITCODE -or !$deployments) { throw 'No DEV frontend deployment evidence.' }
$jar = 'target/demo-gcloud-0.0.1-SNAPSHOT.jar'
$file = 'curriculum/reps-curriculum-1.0.0.json'
$lines = java '-Dloader.main=com.reps.demogcloud.services.DevCurriculumTool' -cp $jar org.springframework.boot.loader.launch.PropertiesLauncher evidence $file 0
if ($LASTEXITCODE) { throw 'Read-only evidence preflight failed.' }
$encoded = @($lines | Where-Object { $_ -match '^DEV_EVIDENCE=' })
if ($encoded.Count -ne 1) { throw 'Incomplete evidence.' }
$catalog = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($encoded[0].Substring(13)))
$check = $catalog | ConvertFrom-Json -AsHashtable -Depth 100
if ($check.database -cne 'repsdevdb' -or $check.Infractions.rows.Count -ne 29 -or
    $check.curriculum_selector.present -or $check.curriculum_releases.present) { throw 'Inventory drift. Review before proceeding.' }
$bundle = @{capturedUtc=[datetime]::UtcNow.ToString('o');project='repsdev31';service='default'
    traffic=$service.split;flags=$versions;frontend=$deployments;catalogExtendedJson=$catalog
    package=(Get-FileHash $file).Hash;backendCommit=(git rev-parse HEAD)} | ConvertTo-Json -Depth 20 -Compress
$scope = [Security.Cryptography.DataProtectionScope]::CurrentUser
$bytes = [Text.Encoding]::UTF8.GetBytes($bundle)
$path = Join-Path $folder ("reps-dev-" + [guid]::NewGuid() + ".dpapi")
[IO.File]::WriteAllBytes($path,[Security.Cryptography.ProtectedData]::Protect($bytes,$null,$scope))
$copy = [Security.Cryptography.ProtectedData]::Unprotect([IO.File]::ReadAllBytes($path),$null,$scope)
if ([Text.Encoding]::UTF8.GetString($copy) -cne $bundle) { throw 'Recovery verification failed.' }
Get-FileHash -LiteralPath $path | Format-List Path,Hash
