<#
.SYNOPSIS
    Back up the TV's package list and settings, then disable every package in a debloat list.

.DESCRIPTION
    Uses `pm disable-user --user 0` only: nothing is uninstalled, so tools\restore.ps1 can undo it.
    The backup goes to backup\<timestamp>\ (git-ignored: it contains the serial number and device ids).
    Refuses to run if the list contains a protected package (see $ProtectedPackages in common.ps1)
    or the app currently set as home, so the TV is never left without a home screen; install
    tv-homemade first with tools\install.ps1.

.EXAMPLE
    .\tools\disable.ps1 -DryRun
    .\tools\disable.ps1 -List devices\jvc-changhong-ai-pont\debloat.txt
#>
param(
    [string]$TvHost = $env:TV_HOST,
    [string]$Adb,
    [string]$List,
    [string]$RestrictList,
    [switch]$DryRun
)

. "$PSScriptRoot\common.ps1"
if (-not $List) { $List = $DefaultDeviceList }
$RestrictList = Resolve-RestrictList $RestrictList $List

$packages = Read-PackageList $List
Assert-NoProtectedPackages $packages $List
$restrictPackages = if ($RestrictList) {
    $listToRestrict = Read-PackageList $RestrictList
    Assert-NoProtectedPackages $listToRestrict $RestrictList
    $listToRestrict
} else {
    @()
}
Connect-Tv

$installed = $null
$foregroundPkg = $null
if (-not $DryRun) {
    $homeActivity = Get-HomeActivity
    $homePackage = ($homeActivity -split "/")[0]
    if ($packages -contains $homePackage) {
        throw "$homePackage is the current home app ($homeActivity) and is in the list. Run tools\install.ps1 first."
    }

    $backupDir = Join-Path $RepoRoot ("backup\" + (Get-Date -Format "yyyyMMdd-HHmmss"))
    New-Item -ItemType Directory -Force $backupDir | Out-Null
    $dumps = [ordered]@{
        "getprop.txt"             = "getprop"
        "packages-all.txt"        = "pm list packages -u"
        "packages-disabled.txt"   = "pm list packages -d"
        "packages-thirdparty.txt" = "pm list packages -3"
        "settings-global.txt"     = "settings list global"
        "settings-secure.txt"     = "settings list secure"
        "settings-system.txt"     = "settings list system"
    }
    foreach ($name in $dumps.Keys) {
        Get-TvShell $dumps[$name] | Set-Content (Join-Path $backupDir $name)
    }
    Write-Host "Backup written to $backupDir"

    $installed = Get-InstalledPackages
    $foregroundPkg = Get-ForegroundPackage
}

Write-Host "`n== Disabling $($packages.Count) packages from $List"
foreach ($pkg in $packages) {
    Invoke-TvShell "pm disable-user --user 0 $pkg" "new state: disabled-user"
}

if ($restrictPackages.Count -gt 0) {
    Write-Host "`n== Restricting background execution for $($restrictPackages.Count) packages from $RestrictList"
    $sysWhitelist = if (-not $DryRun) {
        (Get-TvShell "cmd deviceidle sys-whitelist") -split "`n" |
            ForEach-Object { ($_ -split ",")[0].Trim() } |
            Where-Object { $_ }
    } else {
        @()
    }
    foreach ($pkg in $restrictPackages) {
        if (-not $DryRun -and -not $installed.Contains($pkg)) {
            Write-Host "skip  $pkg (not installed)"
            continue
        }
        if ($DryRun) {
            Write-Host "[dry-run] adb shell cmd deviceidle sys-whitelist -$pkg (if in system whitelist)"
        } elseif ($sysWhitelist -contains $pkg) {
            Invoke-TvShell "cmd deviceidle sys-whitelist -$pkg"
        }
        Invoke-TvShell "cmd appops set $pkg RUN_IN_BACKGROUND ignore"
        Invoke-TvShell "cmd appops set $pkg RUN_ANY_IN_BACKGROUND ignore"
        if ($DryRun) {
            Write-Host "[dry-run] adb shell am force-stop $pkg (skipped if in foreground)"
        } elseif ($pkg -ne $foregroundPkg) {
            Invoke-TvShell "am force-stop $pkg"
        } else {
            Write-Host "keep  $pkg (currently in foreground; restriction applies once closed)"
        }
    }
}

Complete-Run "Done. Undo any time with tools\restore.ps1."
