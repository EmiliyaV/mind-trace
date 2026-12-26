$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
$ts = Join-Path $env:ProgramFiles 'Tailscale\tailscale.exe'
$state = & $ts status --json | ConvertFrom-Json
if ($state.BackendState -ne 'Running') {
    & $ts up
    $state = & $ts status --json | ConvertFrom-Json
}
if ($state.BackendState -ne 'Running') { throw 'Проверьте вход в Tailscale.' }
$dns = $state.Self.DNSName.TrimEnd('.')
if (!$dns) { throw 'Проверьте MagicDNS.' }
docker desktop start --timeout 120
if ($LASTEXITCODE) { throw 'Откройте Docker Desktop и повторите запуск.' }
docker --context desktop-linux compose -f compose.yaml -f compose.demo.yaml up -d --wait --no-build
if ($LASTEXITCODE) { throw 'Ошибка запуска сервисов. Проверьте Docker Desktop.' }
$health = Invoke-RestMethod 'http://127.0.0.1:8080/health' -TimeoutSec 15
if ($health.status -ne 'UP') { throw 'API не готов.' }
$config = & $ts serve status --json | ConvertFrom-Json
if ($LASTEXITCODE) { throw 'Ошибка Tailscale Serve.' }
$key = "${dns}:443"
if ($config.AllowFunnel.$key) { throw 'Отключите публичный Funnel на порту 443.' }
if ($config.TCP.'443') {
    if ($config.Web.$key.Handlers.'/'.Proxy -ne 'http://127.0.0.1:8080') {
        throw 'Порт 443 занят другой конфигурацией Tailscale.'
    }
} else {
    & $ts serve --bg 8080
    if ($LASTEXITCODE) { throw 'Ошибка настройки Serve.' }
}
Write-Host "API запущен. Для проверки с другого устройства откройте https://$dns/health"
Write-Host "Оставьте ПК включённым, Docker Desktop и Tailscale запущенными."
