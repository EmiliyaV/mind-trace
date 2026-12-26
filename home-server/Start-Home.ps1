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
# Read only the provider settings. Database and JWT remain local to this checkout.
$providerFile = Join-Path (Split-Path (Get-Location).Path -Parent) 'mind-trace\.env'
$required = @('LLM_ENDPOINT','LLM_MODEL','LLM_API_KEY')
$keys = $required + 'LLM_TIMEOUT_SECONDS'
$prior = @{}
foreach ($key in $keys + 'AI_TIMEOUT_SECONDS') {
    $prior[$key] = [Environment]::GetEnvironmentVariable($key)
}
try {
    if (Test-Path -LiteralPath $providerFile) {
        foreach ($line in Get-Content -LiteralPath $providerFile) {
            if ($line -match '^\s*(LLM_ENDPOINT|LLM_MODEL|LLM_API_KEY|LLM_TIMEOUT_SECONDS)\s*=(.*)$') {
                $name = $Matches[1]
                $value = $Matches[2].Trim().Trim('"').Trim("'")
                if (!$prior[$name]) { [Environment]::SetEnvironmentVariable($name, $value) }
            }
        }
    }
    foreach ($key in $required) {
        if ([string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($key))) {
            throw "Не задано $key. Проверьте переменные среды или файл mind-trace\.env."
        }
    }
    if ($env:LLM_ENDPOINT -notmatch '^https://' -or $env:LLM_MODEL -eq 'fixture') {
        throw 'Для домашнего запуска требуется HTTPS-адрес провайдера и реальная модель.'
    }
    $timeout = if ($env:LLM_TIMEOUT_SECONDS) { [int]$env:LLM_TIMEOUT_SECONDS } else { 60 }
    if ($timeout -lt 1 -or $timeout -gt 240) { throw 'Проверьте LLM_TIMEOUT_SECONDS.' }
    $env:AI_TIMEOUT_SECONDS = [string]($timeout + 5)
    $compose = @('--context','desktop-linux','compose','-f','compose.yaml')
    docker @compose config --quiet
    if ($LASTEXITCODE) { throw 'Ошибка конфигурации Compose.' }
    $fixture = docker @compose -f compose.demo.yaml ps -aq fixture
    if ($LASTEXITCODE) { throw 'Не удалось проверить демо-режим.' }
    if ($fixture) {
        docker @compose -f compose.demo.yaml rm -sf fixture
        if ($LASTEXITCODE) { throw 'Не удалось отключить тестовый сервис.' }
    }
    docker @compose up -d --wait --no-build
    if ($LASTEXITCODE) { throw 'Ошибка запуска сервисов. Проверьте Docker Desktop.' }
} finally {
    foreach ($key in $prior.Keys) { [Environment]::SetEnvironmentVariable($key, $prior[$key]) }
}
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
