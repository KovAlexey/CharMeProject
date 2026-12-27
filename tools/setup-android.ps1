param([switch]$AcceptSdkLicenses)
$ErrorActionPreference = 'Stop'
if (-not $AcceptSdkLicenses) {
    throw 'Read https://developer.android.com/studio/terms and rerun with -AcceptSdkLicenses to install the Android SDK under this project.'
}
$taskWorkspace = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$taskSdkRoot = [IO.Path]::GetFullPath((Join-Path $taskWorkspace '.android-sdk'))
if (-not $taskSdkRoot.StartsWith($taskWorkspace + [IO.Path]::DirectorySeparatorChar)) { throw 'SDK path outside workspace' }
New-Item -ItemType Directory -Force -Path $taskSdkRoot | Out-Null
$taskManager = Join-Path $taskSdkRoot 'cmdline-tools\latest\bin\sdkmanager.bat'
if (-not (Test-Path -LiteralPath $taskManager)) {
    $taskArchive = Join-Path $taskSdkRoot 'commandline-tools.zip'
    & curl.exe --fail --location --retry 2 --max-time 300 --output $taskArchive 'https://dl.google.com/android/repository/commandlinetools-win-13114758_latest.zip'
    if ($LASTEXITCODE -ne 0) { throw 'Android command-line tools download failed' }
    $taskExtract = [IO.Path]::GetFullPath((Join-Path $taskSdkRoot 'bootstrap'))
    Expand-Archive -LiteralPath $taskArchive -DestinationPath $taskExtract -Force
    $taskSource = [IO.Path]::GetFullPath((Join-Path $taskExtract 'cmdline-tools'))
    $taskTarget = [IO.Path]::GetFullPath((Join-Path $taskSdkRoot 'cmdline-tools\latest'))
    foreach ($taskPath in @($taskSource, $taskTarget)) {
        if (-not $taskPath.StartsWith($taskSdkRoot + [IO.Path]::DirectorySeparatorChar)) { throw 'Tool path outside SDK directory' }
    }
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $taskTarget) | Out-Null
    Move-Item -LiteralPath $taskSource -Destination $taskTarget
}
1..100 | ForEach-Object { 'y' } | & $taskManager "--sdk_root=$taskSdkRoot" --licenses | Out-File (Join-Path $taskSdkRoot 'license-acceptance.log') -Encoding utf8
if ($LASTEXITCODE -ne 0) { throw 'SDK license acceptance failed' }
& $taskManager "--sdk_root=$taskSdkRoot" 'platforms;android-35' 'build-tools;35.0.0' 'platform-tools'
if ($LASTEXITCODE -ne 0) { throw 'SDK package installation failed' }
$taskProperties = Join-Path $taskWorkspace 'local.properties'
if (-not (Test-Path -LiteralPath $taskProperties)) {
    ('sdk.dir=' + $taskSdkRoot.Replace('\', '/')) | Set-Content -LiteralPath $taskProperties -Encoding ASCII
}
Write-Output 'Android SDK installed. Run .\gradlew.bat -PenableAndroid=true :androidApp:assembleDebug'
