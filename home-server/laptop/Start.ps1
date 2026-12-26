$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
$ts = Join-Path $env:ProgramFiles 'Tailscale\tailscale.exe'
if (!(Test-Path $ts)) {
    if (!(Get-Command winget -ErrorAction SilentlyContinue)) {
        Start-Process 'https://tailscale.com/download/windows'
        throw 'Установите Tailscale и снова запустите Start.cmd.'
    }
    winget install --exact --id Tailscale.Tailscale --source winget
    if (!(Test-Path $ts)) { throw 'Установка Tailscale не завершилась. Повторите запуск.' }
}
$state = & $ts status --json | ConvertFrom-Json
if ($state.BackendState -ne 'Running') {
    Write-Host 'Войдите в ту же сеть Tailscale, что и домашний ПК.'
    & $ts up
    $state = & $ts status --json | ConvertFrom-Json
}
if ($state.BackendState -ne 'Running') { throw 'Нет подключения к Tailscale.' }
$server = (Get-Content -LiteralPath '.\server.txt' -Raw).Trim()
$nodes = @($state.Self) + @($state.Peer.PSObject.Properties.Value)
$matching = @($nodes | Where-Object { $_.DNSName -and ($_.DNSName.TrimEnd('.') -eq $server -or $_.HostName -eq $server) })
if ($matching.Count -ne 1) { throw 'Домашний ПК не найден однозначно. Проверьте сеть и имя в server.txt.' }
$dns = $matching[0].DNSName.TrimEnd('.')
if ($dns -notmatch '^[a-z0-9.-]+\.ts\.net$') { throw 'Проверьте MagicDNS в панели Tailscale.' }
$env:MINDTRACE_API = "https://$dns"
Write-Host "Проверка $env:MINDTRACE_API/health"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
$health = Invoke-RestMethod "$env:MINDTRACE_API/health" -TimeoutSec 30 -MaximumRedirection 0
if ($health.status -ne 'UP') { throw 'Сервер пока не готов. Запустите Start-Home.cmd на домашнем ПК.' }
Start-Process -FilePath "$PSScriptRoot\MindTrace\MindTrace.exe" -WorkingDirectory "$PSScriptRoot\MindTrace"
