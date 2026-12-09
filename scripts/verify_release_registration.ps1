param([Parameter(Mandatory)][Alias('Installer','MsiPath')][string]$InstallerPath)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$path = (Get-Item -LiteralPath $InstallerPath -ErrorAction Stop).FullName
$msi = New-Object -ComObject WindowsInstaller.Installer

function Get-MsiProperty([object]$db, [string]$property) {
    $query = $db.OpenView("SELECT Value FROM Property WHERE Property='$property'")
    try {
        [void]$query.Execute()
        return $query.Fetch().StringData(1)
    } finally { [void]$query.Close() }
}

function Get-UninstallEntries([string]$code) {
    $subkey = "SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\$code"
    foreach ($hive in @('CurrentUser','LocalMachine')) {
        foreach ($view in @('Registry64','Registry32')) {
            $base = [Microsoft.Win32.RegistryKey]::OpenBaseKey([Microsoft.Win32.RegistryHive]$hive,
                [Microsoft.Win32.RegistryView]$view)
            try {
                $key = $base.OpenSubKey($subkey)
                if ($null -ne $key) {
                    try {
                        [pscustomobject]@{
                            Location = "$hive ($view)\$subkey"
                            DisplayName = [string]$key.GetValue('DisplayName','')
                            DisplayVersion = [string]$key.GetValue('DisplayVersion','')
                            UninstallString = [string]$key.GetValue('UninstallString','')
                            SystemComponent = [int]$key.GetValue('SystemComponent',0)
                            NoRemove = [int]$key.GetValue('NoRemove',0)
                        }
                    } finally { $key.Dispose() }
                }
            } finally { $base.Dispose() }
        }
    }
}

function Get-AlterShortcuts {
    $paths = @([Environment]::GetFolderPath('Programs'), [Environment]::GetFolderPath('CommonPrograms'))
    foreach ($folder in $paths) {
        if (Test-Path -LiteralPath $folder -PathType Container) {
            Get-ChildItem -LiteralPath $folder -Filter 'Alter.lnk' -Recurse -File
        }
    }
}

function Invoke-Msiexec([string]$action, [string]$target, [string]$logName) {
    $log = Join-Path ([IO.Path]::GetTempPath()) $logName
    $process = Start-Process -FilePath 'msiexec.exe' -Wait -PassThru -ArgumentList @(
        $action, "`"$target`"", '/qn', '/norestart', '/l*v', "`"$log`""
    )
    if ($process.ExitCode -notin @(0,3010)) {
        if (Test-Path -LiteralPath $log) { Get-Content -LiteralPath $log -Tail 30 }
        throw "Windows Installer failed during $action with exit code $($process.ExitCode)."
    }
}

$db = $msi.OpenDatabase($path, 0)
try {
    $code = Get-MsiProperty $db 'ProductCode'
    $name = Get-MsiProperty $db 'ProductName'
    $version = Get-MsiProperty $db 'ProductVersion'
} finally { [void][Runtime.InteropServices.Marshal]::FinalReleaseComObject($db) }
if ($name -cne 'Alter' -or $version -cne '0.2.6' -or $code -notmatch '^\{[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\}$') {
    throw "Unexpected product identity: $name $version $code."
}
if (@(Get-UninstallEntries $code).Count -or @(Get-AlterShortcuts).Count -or $msi.ProductState($code) -eq 5) {
    throw 'This check requires a fresh Windows runner with no Alter installation.'
}
Invoke-Msiexec '/i' $path 'alter-release-install.log'
try {
    if ($msi.ProductState($code) -ne 5) { throw 'Windows Installer did not register the product.' }
    $visible = @(Get-UninstallEntries $code | Where-Object {
        $_.DisplayName -ceq 'Alter' -and $_.DisplayVersion -ceq '0.2.6' -and $_.SystemComponent -eq 0 -and
        $_.NoRemove -eq 0 -and $_.UninstallString -match '(?i)msiexec(?:\.exe)?' -and
        $_.UninstallString -match [regex]::Escape($code)
    })
    if (!$visible.Count) {
        Get-UninstallEntries $code | Format-List | Out-Host
        throw 'No visible, removable Alter 0.2.6 entry with a matching Windows Installer uninstall command.'
    }
    if (!@(Get-AlterShortcuts).Count) { throw 'Missing Alter Start menu shortcut.' }
    Write-Host "Installed apps registration: $($visible[0].Location)"
    Write-Host "DisplayName=Alter DisplayVersion=0.2.6 SystemComponent=0 NoRemove=0 UninstallString=$($visible[0].UninstallString)"
} finally {
    Invoke-Msiexec '/x' $code 'alter-release-uninstall.log'
}
if ($msi.ProductState($code) -eq 5 -or @(Get-UninstallEntries $code).Count -or @(Get-AlterShortcuts).Count) {
    throw 'Uninstall left the product, Installed apps registration, or Start menu shortcut installed.'
}
Write-Host "Verified the installed-apps entry and Start menu shortcut were removed by MSI uninstall of $code."
