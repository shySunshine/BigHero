param(
  [ValidateSet("patch", "minor", "major", "none")]
  [string]$Bump = "patch",
  [switch]$SkipTests,
  [switch]$DryRun
)

$ErrorActionPreference = "Stop"
$ProjectRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $ProjectRoot

# 1. Ensure JAVA_HOME is set (works immediately even in already-open terminals)
if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME "bin\java.exe"))) {
  $candidates = @(
    [Environment]::GetEnvironmentVariable("JAVA_HOME", "User"),
    [Environment]::GetEnvironmentVariable("JAVA_HOME", "Machine"),
    "C:\Program Files\Android\Android Studio\jbr",
    "D:\Program Files\Android\Android Studio\jbr"
  )
  foreach ($cand in $candidates) {
    if ($cand -and (Test-Path (Join-Path $cand "bin\java.exe"))) {
      $env:JAVA_HOME = $cand
      break
    }
  }
}
if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME "bin\java.exe"))) {
  Write-Error "JDK not found. Please set JAVA_HOME."
  exit 1
}

# 2. Read current version.properties
$versionFile = Join-Path $ProjectRoot "version.properties"
$oldCode = 1
$oldName = "1.0.0"
if (Test-Path $versionFile) {
  foreach ($line in Get-Content $versionFile) {
    if ($line -match '^\s*versionCode\s*=\s*(\d+)\s*$') { $oldCode = [int]$Matches[1] }
    if ($line -match '^\s*versionName\s*=\s*([^\s]+)\s*$') { $oldName = $Matches[1] }
  }
}
$originalContent = if (Test-Path $versionFile) { Get-Content $versionFile -Raw } else { $null }

# 3. Compute next versionCode & versionName
$parts = $oldName.Split('.')
$major = if ($parts.Length -ge 1) { [int]$parts[0] } else { 1 }
$minor = if ($parts.Length -ge 2) { [int]$parts[1] } else { 0 }
$patch = if ($parts.Length -ge 3) { [int]$parts[2] } else { 0 }

switch ($Bump) {
  "major" {
    $major += 1; $minor = 0; $patch = 0
    $newCode = $oldCode + 1
  }
  "minor" {
    $minor += 1; $patch = 0
    $newCode = $oldCode + 1
  }
  "patch" {
    $patch += 1
    $newCode = $oldCode + 1
  }
  "none" {
    $newCode = $oldCode
  }
}
$newName = "$major.$minor.$patch"

Write-Host "==> BigHero Release Build" -ForegroundColor Cyan
Write-Host "    JAVA_HOME : $env:JAVA_HOME"
Write-Host "    Version   : $oldName ($oldCode) -> $newName ($newCode)"

if ($DryRun) {
  Write-Host "    [DryRun] Output would be: app\build\outputs\apk\release\hero-release-$newName.apk" -ForegroundColor Yellow
  exit 0
}

# Write new version.properties (automatically rolled back if Gradle fails)
$newContent = "versionCode=$newCode`r`nversionName=$newName`r`n"
[System.IO.File]::WriteAllText($versionFile, $newContent, (New-Object System.Text.UTF8Encoding($false)))

$gradleTasks = @()
if (-not $SkipTests) {
  $gradleTasks += "testDebugUnitTest"
}
$gradleTasks += "assembleRelease"

# Temporarily set ErrorActionPreference=Continue so JVM/Gradle stderr warnings never abort PS 5.1
$prevEap = $ErrorActionPreference
$ErrorActionPreference = "Continue"
& ".\gradlew.bat" @gradleTasks
$exitCode = $LASTEXITCODE
$ErrorActionPreference = $prevEap

if ($exitCode -ne 0) {
  Write-Warning "Build failed (exit=$exitCode). Rolling back version.properties to $oldName ($oldCode)..."
  if ($null -ne $originalContent) {
    [System.IO.File]::WriteAllText($versionFile, $originalContent, (New-Object System.Text.UTF8Encoding($false)))
  }
  exit $exitCode
}

# 4. Copy release APK to hero-release-x.x.x.apk
$releaseDir = Join-Path $ProjectRoot "app\build\outputs\apk\release"
$srcApk = Join-Path $releaseDir "app-release.apk"
if (-not (Test-Path $srcApk)) {
  Write-Error "Built APK not found: $srcApk"
  exit 1
}

$outApkName = "hero-release-$newName.apk"
$outApkPath = Join-Path $releaseDir $outApkName
Copy-Item -Path $srcApk -Destination $outApkPath -Force

$sizeMb = [math]::Round((Get-Item $outApkPath).Length / 1MB, 2)
Write-Host ""
Write-Host "BUILD OK!" -ForegroundColor Green
Write-Host "  Version : $newName (versionCode=$newCode)"
Write-Host "  APK     : $outApkPath ($sizeMb MB)"
