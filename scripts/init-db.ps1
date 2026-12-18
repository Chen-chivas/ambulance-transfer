param(
    [string]$Server = 'localhost',
    [switch]$MigrateOnly
)

$ErrorActionPreference = 'Stop'
if (-not (Get-Command sqlcmd -ErrorAction SilentlyContinue)) {
    throw 'sqlcmd is required. Install SQL Server command-line utilities first.'
}

if (-not $MigrateOnly) {
    & sqlcmd -S $Server -E -C -b -f 65001 -i (Join-Path $PSScriptRoot 'sqlserver/00-create-database.sql')
    if ($LASTEXITCODE -ne 0) { throw 'Database creation failed.' }

    & sqlcmd -S $Server -E -C -b -f 65001 -i (Join-Path $PSScriptRoot 'sqlserver/01-schema.sql')
    if ($LASTEXITCODE -ne 0) { throw 'Schema initialization failed.' }
}

foreach ($migration in @('02-add-order-rating.sql', '03-live-dispatch.sql', '04-dispatch-and-tracking.sql', '05-driver-shifts.sql', '06-transfer-fare.sql')) {
    & sqlcmd -S $Server -E -C -b -f 65001 -i (Join-Path $PSScriptRoot "sqlserver/$migration")
    if ($LASTEXITCODE -ne 0) { throw "Migration $migration failed." }
}
Write-Host 'SQL Server schema and migrations 02 through 06 are ready.'
